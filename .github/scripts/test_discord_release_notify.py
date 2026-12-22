"""Tests for discord_release_notify.py. Run from the repo root:

    python3 -m unittest discover -s .github/scripts -p 'test_discord_release_notify.py' -v
"""
import io
import json
import unittest

import discord_release_notify as notify

RELEASE_URL = "https://github.com/example/cwaf/releases/tag/android-v0.3.0"
APK_URL = "https://github.com/example/cwaf/releases/download/android-v0.3.0/CWAF-0.3.0.apk"

# The shape of a body the release job produces: its own footer first, then
# GitHub's generated notes.
GENERATED_BODY = "\n".join([
    "",
    "---",
    "A line the release job appends.",
    "",
    "## What's Changed",
    "* Squelch, waterfall and dial steppers by @someone in https://github.com/example/cwaf/pull/11",
    "* Hand the rig over between apps by @someone-else in https://github.com/example/cwaf/pull/10",
    "",
    "## New Contributors",
    "* @someone made their first contribution in https://github.com/example/cwaf/pull/11",
    "",
    "**Full Changelog**: https://github.com/example/cwaf/compare/android-v0.2.0...android-v0.3.0",
])


def release(**overrides):
    base = {
        "tag_name": "android-v0.3.0",
        "html_url": RELEASE_URL,
        "prerelease": False,
        "body": GENERATED_BODY,
        "assets": [{"name": "CWAF-0.3.0.apk", "browser_download_url": APK_URL}],
    }
    base.update(overrides)
    return base


