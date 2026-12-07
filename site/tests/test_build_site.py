"""Tests for scripts/build-site.py.

Run with: python3 -m unittest discover -s site/tests
"""

from __future__ import annotations

import importlib.util
import json
import math
import re
import struct
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("build_site", ROOT / "scripts" / "build-site.py")
assert SPEC and SPEC.loader
build_site = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(build_site)

REPO = "https://github.com/oxide-launcher/oxide-launcher"
BASE = "https://oxide-launcher.github.io/oxide-launcher/"


def contrast(foreground: str, background: str) -> float:
    """WCAG relative contrast for two #rrggbb colours."""

    def luminance(value: str) -> float:
        channels = [int(value[i : i + 2], 16) / 255 for i in (1, 3, 5)]
        linear = [c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4 for c in channels]
        return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]

    lighter, darker = sorted((luminance(foreground), luminance(background)), reverse=True)
    return (lighter + 0.05) / (darker + 0.05)


class SiteBuildTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.out = Path(self.tmp.name) / "site"

    def build(self, **options):
        settings = {"repo": REPO, "base_url": BASE, "strict": True}
        settings.update(options)
        return build_site.build(self.out, **settings)

    def assert_build_fails(self, message: str, **options) -> None:
        with self.assertRaises(build_site.BuildError) as raised:
            self.build(**options)
        self.assertIn(message, str(raised.exception))

    # Rendering -----------------------------------------------------------------

    def test_blocks_expand_and_values_are_escaped(self) -> None:
        page = build_site.render(
            "<ul>{{#items}}<li>{{name}}</li>{{/items}}</ul>",
            {"items": [{"name": "a & b"}, {"name": "<script>"}]},
        )
        self.assertEqual(page, "<ul><li>a &amp; b</li><li>&lt;script&gt;</li></ul>")

    def test_missing_conditionals_are_skipped_and_unknown_variables_fail(self) -> None:
        self.assertEqual(build_site.render("a{{#missing}}b{{/missing}}c", {}), "ac")
        with self.assertRaises(build_site.BuildError):
            build_site.render("{{nope}}", {})

    def test_meta_description_keeps_whole_sentences(self) -> None:
        description = build_site.meta_description(
            "Short description.",
            "First sentence is here. Second sentence " + "and more text " * 20 + ".",
        )
        self.assertEqual(description, "Short description. First sentence is here.")
        self.assertLessEqual(len(description), 158)
        self.assertTrue(description.endswith("."))

    # Theme ---------------------------------------------------------------------

    def test_theme_tokens_come_from_the_theme_file(self) -> None:
        theme = build_site.load_json(build_site.THEME)
        css = build_site.theme_vars(theme)
        for name, value in theme["colors"].items():
            self.assertIn(f"--{name}: {value};", css)
        self.assertIn("--font-sans:", css)
        with self.assertRaises(build_site.BuildError):
            build_site.theme_vars({"colors": {"oops": "red"}, "fonts": {}})
        with self.assertRaises(build_site.BuildError):
            build_site.theme_vars({"colors": {}, "fonts": {"sans": "url(https://x.test/f.woff)"}})

    def test_theme_contrast_meets_wcag_aa(self) -> None:
        colors = build_site.load_json(build_site.THEME)["colors"]
        pairs = [
            ("ink", "paper", 7.0),
            ("ink-strong", "paper", 7.0),
            ("ink-soft", "paper", 4.5),
            ("cream", "chocolate", 7.0),
            ("mustard", "chocolate", 4.5),
            ("terracotta-ink", "paper", 4.5),
            ("ink-strong", "mustard", 4.5),
        ]
        for foreground, background, minimum in pairs:
            with self.subTest(pair=f"{foreground}/{background}"):
                self.assertGreaterEqual(contrast(colors[foreground], colors[background]), minimum)

    # The built site ------------------------------------------------------------

    def test_strict_build_is_self_contained(self) -> None:
        out = self.build()
        page = (out / "index.html").read_text(encoding="utf-8")
        self.assertIn("Oxide Launcher", page)
        self.assertNotIn("{{", page)
        self.assertNotIn("http://", page)
        self.assertNotIn("<script", page)
        self.assertNotIn("OWNER", page)
        self.assertIn(f"Android {build_site.android_name(build_site.min_sdk_from_gradle())}+", page)
        self.assertIn(f"API {build_site.min_sdk_from_gradle()}", page)
        self.assertIn(build_site.version_from_changelog(), page)
        self.assertTrue((out / "assets" / "icon.svg").is_file())
        self.assertTrue((out / "assets" / "screens" / "home.png").is_file())

    def test_android_names_map_from_the_api_level(self) -> None:
        self.assertEqual(build_site.android_name("33"), "13")
        self.assertEqual(build_site.android_name("36"), "16")
        with self.assertRaises(build_site.BuildError):
            build_site.android_name("99")

    def test_strict_build_emits_canonical_sitemap_and_crawlable_robots(self) -> None:
        out = self.build()
        page = (out / "index.html").read_text(encoding="utf-8")
        self.assertIn(f'<link rel="canonical" href="{BASE}">', page)
        sitemap = (out / "sitemap.xml").read_text(encoding="utf-8")
        self.assertIn(f"<loc>{BASE}</loc>", sitemap)
        robots = (out / "robots.txt").read_text(encoding="utf-8")
        self.assertIn("Allow: /", robots)
        self.assertIn(f"Sitemap: {BASE}sitemap.xml", robots)

    def test_preview_build_is_noindex_and_has_no_canonical(self) -> None:
        out = build_site.build(self.out, strict=False)
        page = (out / "index.html").read_text(encoding="utf-8")
        self.assertNotIn('rel="canonical"', page)
        self.assertIn('<meta name="robots" content="noindex">', page)
        self.assertFalse((out / "sitemap.xml").exists())
        self.assertIn("Disallow: /", (out / "robots.txt").read_text(encoding="utf-8"))
        self.assertNotIn("OWNER", page)

    def test_strict_rejects_placeholder_and_plain_http(self) -> None:
        self.assert_build_fails("OWNER placeholder", repo="https://github.com/OWNER/oxide-launcher")
        self.assert_build_fails("https", base_url="http://localhost:8000/")
        with self.assertRaises(build_site.BuildError):
            build_site.normalise_base_url(None, strict=True)

    def test_http_base_url_is_fine_for_a_local_preview(self) -> None:
        self.assertEqual(build_site.normalise_base_url("http://localhost:8000", strict=False), "http://localhost:8000/")

    def test_output_directory_guard(self) -> None:
        for path in (ROOT, build_site.SITE, ROOT.parent, build_site.SITE / "assets", build_site.SITE / "tests"):
            with self.subTest(path=str(path)), self.assertRaises(build_site.BuildError):
                build_site.guard_output(path)

    def test_an_output_path_that_is_a_file_is_rejected(self) -> None:
        target = Path(self.tmp.name) / "site"
        target.write_text("not a directory", encoding="utf-8")
        with self.assertRaises(build_site.BuildError):
            build_site.build(target, repo=REPO, strict=False)

    # Output checks -------------------------------------------------------------

    def test_a_broken_local_link_is_rejected(self) -> None:
        out = self.build()
        index = out / "index.html"
        index.write_text(index.read_text().replace("</main>", '<a href="missing.html">x</a></main>'), encoding="utf-8")
        with self.assertRaises(build_site.BuildError):
            build_site.check_output(out, REPO, strict=True)

    def test_a_missing_fragment_is_rejected(self) -> None:
        out = self.build()
        index = out / "index.html"
        index.write_text(index.read_text().replace("</main>", '<a href="#nowhere">x</a></main>'), encoding="utf-8")
        with self.assertRaises(build_site.BuildError):
            build_site.check_output(out, REPO, strict=True)

    def test_external_media_and_scripts_are_rejected(self) -> None:
        out = self.build()
        index = out / "index.html"
        original = index.read_text()
        for injected in ('<img src="https://example.test/pixel.png" alt="">', "<script>void 0</script>"):
            with self.subTest(injected=injected):
                index.write_text(original.replace("</main>", f"{injected}</main>"), encoding="utf-8")
                with self.assertRaises(build_site.BuildError):
                    build_site.check_output(out, REPO, strict=True)

    # Content invariants --------------------------------------------------------

    def test_every_screenshot_has_alt_text_and_real_dimensions(self) -> None:
        content = build_site.load_json(build_site.CONTENT)
        images = [content["hero"]["image"], *content["screens"]]
        for image in images:
            with self.subTest(src=image["src"]):
                self.assertTrue(image["alt"].strip())
                self.assertTrue((build_site.SITE / image["src"]).is_file())
        for screen in content["screens"]:
            self.assertGreater(screen["width"], 0)
            self.assertGreater(screen["height"], 0)

    def test_content_json_is_valid_and_links_are_https(self) -> None:
        content = json.loads(build_site.CONTENT.read_text(encoding="utf-8"))
        self.assertTrue(content["repo"].startswith("https://"))
        for feature in content["features"]:
            self.assertTrue(feature["title"].strip())
            self.assertTrue(feature["body"].strip())


