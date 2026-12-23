"""Offline tests for the GitHub Pages subpath, downloads and feedback routes."""
from html.parser import HTMLParser
from pathlib import Path
import re
import unittest
from urllib.parse import unquote, urlsplit
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
CODE = "https://github.com/matrix-matrix/cozyting"
PORTAL = CODE + "-link"


class Markup(HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.elements = []
        self.feed(text)

    def handle_starttag(self, tag, attrs):
        self.elements.append((tag, dict(attrs)))


class Portal(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.page = Markup((DOCS / "index.html").read_text(encoding="utf8"))
        cls.ids = [attrs["id"] for tag, attrs in cls.page.elements if "id" in attrs]
        cls.urls = [attrs["href"] for tag, attrs in cls.page.elements if tag == "a"]

    def test_local_assets_and_anchors(self):
        self.assertEqual(len(set(self.ids)), len(self.ids))
        for tag, attrs in self.page.elements:
            if tag == "img":
                self.assertIn("alt", attrs)
                if attrs["src"] != "assets/link.ico":  # adjacent wordmark labels the icon
                    self.assertTrue(attrs["alt"])
            for attr in ["src", "href"]:
                if attr not in attrs:
                    continue
                url = urlsplit(attrs[attr])
                if url.netloc:
                    self.assertEqual(url.scheme, "https")
                elif url.path:
                    self.assertFalse(url.path.startswith("/"), url)
                    p = (DOCS / unquote(url.path)).resolve()
                    self.assertTrue(p.is_relative_to(DOCS) and p.exists(), url)
                else:
                    self.assertIn(url.fragment, self.ids)
        ElementTree.parse(DOCS / "assets/rooms.svg")
        ElementTree.parse(DOCS / "sitemap.xml")
        self.assertTrue((DOCS / ".nojekyll").is_file())

    def test_routes_and_guides(self):
        routes = {a["data-route"] for _, a in self.page.elements if "data-route" in a}
        self.assertEqual(routes, {"phone", "pc", "both", "local"})
        tabs = {a["data-tab"] for _, a in self.page.elements if "data-tab" in a}
        self.assertEqual(tabs, {"mobile", "win", "mix"})
        self.assertTrue(tabs <= set(self.ids))
        for _, attrs in self.page.elements:
            if "data-tab" in attrs or "data-route" in attrs:
                self.assertIn(attrs.get("aria-pressed"), ("true", "false"))

    def test_release_links_and_feedback(self):
        self.assertIn(CODE + "/releases/latest", self.urls)
        downloads = {a["data-os"]: a["href"] for _, a in self.page.elements if "data-os" in a}
        self.assertEqual(set(downloads), {"windows", "android"})
        for platform, url in downloads.items():
            prefix, suffix = (("CozyTing-Windows-", "-x64-Setup.exe") if platform == "windows"
                              else ("CozyTing-Link-Android-", "-arm64-v8a.apk"))
            self.assertRegex(url, "^" + re.escape(CODE + "/releases/download/v") +
                             r"(\d+\.\d+\.\d+)/" + prefix + r"\1" + re.escape(suffix) + "$")
        for path in ("/issues/new/choose", "/discussions", "/security/advisories/new"):
            self.assertIn(PORTAL + path, self.urls)
        forms = ROOT / ".github/ISSUE_TEMPLATE"
        self.assertEqual(len(list(forms.glob("0*.yml"))), 6)
        self.assertTrue((forms / "04-device.yml").exists())

    def test_markdown_links(self):
        for file in ROOT.glob("*.md"):
            for href in re.findall(r'(?:\]\(|src=")([^)" ]+)', file.read_text(encoding="utf8")):
                url = urlsplit(href)
                if not url.netloc and url.path:
                    self.assertTrue((ROOT / unquote(url.path)).exists(), href)
                self.assertNotIn("JasirVoriya/cozyting/issues", href)


if __name__ == "__main__":
    unittest.main(verbosity=2)
