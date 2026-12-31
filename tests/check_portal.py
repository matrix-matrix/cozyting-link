"""Offline tests for the GitHub Pages subpath, downloads and feedback routes."""
from html.parser import HTMLParser
from pathlib import Path
import re
import json
import subprocess
import unittest
import sys
import tempfile
from urllib.parse import unquote, urlsplit
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
CODE = "https://github.com/matrix-matrix/cozyting-link"
PORTAL = CODE
sys.path.insert(0, str(ROOT / "scripts"))
import readme_images as images
import build_readme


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

    def test_source_and_room_instructions(self):
        html = (DOCS / "index.html").read_text(encoding="utf8")
        win, rest = html.split('id="win">', 1)[1].split('id="mobile">', 1)
        mobile = rest.split('id="mix">', 1)[0]
        self.assertLess(win.index("「小米妙播」"), win.index("勾选"))
        for phrase in ("全局模式", "单 App 模式", "手机本地播放"):
            self.assertIn(phrase, mobile)
        self.assertNotIn("兼容模式", mobile)

    def test_pc_player_drawer_and_platform_versions(self):
        feed = json.loads((ROOT / "update.json").read_text(encoding="utf-8"))
        android = feed["channels"]["stable"]
        assets = {"Android": (android["version"], android["android"]["assets"][0]["download_url"]),
                  "Windows": (feed["windows"]["version"], feed["windows"]["download_url"])}
        for lang in ("", "en", "ja"):
            html = (DOCS / lang / "index.html").read_text(encoding="utf-8")
            data = json.loads(re.search(r'<script type="application/ld\+json">(.*?)</script>', html)[1])
            published = {app["operatingSystem"]: (app["softwareVersion"], app["downloadUrl"])
                         for app in data["@graph"] if app.get("@type") == "SoftwareApplication"}
            self.assertEqual(published, assets)
            self.assertIn('href="#pc-player"', html)
            self.assertEqual(html.count('id="pc-player"'), 1)
            drawer = html.split('id="pc-player"', 1)[1].split("</section>", 1)[0]
            for attr in ("data-fold", "data-theme", "data-screenshot", 'aria-expanded="true"'):
                self.assertIn(attr, drawer)
            prefix = ("../" if lang else "") + "assets/"
            for name in ("pc-player-day.png", "pc-player-night.png", "folded-day.png", "folded-night.png"):
                self.assertIn(prefix + name, drawer)
                self.assertIn(name, images.FILES)
                self.assertEqual((DOCS / "assets" / name).read_bytes(), (ROOT / images.FILES[name]).read_bytes())

    def test_reconnect_guide_and_android_controls(self):
        for lang in ("", "en", "ja"):
            html = (DOCS / lang / "index.html").read_text(encoding="utf8")
            self.assertIn('href="#reconnect"', html)
            self.assertEqual(html.count('id="reconnect"'), 1)
            guide = html.split('id="reconnect"', 1)[1].split("</section>", 1)[0]
            for name in ("speaker-retry.png", "device-menu.png"):
                self.assertIn(name, images.FILES)
                path = ("../" if lang else "") + "assets/" + name
                for attr in ("href", "src"):
                    self.assertIn(f'{attr}="{path}"', guide)
        zh = (DOCS / "index.html").read_text(encoding="utf8")
        self.assertIn("连续三次回连超时", zh)
        self.assertIn("手机出声时压低电脑声音", zh)

    def test_adaptive_wifi_presets(self):
        for lang in ("", "en", "ja"):
            html = (DOCS / lang / "index.html").read_text(encoding="utf8")
            self.assertIn('href="#adaptive-buffer"', html)
            self.assertEqual(html.count('id="adaptive-buffer"'), 1)
            panel = html.split('id="adaptive-buffer"', 1)[1].split("</section>", 1)[0]
            self.assertIn('aria-live="polite"', panel)
            self.assertEqual(panel.count("data-buffer="), 4)
            self.assertEqual(panel.count('aria-pressed="true"'), 1)
            for ms, first, last in ((150, 43, 85), (250, 64, 128),
                                    (400, 149, 299), (800, 171, 341)):
                row = panel.split(f'data-buffer="{ms}"', 1)[1].split("</button>", 1)[0]
                self.assertIn(f"{first}–{last} ms", row)
                self.assertIn('aria-pressed="' + str(ms == 400).lower() + '"', row)
                self.assertIn('data-hint="', row)

    def test_per_device_routing_and_startup(self):
        for prefix in ("", "en", "ja"):
            page = (DOCS / prefix / "index.html").read_text(encoding="utf8")
            for anchor in ("assignment", "startup"):
                self.assertEqual(page.count(f'id="{anchor}"'), 1)
                self.assertIn(f'href="#{anchor}"', page)
            demo = page.split('id="assignment"', 1)[1].split("</section>", 1)[0]
            self.assertIn("Wi-Fi", demo)
            self.assertIn("蓝牙" if not prefix else "Bluetooth", demo)
            self.assertEqual(len(re.search(r'data-results="([^"]+)"', demo)[1].split("|")), 4)
            self.assertEqual(re.findall(r'aria-pressed="(true|false)"', demo),
                             ["true", "true", "true", "false"])
            self.assertEqual(demo.count('aria-live="polite"'), 2)
            startup = page.split('id="startup"', 1)[1].split("</section>", 1)[0]
            for item in ("Windows", "Android", "assets/startup.png"):
                self.assertIn(item, startup)
            self.assertIn("site.js?", page)
        self.assertIn("startup.png", images.FILES)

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

    def test_demo_and_global_preview(self):
        source = (DOCS / "index.html").read_text(encoding="utf8")
        art = re.search(r'<svg class="soundscape".*?</svg>', source, re.S).group()
        scene = ElementTree.fromstring(art)
        self.assertEqual(len(scene.findall('.//*[@href="#speaker-on"]')), 2)
        for device in ("phone", "pc"):
            body = scene.find(f'.//*[@class="device {device}"]')
            self.assertIsNotNone(body.find('.//*[@class="lit"]'))
            self.assertIsNotNone(scene.find(f'.//*[@class="from-{device}"]'))
        self.assertIn("assets/mix-global.png", self.urls)
        preview = next(attrs for tag, attrs in self.page.elements
                       if tag == "img" and attrs["src"] == "assets/mix-global.png")
        self.assertIn("全局媒体", preview["alt"])

    def test_readme_hosts_and_layout(self):
        build_readme.run(check=True)
        for path, host in ((ROOT, images.CNB), (ROOT / ".github", images.PAGES)):
            url = lambda name: host + (images.FILES[name] if path == ROOT else name)
            for name in build_readme.NAMES:
                text = (path / name).read_text(encoding="utf8")
                elements = Markup(text).elements
                html = [a for t, a in elements if t == "img"]
                inline = re.findall(r'!\[([^\]]*)\]\(([^)]+)\)', text)
                for a in html:
                    self.assertTrue(a["alt"].strip() and a["width"])
                self.assertTrue(all(alt.strip() for alt, _ in inline))
                actual = [a["src"] for a in html] + [src for _, src in inline]
                expected = [url(x) for x in images.SCREENS[:3]]
                if name == "README.md":
                    expected = [url(x) for x in (*images.SCREENS, "playback.svg")]
                    if path != ROOT:
                        expected.extend(images.BADGES)
                    self.assertEqual([a for t, a in elements if t == "source"],
                                     [{"media": "(max-width: 660px)", "srcset": url("playback-mobile.svg")}])
                    self.assertIn('<picture>', text)
                    self.assertIn('<img src="' + url("playback.svg") + '" width="100%"', text)
                    self.assertIn('href="https://matrix-matrix.github.io/cozyting-link/#demo"', text)
                lang = {"README.md": "zh", "README_EN.md": "en", "README_JA.md": "ja"}[name]
                expected.extend(url(n) for n in images.control_images(lang))
                self.assertCountEqual(actual, expected)
                for _, target in build_readme.LINKS.findall(text):
                    value = urlsplit(target)
                    if value.path.endswith((".png", ".svg")) and target not in images.BADGES:
                        self.assertEqual(target, url(Path(value.path).name))
                    if value.path and not value.netloc:
                        dest = (path / unquote(value.path)).resolve()
                        self.assertTrue(dest.is_relative_to(ROOT) and dest.exists(), target)
                self.assertNotIn("raw.githubusercontent.com", text)

    def test_guide_images(self):
        used = set()
        for filename in ("android.md", "pairing.md"):
            text = (DOCS / "link" / filename).read_text(encoding="utf8")
            for _, target in build_readme.LINKS.findall(text):
                if urlsplit(target).path.endswith(".png"):
                    name = Path(target).name
                    self.assertEqual(target, images.CNB + images.FILES[name])
                    used.add(name)
        self.assertTrue(set(images.GUIDES).issubset(used))

    def test_speaker_control_guide(self):
        for prefix in ("", "en", "ja"):
            text = (DOCS / prefix / "index.html").read_text(encoding="utf8")
            self.assertEqual(text.count('id="controls"'), 1)
            self.assertIn('href="#controls"', text)
            guide = text.split('id="controls"', 1)[1].split("</section>", 1)[0]
            self.assertIn('id="controls-title"', guide)
            for name in images.control_images(prefix or "zh"):
                self.assertIn(name, images.FILES)
                self.assertIn("assets/" + name, guide)
                shot = (ROOT / images.FILES[name]).read_bytes()
                width = int.from_bytes(shot[16:20], "big")
                height = int.from_bytes(shot[20:24], "big")
                self.assertIn(f'width="{width}" height="{height}"', guide)

    def test_bluetooth_guide(self):
        for prefix in ("", "en", "ja"):
            text = (DOCS / prefix / "index.html").read_text(encoding="utf8")
            self.assertEqual(text.count('id="bluetooth"'), 1)
            guide = text.split('id="bluetooth"', 1)[1].split("</section>", 1)[0]
            for name in ("bluetooth-pair.png", "bluetooth-phone.png", "bluetooth-windows.png"):
                self.assertIn("assets/" + name, guide)
                self.assertIn(name, images.FILES)
            for term in ("Bluetooth" if prefix else "蓝牙", "Spotify", "Wi-Fi"):
                self.assertIn(term, guide)
            self.assertIn("Bluetooth" if prefix else "蓝牙", (DOCS / prefix / "privacy.html").read_text(encoding="utf8"))
        guide = (ROOT / "README.md").read_text(encoding="utf8")
        self.assertIn("电脑播放器", guide)
        self.assertIn("自动切换", guide)
        self.assertIn("单 App 隔离", guide)

    def test_image_publication(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            images.stage(folder)
            self.assertEqual({p.name for p in folder.iterdir()}, set(images.FILES))
            png = (folder / "home-day.png").read_bytes()
            for broken in (png[:-12], b"503 Backend unavailable", png[:18] + b"x" + png[19:]):
                with self.assertRaises(ValueError):
                    images.validate_png(broken)
            svg = (folder / "playback.svg").read_bytes().replace(b"@keyframes step1", b"unused")
            with self.assertRaises(ValueError):
                images.validate("playback.svg", svg)
        manifest = (ROOT / ".github/workflows/portal.yml").read_text(encoding="utf8")
        for command in ("--stage _site/assets", "--online"):
            self.assertIn("python3 scripts/readme_images.py " + command, manifest)

    def test_readme_preview(self):
        # SVG image documents cannot rely on JavaScript or external artwork.
        subprocess.run(["node", "scripts/build-demo.cjs", "--check"], cwd=ROOT, check=True)
        readme = (ROOT / "README.md").read_text(encoding="utf8")
        for filename in ("playback.svg", "playback-mobile.svg"):
            self.assertIn(images.CNB + images.FILES[filename], readme)
            svg = (DOCS / "assets" / filename).read_text(encoding="utf8")
            root = ElementTree.fromstring(svg)
            ids = [el.get("id") for el in root.iter() if el.get("id")]
            self.assertEqual(len(ids), len(set(ids)))
            for el in root.iter():
                self.assertNotIn(el.tag.rsplit("}", 1)[-1], {"script", "image", "foreignObject"})
                if "href" in el.attrib:
                    self.assertTrue(el.get("href").startswith("#"))
                    self.assertIn(el.get("href")[1:], ids)
            self.assertIn("prefers-reduced-motion", svg)
            for step in range(4):
                self.assertIn(f'@keyframes step{step}', svg)
        self.assertIn("demo", self.ids)
        routes = {a["data-route"] for _, a in self.page.elements if "data-route" in a}
        self.assertEqual(set(re.findall(r'\?mode=(\w+)#demo', readme)), routes)

    def test_model_lists(self):
        # Keep the upstream device codes in sync between the public site and guide.
        html = (DOCS / "index.html").read_text(encoding="utf8")
        guide = (ROOT / "COMPATIBILITY.md").read_text(encoding="utf8")
        models = html.split('<section id="devices"', 1)[1].split("</section>", 1)[0]
        listed, excluded = models.split('<div class="more-models unsupported">', 1)
        supported = {"X10A", "L17A", "LX06", "L15A", "L16A", "M03A", "16B", "L06A",
                     "OH2", "OH2P", "X08C", "X08E", "X08A", "X6A", "X8F"}
        unsupported = {"S12", "S12A", "L05B", "L05C", "LX05", "L07A", "L7A", "LX01", "LX04", "L04M"}

        def codes(block):
            return {item for row in re.findall(r"<code>(.*?)</code>", block)
                    for item in row.split(" / ")}
        self.assertTrue(supported <= codes(listed))
        self.assertTrue(unsupported <= codes(excluded))
        self.assertFalse(codes(listed) & codes(excluded))
        for item in supported | unsupported:
            self.assertIn(f"`{item}`", guide)
        for source in ("COMPATIBILITY.md", "MIPLAY_SPEAKERS.md"):
            self.assertIn(f"https://github.com/JasirVoriya/cozyting/blob/main/docs/{source}", self.urls)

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

    def test_cnb_downloads(self):
        mirror = "https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases"
        github = {a["data-os"]: a["href"] for _, a in self.page.elements if "data-os" in a}
        cn = {a["data-cn-os"]: a["href"] for _, a in self.page.elements if "data-cn-os" in a}
        self.assertEqual(set(cn), {"windows", "android"})
        readme = (ROOT / "README.md").read_text(encoding="utf8")
        for platform, url in cn.items():
            self.assertEqual(url, github[platform].replace(CODE + "/releases", mirror))
            self.assertIn(url, readme)
            release = mirror + "/tag/" + url.split("/")[-2]
            self.assertIn(release, self.urls)
            for name in ("README.md", "README_EN.md", "README_JA.md", "INSTALL.md"):
                self.assertIn(release, (ROOT / name).read_text(encoding="utf8"))

    def test_public_privacy_and_download_pages(self):
        base = "https://matrix-matrix.github.io/cozyting-link/"
        sitemap = {n.text for n in ElementTree.parse(DOCS / "sitemap.xml").findall(".//{*}loc")}
        for lang, prefix, name in (("zh-CN", "", "README"), ("en", "en/", "README_EN"), ("ja", "ja/", "README_JA")):
            url = base + prefix + "privacy.html"
            self.assertIn(url, (ROOT / (name + ".md")).read_text(encoding="utf8"))
            for file in ("index.html", "privacy.html", "signing.html"):
                canonical = base + prefix + (file if file != "index.html" else "")
                self.assertIn(canonical, sitemap)
                path = DOCS / prefix / file
                raw = path.read_text(encoding="utf8")
                page = Markup(raw)
                self.assertIn(("html", {"lang": lang}), page.elements)
                self.assertTrue(any(a.get("rel") == "canonical" and a.get("href") == canonical for _, a in page.elements))
                if file == "signing.html":
                    self.assertIn(canonical, (ROOT / (name + ".md")).read_text(encoding="utf8"))
                    self.assertIn(canonical, (ROOT / "INSTALL.md").read_text(encoding="utf8"))
                    self.assertIn(canonical, (DOCS / "llms.txt").read_text(encoding="utf8"))
                    alternates = {a["hreflang"] for t, a in page.elements if a.get("rel") == "alternate"}
                    self.assertEqual(alternates, {"en", "ja", "zh-CN", "x-default"})
                    data = json.loads(re.search(r'<script type="application/ld\+json">(.*?)</script>', raw)[1])
                    self.assertEqual((data["url"], data["inLanguage"]), (canonical, lang))
                    for term in ("Authenticode", "SHA-256", "SignPath Foundation", "CozyTing.exe", "CozyTing.dll",
                                 "cozyting_core.dll", "Setup.exe", "AGPL-3.0-only", "VB-CABLE",
                                 "windows/COMPONENTS.md", "actions/workflows/windows-installer.yml",
                                 "github.com/matrix-matrix", "privacy.html#verify",
                                 "JasirVoriya/cozyting/discussions/120", "JasirVoriya/cozyting/pull/121"):
                        self.assertIn(term, raw)
                else:
                    self.assertIn('href="signing.html"', raw)
                if file == "privacy.html":
                    for ref in (CODE + "/security/advisories/new", CODE + "/issues/new/choose",
                                "https://github.com/matrix-matrix", "https://github.com/JasirVoriya/cozyting",
                                "WRITE_SECURE_SETTINGS", "SHA-256", "AGPL-3.0-only"):
                        self.assertIn(ref, raw)
                else:
                    self.assertIn("privacy.html", raw)
                for _, attrs in page.elements:
                    for key in ("href", "src"):
                        u = urlsplit(attrs.get(key, ""))
                        if u.netloc or not (u.path or u.fragment):
                            continue
                        dest = (path.parent / unquote(u.path)).resolve() if u.path else path.resolve()
                        if dest.is_dir():
                            dest /= "index.html"
                        self.assertTrue(dest.is_relative_to(DOCS) and dest.is_file(), (path, u))
                        if u.fragment:
                            self.assertIn('id="' + u.fragment + '"', dest.read_text(encoding="utf8"), (path, u))

    def test_policy_published_with_installer_evidence(self):
        self.assertTrue((ROOT / "windows/COMPONENTS.md").is_file())
        self.assertTrue((ROOT / ".github/workflows/windows-installer.yml").is_file())
        manifest = (ROOT / ".github/workflows/portal.yml").read_text(encoding="utf8")
        for prefix in ("", "en/", "ja/"):
            self.assertRegex(manifest, "cp docs/" + prefix + r"\{[^}]*signing\.html")
        for path in (ROOT / "windows/App/CozyTing.csproj", ROOT / "windows/Setup.iss"):
            self.assertIn("CozyTing Link", path.read_text(encoding="utf8"))

    def test_markdown_links(self):
        for file in (ROOT / name for name in ("README.md", "INSTALL.md", "COMPATIBILITY.md", "CONTRIBUTING.md", "SECURITY.md", "README_EN.md", "README_JA.md")):
            for href in re.findall(r'(?:\]\(|src=")([^)" ]+)', file.read_text(encoding="utf8")):
                url = urlsplit(href)
                if not url.netloc and url.path:
                    self.assertTrue((ROOT / unquote(url.path)).exists(), href)
                self.assertNotIn("JasirVoriya/cozyting/issues", href)


if __name__ == "__main__":
    unittest.main(verbosity=2)
