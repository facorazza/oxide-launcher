#!/usr/bin/env python3
"""Generate the static promotion site into site/dist.

Sources: site/content.json (copy), site/theme.json (Golden Hour tokens),
site/template.html (markup) and site/assets (images). The output inlines all
CSS and has no scripts, webfonts or external requests, so it works from any
static host and from file://. No third-party dependencies.

Every build is checked: local links and assets must resolve, external media is
rejected, and no unrendered template token may survive. --strict additionally
requires a real repository URL and an https base URL, and is what the Pages
workflow uses so a placeholder site can never be published.
"""

from __future__ import annotations

import argparse
import html
import json
import re
import shutil
import sys
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlparse
from xml.sax.saxutils import escape as xml_escape

ROOT = Path(__file__).resolve().parent.parent
SITE = ROOT / "site"
CONTENT = SITE / "content.json"
THEME = SITE / "theme.json"
TEMPLATE = SITE / "template.html"
ASSETS = SITE / "assets"
DEFAULT_OUT = SITE / "dist"
FASTLANE = ROOT / "fastlane" / "metadata" / "android" / "en-US"
CHANGELOG = ROOT / "CHANGELOG.md"
GRADLE = ROOT / "app" / "build.gradle.kts"

PLACEHOLDER = "OWNER"
LOCAL_HOSTS = {"localhost", "127.0.0.1", "::1"}
# Marketing names for the API levels the app can target. minSdk comes from
# Gradle; a new API level without an entry fails the build rather than
# rendering "Android 37+".
ANDROID_NAMES = {29: "10", 33: "13", 34: "14", 35: "15", 36: "16", 37: "17"}
BLOCK = re.compile(r"\{\{#([\w.]+)\}\}(.*?)\{\{/\1\}\}", re.S)
VARIABLE = re.compile(r"\{\{([\w.]+)\}\}")
COLOR = re.compile(r"^#[0-9a-f]{6}$")
TOKEN = re.compile(r"[a-z0-9-]+$")


class BuildError(Exception):
    """A problem the caller can fix in the sources."""


def load_json(path: Path) -> dict:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except OSError as exc:
        raise BuildError(f"cannot read {path.relative_to(ROOT)}: {exc}") from exc
    except json.JSONDecodeError as exc:
        raise BuildError(f"{path.relative_to(ROOT)} is not valid JSON: {exc}") from exc


def lookup(context: dict, path: str):
    value = context
    for part in path.split("."):
        if not isinstance(value, dict) or part not in value:
            raise KeyError(path)
        value = value[part]
    return value


def render(text: str, context: dict) -> str:
    """Expand {{#blocks}} and {{variables}} with HTML-escaped values."""

    def block(match: re.Match[str]) -> str:
        path, body = match.group(1), match.group(2)
        try:
            value = lookup(context, path)
        except KeyError:
            return ""
        if isinstance(value, list):
            rendered = []
            for item in value:
                local = dict(context)
                if isinstance(item, dict):
                    local.update(item)
                else:
                    local["value"] = item
                rendered.append(render(body, local))
            return "".join(rendered)
        return render(body, context) if value else ""

    text = BLOCK.sub(block, text)

    def variable(match: re.Match[str]) -> str:
        path = match.group(1)
        try:
            value = lookup(context, path)
        except KeyError as exc:
            raise BuildError(f"unknown template variable {{{{{path}}}}}") from exc
        if isinstance(value, (dict, list)):
            raise BuildError(f"template variable {{{{{path}}}}} is not a scalar")
        return html.escape(str(value))

    return VARIABLE.sub(variable, text)


def theme_vars(theme: dict) -> str:
    colors = theme.get("colors")
    fonts = theme.get("fonts")
    if not isinstance(colors, dict) or not isinstance(fonts, dict):
        raise BuildError("site/theme.json needs 'colors' and 'fonts' objects")
    lines = []
    for key, value in colors.items():
        if not TOKEN.fullmatch(key):
            raise BuildError(f"theme colour name {key!r} is not a CSS token")
        if not isinstance(value, str) or not COLOR.fullmatch(value):
            raise BuildError(f"theme colour {key!r} must be a #rrggbb value")
        lines.append(f"  --{key}: {value};")
    for key, value in fonts.items():
        if not TOKEN.fullmatch(key):
            raise BuildError(f"theme font name {key!r} is not a CSS token")
        if not isinstance(value, str) or re.search(r"[\"';{}]|url\(|@import", value):
            raise BuildError(f"theme font {key!r} must be a plain font stack")
        lines.append(f"  --font-{key}: {value};")
    return "\n".join(lines)


