# Releasing

The release APK is built reproducibly in CI; pushing a `v<versionName>` tag
signs it with the repository secrets and publishes the GitHub release. F-Droid
builds from source and cannot take an uploaded APK: its build recipe lives in
the fdroiddata repository (kept here as `fdroid/dev.oxide.launcher.yml`) and
the fastlane metadata is read from the tagged commit.

Licence: GPL-3.0-or-later (`LICENSE`).

## 1. Bump the version

- `app/build.gradle.kts`: `versionCode` and `versionName`.
- `Cargo.toml`: `[workspace.package] version`, if it changed.
- `CHANGELOG.md` and `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
- `fastlane/metadata/android/en-US/full_description.txt` when features change.

## 2. Verify

```sh
./ci.sh                                   # Rust, Android, APK audit, scanner, budget
./gradlew :app:connectedDebugAndroidTest  # on a device/emulator
```

The release job in `ci.yml` must be green: the APK is byte-identical across two
clean builds, inside the size budget, and keeps the permission/component
inventory.

## 3. Signing key

The release workflow signs the APK in CI with a keystore held in repository
secrets — never in the repository itself. One-time setup:

```sh
keytool -genkeypair -v -keystore oxide-release.jks -alias oxide \
  -keyalg RSA -keysize 4096 -validity 10000
# Back the keystore up offline. Losing it means existing installs can never
# update: Android refuses an update signed with a different key.
gh secret set KEYSTORE_BASE64 < <(base64 -w0 oxide-release.jks)
gh secret set KEYSTORE_PASSWORD
gh secret set KEY_ALIAS --body oxide
gh secret set KEY_PASSWORD
```

`scripts/sign-release.sh` still signs a locally built APK the same way (and
adds a detached PGP signature with `GPG_KEY_ID`); the release workflow calls
it with the secrets.

## 4. Publish

- Bump nothing else: tag the commit `v<versionName>` and push the tag.
- `.github/workflows/release.yml` takes it from there:
  - checks the tag matches the Gradle and Cargo versions and that
    `CHANGELOG.md` has its section (the section becomes the release notes);
  - builds the release APK and re-runs the APK audit and the size budget;
  - signs it with the repository secrets and publishes the GitHub release
    with `oxide-launcher-<version>.apk` and its `.sha256`.
- The tag should point at a commit that passed CI on `main`: ci.yml compares
  two clean builds byte-for-byte, so the release APK is reproducible.

## 5. F-Droid

F-Droid does not take uploaded APKs: it builds from source. The submission is
a merge request to [fdroiddata](https://gitlab.com/fdroid/fdroiddata) that adds
`fdroid/dev.oxide.launcher.yml` from this repository as
`metadata/dev.oxide.launcher.yml`; the fastlane title, descriptions, changelogs,
icon and screenshots under `fastlane/metadata/android/en-US/` are read from the
tagged commit. Run `fdroid lint dev.oxide.launcher` against the fdroiddata
checkout and validate the recipe in the merge request — the buildserver image
changes:

- the recipe checks out the release tag and builds from the repository root
  with Gradle (`assembleRelease`);
- it provides Rust `stable` and `cargo-ndk` in a prebuild step (the Gradle
  build runs `cargo ndk` and the `bindgen` binary), plus NDK 27.1 and
  build-tools 36.0.0;
- F-Droid signs the build with its own key, so an F-Droid install cannot
  update from the GitHub-release APK — Android refuses an update signed with
  a different key. Users pick one source.

F-Droid can reproduce the APK from the tag because CI already compares two
clean builds byte-for-byte.

## 6. Installing with Obtainium

- **GitHub releases**: add the repository (https://github.com/facorazza/oxide-launcher) as an app source in
  Obtainium; it tracks the tag releases and installs or updates the APK
  asset. The first release only exists once the first tag has run the release
  workflow.
- **F-Droid**: once the fdroiddata merge request is merged, the app appears in
  the F-Droid repository (https://f-droid.org); add it from Obtainium's F-Droid
  source or install it from the F-Droid client.

The two sources sign differently (F-Droid signs with its own key), so an
install from one cannot be updated from the other; pick one.

## 7. Promotion site

The site in `site/` is generated, and only the generated `site/dist` is
published. One-time setup in the repository:

- Settings → Pages → Build and deployment → Source: **GitHub Actions**. No
  branch folder is needed; `.github/workflows/pages.yml` uploads the artifact.
- Optional: set a custom domain there. `actions/configure-pages` passes the
  resulting base URL to the generator, so the canonical link, Open Graph image
  and sitemap follow it automatically.

Updating it:

```sh
# Copy in site/content.json, colours in site/theme.json, markup in
# site/template.html, screenshots and icon in site/assets.
python3 scripts/build-site.py \
  --base-url https://facorazza.github.io/oxide-launcher/ --strict
python3 -m http.server -d site/dist 8000   # preview at http://localhost:8000
```

Without `--base-url` the build is a preview: it writes `robots.txt` with
`Disallow: /`, adds a `noindex` meta tag and omits the canonical link and
sitemap, so a preview is never indexable. The repository URL comes from
`site/content.json` (`facorazza/oxide-launcher`) unless `--repo` overrides it.
`--strict` rejects a placeholder repository, a missing or non-https base URL,
unrendered tokens, broken local links, external images or fonts, and any
`<script>`.

The generator takes the version from the top `##` heading in `CHANGELOG.md` and
the minimum API level from `app/build.gradle.kts`, then fills the version,
Android name and API level into the copy, footer and install note. A new API
level without an entry in the generator's `ANDROID_NAMES` fails the build
instead of rendering a wrong Android name. Pushing to `main` rebuilds and
deploys the site after its tests pass; run `./ci.sh` if you changed the
template.
