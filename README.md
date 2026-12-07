# Oxide Launcher

A small, local-only Android home screen. Fuzzy search over installed apps,
frecency ranking, optional web search, an arithmetic row, opt-in contact search
and an optional double-tap lock. The ranking, history and calculator live in a
Rust core (`launcher_core`); the Kotlin shell only enumerates, renders and
launches.

`plan.md` is the design source of truth. This README is the short version,
including the threat model.

## What it does not do

- No `INTERNET` permission: the app cannot open a socket, even by accident.
  Web search hands a query to the browser with an `Intent`.
- No `QUERY_ALL_PACKAGES`: a HOME app sees launchable activities through
  `LauncherApps`.
- No analytics, accounts, telemetry, crash reporting or ads.
- No wallpaper code and no bundled web view.
- No backing up of history; `allowBackup="false"` and all data extraction is
  excluded.

## Permissions

| Permission | When | Why |
| --- | --- | --- |
| `READ_CONTACTS` | Only if the user turns contact search on | Read contact display names to search them. Requested at runtime; a denial leaves the feature off. |
| `BIND_ACCESSIBILITY_SERVICE` | Only if the user enables the optional lock service | Perform `GLOBAL_ACTION_LOCK_SCREEN` on a double-tap. The service declares `canRetrieveWindowContent="false"`, listens only to its own package and does nothing else. |

The launcher role (`ROLE_HOME`) is requested through `RoleManager` and is the
only privileged capability the app needs to be a home screen.

## Threat model

| Threat | Mitigation |
| --- | --- |
| Data exfiltration | No network permission. History and settings are app-private files; `allowBackup="false"`. Nothing is uploaded. |
| Malicious app launching another app or activity | A launch goes only through `LauncherApps.startMainActivity` / `startShortcut`. Ids map to components in memory; no `Intent` is ever built from a stored string. |
| Shortcut or intent spoofing | Shortcut rows are resolved by `LauncherApps` and pinned to the package and user that produced them. |
| Tampered or corrupt history file | `postcard` decode failure resets history rather than crashing; the file is replaced atomically (write, fsync, rename). |
| Work profile / private space confusion | `Entry` carries the `UserHandle`; ids contain the stable user serial, and profiles are never mixed. |
| Contact exposure | Contact names are read only while the opt-in setting is on and `READ_CONTACTS` is held. They are ranked in memory, never written to the store (`Core::flush` drops `Kind::Contact`), never added to history, and never part of the empty-query home list. A row opening the contact card uses a `content://` URI built from the provider id. |
| Accessibility overreach | The optional service exists only for locking. It reads no window content, subscribes only to its own package's window changes and performs exactly one global action. It is never enabled by the app: the setting opens system Accessibility settings. |
| Overlay or tap-jacking | The HOME activity is the only exported activity; settings are `exported="false"`. The lock service is exported only behind the platform's `BIND_ACCESSIBILITY_SERVICE` permission. |
| Search URL injection | The web-search template must be an absolute `https` URL with exactly one `{query}` placeholder. The query is inserted as `Uri.encode(query)` and no format specifiers or alternate schemes are accepted. |

Scanner warnings about the accessibility service are expected and are one of the
reasons the feature is off by default and can be omitted entirely.

## Build and test

Requirements: a JDK 17, Android SDK with NDK 27.1 and `cargo-ndk`, and a Rust
`stable` toolchain (pinned in `rust-toolchain.toml`).

```sh
./ci.sh                     # everything CI runs
./gradlew :app:assembleDebug
```

Run Gradle from the repository root: it invokes `cargo ndk` and the Kotlin
bindings generator itself. Generated bindings and build output are never
committed. Releasing (offline signing, F-Droid) is covered in `docs/release.md`.

## Website

The promotion site is generated from `site/`, not hand-written:

```sh
python3 scripts/build-site.py              # -> site/dist (noindex preview)
python3 -m unittest discover -s site/tests
```

`site/content.json` holds the copy, `site/theme.json` the Golden Hour palette,
`site/template.html` the markup and `site/assets` the screenshots and icon. Copy
may use `{{version}}`, `{{min_sdk}}` and `{{min_android}}`; the generator fills
them from `CHANGELOG.md` and `app/build.gradle.kts`. The generator inlines the
CSS and rejects scripts, webfonts, external requests and broken links;
`--strict` also refuses a placeholder repository URL or an http base URL.
`.github/workflows/pages.yml` builds in that mode and deploys the result to
GitHub Pages. The published page has no scripts and no analytics, matching the
app's approach.

## Status

Milestones M0-M7 are implemented: core search and history, the Android shell,
work profiles, icons, settings, web search, the calculator, opt-in contacts,
double-tap lock, the hardening work, and release metadata. `plan.md` is the
design source of truth; `CHANGELOG.md` records user-visible changes and
`docs/release.md` is the release checklist.

## Verifying a release

Release APKs are signed with an offline key and published with a SHA-256 and a
detached PGP signature:

```sh
sha256sum -c app-release.apk.sha256
gpg --verify app-release.apk.asc app-release.apk
```

## Licence

Oxide Launcher is free software under the GNU General Public License, version 3
or later. See `LICENSE`.
