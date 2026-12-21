# Release pipeline

Three platforms (Android, desktop, iOS) build and release **independently** —
each has its own workflow, its own path filter, its own tag namespace, and its
own required status-check gate. A change to one platform never rebuilds the
others (except a change to the shared native C core under
`ft8af/app/src/main/cpp/**`, which all three depend on).

## Cutting an Android release (CWAF)

CWAF work items PR straight into `main`, so a merge to `main` is **not** a
release. A release is cut on purpose, by pushing a tag:

```
git checkout main && git pull
git tag android-v1.2.0
git push origin android-v1.2.0
```

`android.yml` then builds the signed release APK, with `versionName` taken from
the tag (`1.2.0`), and publishes a GitHub Release `android-v1.2.0` with
`CWAF-1.2.0.apk` attached and auto-generated notes. Drafting a release in the
GitHub UI on a new `android-v…` tag works too: publishing it creates the tag,
and the workflow attaches the APK to that same release.

The tag may point at any commit; it does not have to be the tip of `main`.

- **Signing secrets** (repo → Settings → Secrets and variables → Actions):
  `RELEASE_KEYSTORE_BASE64` (the keystore file, base64-encoded),
  `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`. Without
  them the run stops at "Decode keystore" and nothing is published.
- **versionCode** is `GITHUB_RUN_NUMBER + 1000` (see `cwaf/app/build.gradle`), so
  each release APK installs over the one before it.
- **Play is only touched when the `PLAY_SERVICE_ACCOUNT_JSON` secret exists.**
  With it, an `android-v*` tag also publishes the AAB to the Play
  **production** track. Without it Play uploads stay manual; the signed AAB of
  each release run is kept as the `cwaf-release-aab` workflow artifact.

The branch lifecycle below is the AF-family template. CWAF has no `dev` or
`staging` branch; if a `staging` branch is ever created, a push to it still
cuts an `android-dev.<run#>` prerelease.

## Branch lifecycle

```
feature/* ──PR──▶ dev ──PR──▶ staging ──PR──▶ main
                  │            │               │
                  │            │               └─ PRODUCTION build → Releases + Play production
                  │            └───────────────── DEV (prerelease) build → Releases + Play internal
                  └────────────────────────────── CI only, NO release
```

- **feature → dev** — every work item. CI runs (tests, build check) but nothing
  is published. Dev builds **never** reach the Releases page.
- **dev → staging** — bundle up many dev PRs and promote them together. Merging
  this PR (a push to `staging`) cuts a **dev / prerelease** build of every
  platform: prerelease GitHub Releases + Play **internal** track for Android.
- **staging → main** — promote the validated staging build. Merging this PR (a
  push to `main`) cuts the **production** desktop build. Android is the
  exception: its production release is cut by an `android-v*` tag (above),
  never by a push to `main`.

Source gates (enforced as required status checks):

- PRs to `staging` must come from `dev` (`Staging branch source gate`).
- PRs to `main` must come from `staging` (`Main branch source gate`).

## Tag / release namespaces

Per-platform prefixes keep the Releases page unambiguous:

| Platform | Production tag        | Dev (prerelease) tag      | Trigger of dev build |
|----------|-----------------------|---------------------------|----------------------|
| Android  | `android-v<x.y.z>`    | `android-dev.<run#>`      | push to `staging`    |
| Desktop  | `desktop-v<x.y.z>`    | `desktop-dev.<run#>`      | push to `staging`    |
| iOS      | _(no release yet)_    | _(no release yet)_        | —                    |

- Desktop production tags are auto-bumped on a push to `main` from the latest
  `desktop-v*` tag. Android production tags are pushed by hand and never
  auto-bumped — the version is whatever the tag says.
- iOS is CI-only: it builds the FT8AFKit test suite and an unsigned simulator
  build to prove it compiles. A distributable `.ipa` needs an Apple Developer
  cert + provisioning profile / TestFlight, which are not wired up yet.

## One-time setup on GitHub (manual)

These cannot be done from a workflow file — do them in the repo settings:

1. **Create the `staging` branch** from `dev`:
   `git checkout dev && git pull && git checkout -b staging && git push -u origin staging`.
2. **Branch protection for `staging`** → Require status checks →
   add `Staging branch source gate / enforce-source-is-dev` (plus the platform
   gates `android-gate`, `desktop-gate`, `ios-gate` as desired).
3. **Branch protection for `main`** → Require status checks →
   add `Main branch source gate / enforce-source-is-staging`. If the old
   `enforce-source-is-dev` check was required on `main`, remove it — that gate
   now lives on `staging`.
4. **Play Console** → confirm the `PLAY_SERVICE_ACCOUNT_JSON` service account has
   release permission on the **production** track (it previously only needed
   internal). `android-v*` tags publish there once the secret is set.