def repo_file(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except OSError as exc:
        raise BuildError(f"cannot read {path.relative_to(ROOT)}: {exc}") from exc


def version_from_changelog() -> str:
    match = re.search(r"^##\s+\[?(\d+\.\d+\.\d+)\]?", repo_file(CHANGELOG), re.M)
    if not match:
        raise BuildError("CHANGELOG.md has no '## x.y.z' heading")
    return match.group(1)


def min_sdk_from_gradle() -> str:
    match = re.search(r"\bminSdk\s*=\s*(\d+)", repo_file(GRADLE))
    if not match:
        raise BuildError("app/build.gradle.kts has no minSdk assignment")
    return match.group(1)


def android_name(min_sdk: str) -> str:
    name = ANDROID_NAMES.get(int(min_sdk))
    if not name:
        raise BuildError(f"API level {min_sdk} has no Android name; add it to ANDROID_NAMES")
    return name


def meta_description(short: str, lede: str, limit: int = 158) -> str:
    parts = [short.strip()]
    for sentence in re.split(r"(?<=[.!?])\s+", lede.strip()):
        candidate = " ".join([*parts, sentence])
        if len(candidate) > limit:
            break
        parts.append(sentence)
    return " ".join(parts)


class Collector(HTMLParser):
    """Collect links, ids and script tags from the rendered page."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.ids: set[str] = set()
        self.links: list[tuple[str, str, str, str | None]] = []
        self.scripts = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        values = {key: value for key, value in attrs}
        if values.get("id"):
            self.ids.add(values["id"] or "")
        if tag == "script":
            self.scripts += 1
        for name in ("href", "src"):
            value = values.get(name)
            if value is not None:
                self.links.append((tag, name, value, values.get("rel")))


def check_output(out: Path, repo: str, strict: bool) -> None:
    index = out / "index.html"
    if not index.is_file():
        raise BuildError("the build did not write index.html")
    text = index.read_text(encoding="utf-8")
    if "{{" in text or "}}" in text:
        raise BuildError("the page contains an unrendered {{token}}")

    collector = Collector()
    collector.feed(text)
    if collector.scripts:
        raise BuildError("the page contains a <script>; the site ships no JavaScript")

    root = out.resolve()
    for tag, name, value, rel in collector.links:
        if value.startswith("#"):
            if value[1:] not in collector.ids:
                raise BuildError(f"link {value!r} has no matching id")
            continue
        parsed = urlparse(value)
        if parsed.scheme in ("http", "https"):
            if parsed.scheme == "http" and parsed.hostname not in LOCAL_HOSTS:
                raise BuildError(f"insecure external link {value!r}")
            if name == "src":
                raise BuildError(f"external resource {value!r}; assets must be local")
            if tag == "link" and rel != "canonical":
                raise BuildError(f"external <link rel={rel!r}> to {value!r}")
            continue
        if parsed.scheme:
            raise BuildError(f"unsupported link scheme in {value!r}")
        target = (root / unquote(parsed.path).lstrip("/")).resolve()
        if target != root and root not in target.parents:
            raise BuildError(f"link {value!r} escapes the output directory")
        if not target.exists():
            raise BuildError(f"link {value!r} points at a missing file")

    if strict and (PLACEHOLDER in text or PLACEHOLDER in repo):
        raise BuildError(
            "the repository URL still contains the OWNER placeholder; "
            "set it in site/content.json or pass --repo"
        )


def write_sitemap(out: Path, base_url: str) -> None:
    sitemap = (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n'
        f"  <url><loc>{xml_escape(base_url)}</loc></url>\n"
        "</urlset>\n"
    )
    (out / "sitemap.xml").write_text(sitemap, encoding="utf-8")
    robots = f"User-agent: *\nAllow: /\n\nSitemap: {base_url}sitemap.xml\n"
    (out / "robots.txt").write_text(robots, encoding="utf-8")


def write_preview_robots(out: Path) -> None:
    (out / "robots.txt").write_text("User-agent: *\nDisallow: /\n", encoding="utf-8")


def guard_output(out: Path) -> Path:
    resolved = out.resolve()
    for protected in (ROOT.resolve(), SITE.resolve()):
        if resolved == protected or protected.is_relative_to(resolved):
            raise BuildError(f"refusing to write the site into {resolved}")
    # Anything else inside site/ is a source (assets, tests) or the generator's
    # input; only the build directory may be replaced there.
    dist = DEFAULT_OUT.resolve()
    if resolved.is_relative_to(SITE.resolve()) and resolved != dist and dist not in resolved.parents:
        raise BuildError(f"output inside site/ must stay under {dist}")
    return resolved


def normalise_base_url(base_url: str | None, strict: bool) -> str | None:
    if not base_url:
        if strict:
            raise BuildError("--strict needs --base-url (for example https://owner.github.io/oxide-launcher/)")
        return None
    parsed = urlparse(base_url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise BuildError(f"--base-url {base_url!r} is not an absolute URL")
    if strict and parsed.scheme != "https":
        raise BuildError("--strict needs an https --base-url")
    return base_url if base_url.endswith("/") else f"{base_url}/"


def build(
    out: Path = DEFAULT_OUT,
    *,
    repo: str | None = None,
    base_url: str | None = None,
    strict: bool = False,
) -> Path:
    content = load_json(CONTENT)
    theme = load_json(THEME)
    template = repo_file(TEMPLATE)
    short = repo_file(FASTLANE / "short_description.txt").strip()
    lede = content["hero"]["lede"]

    repo_url = (repo or content.get("repo") or "").strip().rstrip("/")
    if not repo_url:
        raise BuildError("no repository URL: set 'repo' in site/content.json or pass --repo")
    if strict and PLACEHOLDER in repo_url:
        raise BuildError("the repository URL still contains the OWNER placeholder; pass --repo")
    parsed_repo = urlparse(repo_url)
    if parsed_repo.scheme != "https" or not parsed_repo.hostname:
        raise BuildError(f"repository URL {repo_url!r} must be an absolute https URL")

    base = normalise_base_url(base_url, strict)
    if strict and not base:
        raise BuildError("--strict needs --base-url")

    sdk = min_sdk_from_gradle()
    context = {
        **content,
        "repo": repo_url,
        "version": version_from_changelog(),
        "min_sdk": sdk,
        "min_android": android_name(sdk),
        "description": meta_description(short, lede),
        "page_title": f"{content['name']} — {short}",
        "theme_vars": theme_vars(theme),
        "source_url": repo_url,
        "release_url": f"{repo_url}/releases/latest",
        "releases_url": f"{repo_url}/releases",
        "changelog_url": f"{repo_url}/blob/main/CHANGELOG.md",
        "license_url": f"{repo_url}/blob/main/LICENSE",
        "threat_model_url": f"{repo_url}/blob/main/README.md#threat-model",
        "canonical": base or "",
        "preview": "" if base else "1",
        "og_image": f"{base}assets/icon-512.png" if base else "",
    }

    # Content strings may reference repository facts as well ({{min_sdk}},
    # {{min_android}}, {{version}}); the second pass expands those after the
    # template has been rendered and escaped.
    page = render(render(template, context), context)
    target = guard_output(Path(out))
    if target.exists():
        if not target.is_dir():
            raise BuildError(f"{target} exists and is not a directory")
        shutil.rmtree(target)
    target.mkdir(parents=True)
    (target / "index.html").write_text(page, encoding="utf-8")
    shutil.copytree(ASSETS, target / "assets")
    (target / ".nojekyll").write_text("", encoding="utf-8")
    if base and PLACEHOLDER not in repo_url:
        write_sitemap(target, base)
    else:
        write_preview_robots(target)
    check_output(target, repo_url, strict)
    return target


def summarise(out: Path) -> str:
    files = [path for path in out.rglob("*") if path.is_file()]
    total = sum(path.stat().st_size for path in files)
    return f"built {len(files)} files, {total / 1024:.1f} KiB, into {out}"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="build-site.py",
        description="Generate the Oxide Launcher promotion site (site/dist).",
    )
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="output directory (default: site/dist)")
    parser.add_argument("--repo", help="project URL; overrides site/content.json")
    parser.add_argument("--base-url", help="published base URL, e.g. https://owner.github.io/oxide-launcher/")
    parser.add_argument(
        "--strict",
        action="store_true",
        help="fail on a placeholder repository, a missing https base URL or unrendered tokens",
    )
    args = parser.parse_args(argv)
    try:
        out = build(args.out, repo=args.repo, base_url=args.base_url, strict=args.strict)
    except BuildError as exc:
        print(f"build-site: error: {exc}", file=sys.stderr)
        return 2
    print(summarise(out))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
