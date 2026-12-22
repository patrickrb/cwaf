#!/usr/bin/env python3
"""Announce a GitHub release on Discord.

Reads one release from the GitHub API and posts a single embed to the webhook in
DISCORD_WEBHOOK_URL: the version, what changed, and a link to the APK.

Run by the release job in android.yml once the release exists, and by hand through
the "Discord — release notify" workflow to announce a tag again. It is a script the
release job runs, not a workflow listening for `on: release`, because a release
created with GITHUB_TOKEN does not trigger other workflows.

Standard library only, so the release job needs no pip install.

Usage: discord_release_notify.py <tag> [--dry-run]
Environment: GITHUB_REPOSITORY, DISCORD_WEBHOOK_URL, and optionally GITHUB_TOKEN
and APP_NAME (defaults to the repository name in capitals).
"""
import json
import os
import re
import sys
import urllib.parse
import urllib.request

GITHUB_API = "https://api.github.com"

# Same colours as discord-merge-notify.yml: green for a release, blue for a prerelease.
COLOR_RELEASE = 3066993
COLOR_PRERELEASE = 3447003

# Discord allows 4096 characters in an embed description. Stay far below it: this is
# an announcement, and the full notes are one click away.
DESCRIPTION_LIMIT = 1500
MAX_CHANGES = 10

# Discord's edge refuses urllib's default "Python-urllib/x.y" user agent with a 403.
USER_AGENT = "cwaf-release-notify/1.0 (GitHub Actions)"

# One line of GitHub's generated notes: "* Title by @author in https://github.com/o/r/pull/12"
_GENERATED_CHANGE = re.compile(
    r"^(?P<title>.+?) by @\S+ in (?P<url>https://github\.com/\S+/pull/(?P<number>\d+))$"
)


def version_of(tag):
    """The version a tag names: android-v0.3.0 -> 0.3.0, android-dev.57 -> dev.57."""
    name = tag[len("android-"):] if tag.startswith("android-") else tag
    if len(name) > 1 and name[0] == "v" and name[1].isdigit():
        name = name[1:]
    return name


def changes_of(body):
    """The "What's Changed" entries of a release body, as Discord markdown lines.

    GitHub's generated notes credit each entry to its author; the credit is dropped
    and the pull request becomes a link. Entries written by hand are kept as they are.
    """
    changes = []
    in_section = False
    for raw in (body or "").splitlines():
        line = raw.strip()
        if line.startswith("## "):
            in_section = line[3:].strip().lower() in ("what's changed", "what’s changed")
            continue
        if not in_section or not line.startswith(("* ", "- ")):
            continue
        entry = line[2:].strip()
        if not entry:
            continue
        generated = _GENERATED_CHANGE.match(entry)
        if generated:
            entry = "{} ([#{}]({}))".format(
                generated.group("title"), generated.group("number"), generated.group("url")
            )
        changes.append("• " + entry)
    return changes


def description_of(changes):
    """The embed description: as many changes as fit, then how many were left out."""
    if not changes:
        return None
    kept = []
    for change in changes[:MAX_CHANGES]:
        if len("\n".join(kept + [change])) > DESCRIPTION_LIMIT:
            break
        kept.append(change)
    left_out = len(changes) - len(kept)
    if left_out:
        kept.append("…and {} more".format(left_out))
    return "\n".join(kept)


def build_payload(release, app_name):
    """The Discord webhook payload announcing one release (a GitHub API release object)."""
    tag = release["tag_name"]
    prerelease = bool(release.get("prerelease"))
    version = version_of(tag)
    if prerelease:
        title = "📦 {} {} pre-release".format(app_name, version)
    else:
        title = "🚀 {} {} released".format(app_name, version)

    fields = []
    apks = [a for a in release.get("assets") or [] if a.get("name", "").lower().endswith(".apk")]
    if apks:
        fields.append({
            "name": "Download",
            "value": "\n".join(
                "[{}]({})".format(a["name"], a["browser_download_url"]) for a in apks
            ),
            "inline": True,
        })
    fields.append({
        "name": "Release notes",
        "value": "[{}]({})".format(tag, release["html_url"]),
        "inline": True,
    })

    embed = {
        "title": title,
        "url": release["html_url"],
        "color": COLOR_PRERELEASE if prerelease else COLOR_RELEASE,
        "fields": fields,
    }
    description = description_of(changes_of(release.get("body")))
    if description:
        embed["description"] = description
    return {"embeds": [embed]}


def release_request(repo, tag, token=None):
    """The GitHub API request for the release published under a tag."""
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": USER_AGENT,
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if token:
        headers["Authorization"] = "Bearer " + token
    url = "{}/repos/{}/releases/tags/{}".format(GITHUB_API, repo, urllib.parse.quote(tag, safe=""))
    return urllib.request.Request(url, headers=headers)


def webhook_request(webhook, payload):
    """The POST that delivers a payload to a Discord webhook."""
    return urllib.request.Request(
        webhook,
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "User-Agent": USER_AGENT},
        method="POST",
    )


def app_name_of(repo, override=None):
    """What to call the app: APP_NAME if set, else the repository name in capitals."""
    return override or repo.rsplit("/", 1)[-1].upper()


def main(argv, env, urlopen=urllib.request.urlopen, out=sys.stdout):
    args = [a for a in argv if a != "--dry-run"]
    dry_run = len(args) != len(argv)
    if len(args) != 1 or not args[0]:
        print("usage: discord_release_notify.py <tag> [--dry-run]", file=sys.stderr)
        return 2
    tag = args[0]
    repo = env.get("GITHUB_REPOSITORY")
    if not repo:
        print("::error::GITHUB_REPOSITORY is not set", file=sys.stderr)
        return 1
    webhook = env.get("DISCORD_WEBHOOK_URL")
    if not webhook and not dry_run:
        print("::error::DISCORD_WEBHOOK_URL secret is not set", file=sys.stderr)
        return 1

    with urlopen(release_request(repo, tag, env.get("GITHUB_TOKEN")), timeout=30) as response:
        release = json.load(response)
    payload = build_payload(release, app_name_of(repo, env.get("APP_NAME")))

    if dry_run:
        print(json.dumps(payload, indent=2, ensure_ascii=False), file=out)
        return 0
    with urlopen(webhook_request(webhook, payload), timeout=30):
        pass
    print("Announced {} on Discord.".format(tag), file=out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:], os.environ))
