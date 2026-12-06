# Changelog

All notable changes to Oxide Launcher are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## 0.1.0 - 2026-12-02

### Added

- A HOME launcher with a single search box: fuzzy search over installed apps,
  frecency ranking, and launch history that survives restarts.
- Work-profile and private-space support; app ids carry the user, so entries
  never mix across profiles.
- A calculator row that evaluates arithmetic locally.
- Optional web search with DuckDuckGo, Google, Bing, Brave Search, Startpage or
  a custom `https` template containing exactly one `{query}`.
- A local-only settings screen: autosaved toggles, search-engine picker and a
  validated custom URL.
- Opt-in contact search. Names are read only while the setting is on and
  `READ_CONTACTS` is held; they are never written to the store or history.
- Optional double-tap lock through an accessibility service that reads no
  window content and performs one global action.

### Security

- No `INTERNET` permission: web search is an outbound `Intent`, and the app
  cannot open a socket.
- No `QUERY_ALL_PACKAGES`; apps are enumerated through `LauncherApps`.
- Release APK audit in CI for the permission and component inventory, a
  mobsfscan pass, Gradle dependency verification, `cargo audit`/`cargo deny`,
  fuzzing and byte-identical reproducible builds.