class FakeResponse(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class FakeUrlopen:
    """Answers the GitHub request with a release and records every request made."""

    def __init__(self, release_json):
        self.release_json = release_json
        self.requests = []

    def __call__(self, request, timeout=None):
        self.requests.append(request)
        if request.get_method() == "GET":
            return FakeResponse(json.dumps(self.release_json).encode("utf-8"))
        return FakeResponse(b"")


class VersionOfTest(unittest.TestCase):
    def test_a_release_tag_names_its_version(self):
        self.assertEqual(notify.version_of("android-v0.3.0"), "0.3.0")

    def test_a_prerelease_tag_keeps_its_lane(self):
        self.assertEqual(notify.version_of("android-dev.57"), "dev.57")

    def test_a_bare_v_tag_loses_the_v(self):
        self.assertEqual(notify.version_of("v1.2.0"), "1.2.0")

    def test_a_word_starting_with_v_is_left_alone(self):
        self.assertEqual(notify.version_of("android-vnext"), "vnext")

    def test_an_unfamiliar_tag_is_used_as_it_is(self):
        self.assertEqual(notify.version_of("nightly"), "nightly")


class ChangesOfTest(unittest.TestCase):
    def test_generated_entries_become_titles_linked_to_their_pull_request(self):
        self.assertEqual(notify.changes_of(GENERATED_BODY), [
            "• Squelch, waterfall and dial steppers ([#11](https://github.com/example/cwaf/pull/11))",
            "• Hand the rig over between apps ([#10](https://github.com/example/cwaf/pull/10))",
        ])

    def test_authors_are_not_named(self):
        text = "\n".join(notify.changes_of(GENERATED_BODY))
        self.assertNotIn("@", text)
        self.assertNotIn("someone", text)

    def test_other_sections_are_left_out(self):
        text = "\n".join(notify.changes_of(GENERATED_BODY))
        self.assertNotIn("first contribution", text)
        self.assertNotIn("Full Changelog", text)
        self.assertNotIn("release job appends", text)

    def test_a_hand_written_entry_is_kept_as_written(self):
        body = "## What's Changed\n- Fixed the sidetone pitch\n"
        self.assertEqual(notify.changes_of(body), ["• Fixed the sidetone pitch"])

    def test_a_curly_apostrophe_in_the_heading_still_counts(self):
        body = "## What’s Changed\n* One thing\n"
        self.assertEqual(notify.changes_of(body), ["• One thing"])

    def test_a_body_without_the_section_has_no_changes(self):
        self.assertEqual(notify.changes_of("Just some words.\n* a stray bullet"), [])

    def test_an_empty_or_missing_body_has_no_changes(self):
        self.assertEqual(notify.changes_of(""), [])
        self.assertEqual(notify.changes_of(None), [])


class DescriptionOfTest(unittest.TestCase):
    def test_no_changes_means_no_description(self):
        self.assertIsNone(notify.description_of([]))

    def test_a_few_changes_are_listed_one_per_line(self):
        self.assertEqual(notify.description_of(["• a", "• b"]), "• a\n• b")

    def test_a_long_list_is_cut_and_says_how_many_were_left_out(self):
        changes = ["• change {}".format(i) for i in range(notify.MAX_CHANGES + 4)]
        lines = notify.description_of(changes).split("\n")
        self.assertEqual(lines[:-1], changes[:notify.MAX_CHANGES])
        self.assertEqual(lines[-1], "…and 4 more")

    def test_long_entries_stay_inside_the_limit(self):
        changes = ["• " + "x" * 700 for _ in range(5)]
        description = notify.description_of(changes)
        kept = description.split("\n")
        self.assertEqual(kept[-1], "…and 3 more")
        self.assertLessEqual(len("\n".join(kept[:-1])), notify.DESCRIPTION_LIMIT)


class BuildPayloadTest(unittest.TestCase):
    def embed(self, **overrides):
        payload = notify.build_payload(release(**overrides), "CWAF")
        self.assertEqual(len(payload["embeds"]), 1)
        return payload["embeds"][0]

    def test_a_release_is_announced_by_app_and_version_and_links_to_itself(self):
        embed = self.embed()
        self.assertEqual(embed["title"], "🚀 CWAF 0.3.0 released")
        self.assertEqual(embed["url"], RELEASE_URL)
        self.assertEqual(embed["color"], notify.COLOR_RELEASE)

    def test_a_prerelease_says_so(self):
        embed = self.embed(tag_name="android-dev.57", prerelease=True)
        self.assertEqual(embed["title"], "📦 CWAF dev.57 pre-release")
        self.assertEqual(embed["color"], notify.COLOR_PRERELEASE)

    def test_the_apk_is_offered_as_a_download(self):
        fields = {f["name"]: f["value"] for f in self.embed()["fields"]}
        self.assertEqual(fields["Download"], "[CWAF-0.3.0.apk]({})".format(APK_URL))
        self.assertEqual(fields["Release notes"], "[android-v0.3.0]({})".format(RELEASE_URL))

    def test_only_apks_count_as_downloads(self):
        assets = [
            {"name": "mapping.txt", "browser_download_url": "https://example.invalid/mapping.txt"},
            {"name": "CWAF-0.3.0.APK", "browser_download_url": APK_URL},
        ]
        fields = {f["name"]: f["value"] for f in self.embed(assets=assets)["fields"]}
        self.assertEqual(fields["Download"], "[CWAF-0.3.0.APK]({})".format(APK_URL))

    def test_a_release_without_an_apk_has_no_download_field(self):
        for assets in ([], None):
            names = [f["name"] for f in self.embed(assets=assets)["fields"]]
            self.assertEqual(names, ["Release notes"])

    def test_the_changes_are_the_description(self):
        self.assertEqual(
            self.embed()["description"], "\n".join(notify.changes_of(GENERATED_BODY))
        )

    def test_a_release_without_notes_has_no_description(self):
        self.assertNotIn("description", self.embed(body=None))

    def test_the_payload_is_json_a_webhook_accepts(self):
        payload = json.loads(json.dumps(notify.build_payload(release(), "CWAF")))
        self.assertEqual(list(payload), ["embeds"])


class RequestsTest(unittest.TestCase):
    def test_the_release_is_looked_up_by_tag(self):
        request = notify.release_request("example/cwaf", "android-v0.3.0")
        self.assertEqual(
            request.full_url,
            "https://api.github.com/repos/example/cwaf/releases/tags/android-v0.3.0",
        )
        self.assertEqual(request.get_method(), "GET")
        self.assertIsNone(request.get_header("Authorization"))

    def test_a_token_is_sent_when_there_is_one(self):
        request = notify.release_request("example/cwaf", "android-v0.3.0", "t0ken")
        self.assertEqual(request.get_header("Authorization"), "Bearer t0ken")

    def test_a_tag_cannot_escape_its_place_in_the_path(self):
        request = notify.release_request("example/cwaf", "a/b?c")
        self.assertTrue(request.full_url.endswith("/releases/tags/a%2Fb%3Fc"))

    def test_the_webhook_gets_json_and_a_user_agent_discord_accepts(self):
        request = notify.webhook_request("https://discord.invalid/hook", {"embeds": []})
        self.assertEqual(request.get_method(), "POST")
        self.assertEqual(request.get_header("Content-type"), "application/json")
        self.assertEqual(request.get_header("User-agent"), notify.USER_AGENT)
        self.assertNotIn("Python-urllib", request.get_header("User-agent"))
        self.assertEqual(json.loads(request.data.decode("utf-8")), {"embeds": []})


class AppNameOfTest(unittest.TestCase):
    def test_the_repository_names_the_app(self):
        self.assertEqual(notify.app_name_of("example/cwaf"), "CWAF")

    def test_an_explicit_name_wins(self):
        self.assertEqual(notify.app_name_of("example/cwaf", "CWAF Beta"), "CWAF Beta")


class MainTest(unittest.TestCase):
    ENV = {
        "GITHUB_REPOSITORY": "example/cwaf",
        "DISCORD_WEBHOOK_URL": "https://discord.invalid/hook",
        "GITHUB_TOKEN": "t0ken",
    }

    def run_main(self, argv, env=None, release_json=None):
        urlopen = FakeUrlopen(release_json or release())
        out = io.StringIO()
        code = notify.main(argv, self.ENV if env is None else env, urlopen=urlopen, out=out)
        return code, urlopen.requests, out.getvalue()

    def test_it_reads_the_release_then_posts_the_announcement(self):
        code, requests, out = self.run_main(["android-v0.3.0"])
        self.assertEqual(code, 0)
        self.assertEqual([r.get_method() for r in requests], ["GET", "POST"])
        self.assertEqual(requests[1].full_url, "https://discord.invalid/hook")
        posted = json.loads(requests[1].data.decode("utf-8"))
        self.assertEqual(posted, notify.build_payload(release(), "CWAF"))
        self.assertIn("android-v0.3.0", out)

    def test_the_webhook_address_is_never_printed(self):
        _, _, out = self.run_main(["android-v0.3.0"])
        self.assertNotIn("discord.invalid", out)

    def test_a_dry_run_prints_the_payload_and_posts_nothing(self):
        code, requests, out = self.run_main(["android-v0.3.0", "--dry-run"])
        self.assertEqual(code, 0)
        self.assertEqual([r.get_method() for r in requests], ["GET"])
        self.assertEqual(json.loads(out), notify.build_payload(release(), "CWAF"))

    def test_a_dry_run_needs_no_webhook(self):
        env = {"GITHUB_REPOSITORY": "example/cwaf"}
        code, requests, _ = self.run_main(["--dry-run", "android-v0.3.0"], env=env)
        self.assertEqual(code, 0)
        self.assertEqual(len(requests), 1)

    def test_without_a_webhook_it_fails_before_asking_github(self):
        env = {"GITHUB_REPOSITORY": "example/cwaf"}
        code, requests, _ = self.run_main(["android-v0.3.0"], env=env)
        self.assertEqual(code, 1)
        self.assertEqual(requests, [])

    def test_without_a_repository_it_fails(self):
        code, requests, _ = self.run_main(["android-v0.3.0"], env={})
        self.assertEqual(code, 1)
        self.assertEqual(requests, [])

    def test_without_a_tag_it_explains_itself(self):
        for argv in ([], ["--dry-run"], ["a", "b"], [""]):
            code, requests, _ = self.run_main(argv)
            self.assertEqual(code, 2)
            self.assertEqual(requests, [])

    def test_app_name_can_be_overridden(self):
        env = dict(self.ENV, APP_NAME="Morse")
        _, requests, _ = self.run_main(["android-v0.3.0"], env=env)
        posted = json.loads(requests[1].data.decode("utf-8"))
        self.assertEqual(posted["embeds"][0]["title"], "🚀 Morse 0.3.0 released")


if __name__ == "__main__":
    unittest.main()