class IconAssetTest(unittest.TestCase):
    """The raster icons are committed renders of site/assets/icon.svg."""

    SIZES = {
        "favicon.png": 32,
        "icon-192.png": 192,
        "icon-512.png": 512,
        "apple-touch-icon.png": 180,
    }
    RING = (
        "M54,36a18,18 0 1,0 0,36a18,18 0 1,0 0,-36z"
        "M54,43a11,11 0 1,1 0,22a11,11 0 1,1 0,-22z"
    )
    HANDLE = (
        "M67.082,62.132L76.261,71.311A3.5,3.5 0 0,1 71.311,76.261"
        "L62.132,67.082A3.5,3.5 0 0,1 67.082,62.132Z"
    )

    def png_header(self, name: str) -> tuple[int, int, int, int]:
        data = (build_site.ASSETS / name).read_bytes()
        self.assertEqual(data[:8], b"\x89PNG\r\n\x1a\n")
        width, height = struct.unpack(">II", data[16:24])
        bit_depth, colour_type = data[24], data[25]
        return width, height, bit_depth, colour_type

    def test_pngs_are_square_and_the_expected_size(self) -> None:
        for name, size in self.SIZES.items():
            with self.subTest(name=name):
                width, height, depth, _ = self.png_header(name)
                self.assertEqual((width, height, depth), (size, size, 8))

    def test_the_apple_icon_is_opaque(self) -> None:
        # iOS applies its own mask, so a transparent corner would show through.
        _, _, _, colour_type = self.png_header("apple-touch-icon.png")
        self.assertIn(colour_type, (0, 2))

    def test_the_svg_is_the_108dp_adaptive_icon(self) -> None:
        svg = (build_site.ASSETS / "icon.svg").read_text(encoding="utf-8")
        self.assertIn('viewBox="0 0 108 108"', svg)
        self.assertIn('fill="#b7410e"', svg)
        self.assertNotIn("<script", svg)

    def test_the_svg_background_matches_the_app_adaptive_icon(self) -> None:
        svg = (build_site.ASSETS / "icon.svg").read_text(encoding="utf-8")
        colours = (
            ROOT / "app" / "src" / "main" / "res" / "values" / "colors.xml"
        ).read_text(encoding="utf-8")
        match = re.search(r'name="ic_launcher_background">(#[0-9A-Fa-f]{6})<', colours)
        assert match
        self.assertIn(f'fill="{match.group(1).lower()}"', svg)

    def test_the_site_and_app_icons_share_the_glyph(self) -> None:
        app = (
            ROOT / "app" / "src" / "main" / "res" / "drawable" / "ic_launcher_foreground.xml"
        ).read_text(encoding="utf-8")
        svg = (build_site.ASSETS / "icon.svg").read_text(encoding="utf-8")
        for path in (self.RING, self.HANDLE):
            with self.subTest(path=path[:16]):
                self.assertIn(path, app)
                self.assertIn(path, svg)

    def test_the_handle_fits_the_66dp_safe_zone(self) -> None:
        # The handle's end cap is the furthest point from the lens centre.
        end = re.search(r"L([0-9.]+),([0-9.]+)A", self.HANDLE)
        radius = re.search(r"A([0-9.]+)", self.HANDLE)
        assert end and radius
        distance = math.hypot(float(end.group(1)) - 54, float(end.group(2)) - 54)
        self.assertLess(distance + float(radius.group(1)), 33.0)


if __name__ == "__main__":
    unittest.main()
