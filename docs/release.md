# Releasing

The release APK is built reproducibly in CI and signed offline. F-Droid builds
from source; the only repository-side metadata it needs is the fastlane folder.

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

## 3. Build and sign (offline key)

```sh
./gradlew clean :app:assembleRelease

export KEYSTORE=$HOME/keys/oxide-release.jks
export KEY_ALIAS=oxide
export KEYSTORE_PASSWORD=...   # or read it from your password manager
export KEY_PASSWORD=...
export GPG_KEY_ID=...          # optional, for the detached signature
scripts/sign-release.sh app/build/outputs/apk/release/app-release-unsigned.apk dist
```

The script writes `dist/app-release.apk`, `app-release.apk.sha256` and, with
`GPG_KEY_ID`, `app-release.apk.asc`. It verifies the signature before printing
the checksum. Never put the keystore or its passwords in the repository or CI.

## 4. Publish

- Tag the signed commit `v<versionName>` and push the tag.
- Attach the APK, `.sha256` and `.asc` to the tag's release notes (use the
  matching section of `CHANGELOG.md`).
- Check out the tag and rebuild: the unsigned APK must match CI's; signing only
  adds the signature block.

## 5. F-Droid

The fastlane title, descriptions and changelogs are already in the repository;
F-Droid picks them up at the build commit. The build recipe lives in
[fdroiddata](https://gitlab.com/fdroid/fdroiddata), not here. It has to:

- check out the release tag and build from the repository root with Gradle;
- provide Rust `stable` and `cargo-ndk` (the Gradle build runs `cargo ndk` and
  the `bindgen` binary), plus NDK 27.1 and build-tools 35.0.0;
- use `assembleRelease` and take `app/build/outputs/apk/release/*.apk`.

A starting point (validate it in a merge request against fdroiddata; the
buildserver image changes):

```yaml
Builds:
  - versionName: 0.1.0
    versionCode: 1
    commit: v0.1.0
    gradle:
      - assembleRelease
    ndk: 27.1.12297006
    prebuild: |
      curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --profile minimal
      . "$HOME/.cargo/env"
      cargo install cargo-ndk --version 4.1.2 --locked
      sed -i 's/^sdk.dir=.*//' local.properties || true
```

F-Droid can reproduce the APK from the tag because CI already compares two
clean builds byte-for-byte; the signing key stays offline.

## 6. Promotion site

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
