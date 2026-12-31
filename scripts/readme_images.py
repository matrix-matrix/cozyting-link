"""Stage the public README images and verify anonymous downloads on both hosts."""
import argparse
import hashlib
import time
from http.client import HTTPException
import zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.request import Request, urlopen
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
PAGES = "https://matrix-matrix.github.io/cozyting-link/assets/"
CNB = "https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/"
ACTIONS = "https://github.com/matrix-matrix/cozyting-link/actions/workflows/"
BADGES = (ACTIONS + "portal.yml/badge.svg", ACTIONS + "link-ci.yml/badge.svg?branch=main")
ANIMATIONS = ("playback.svg", "playback-mobile.svg")
SCREENS = ("home-day.png", "home-night.png", "windows-rooms.png", "windows-audio.png",
           "windows-advanced.png", "windows-source.png", "notification-dark.png", "notification-local.png",
           "bluetooth-pair.png", "bluetooth-phone.png", "bluetooth-windows.png",
           "speaker-retry.png", "device-menu.png", "pc-player-day.png", "notice-volume-dark.png")
GUIDES = ("notice-volume-light.png", "notification-phone.png", "offline-day.png", "offline-night.png", "pairing-guide.png", "link-icons.png", "startup.png",
          "pc-player-night.png", "folded-day.png", "folded-night.png")
def control_images(lang):
    # Windows ships an English interface outside Simplified Chinese.
    desktop = "zh" if lang == "zh" else "en"
    return (f"tracks-{lang}.png", f"tracks-win-{desktop}.png")


CONTROLS = tuple(dict.fromkeys(item for lang in ("zh", "en", "ja") for item in control_images(lang)))
FILES = {name: "docs/assets/" + name for name in ANIMATIONS}
FILES.update({name: "docs/link/" + name for name in SCREENS + GUIDES + CONTROLS})
LIMIT = 4 * 1024 * 1024


def validate_png(data):
    if not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("invalid PNG signature")
    pos = 8
    tags = []
    while pos + 12 <= len(data):
        size = int.from_bytes(data[pos:pos+4], "big")
        block = data[pos+4:pos+8+size]
        crc = data[pos+8+size:pos+12+size]
        if len(crc) != 4 or zlib.crc32(block) != int.from_bytes(crc, "big"):
            raise ValueError("incomplete or corrupt PNG chunk")
        tags.append(block[:4])
        pos += size + 12
    if pos != len(data) or tags[:1] != [b"IHDR"] or b"IDAT" not in tags or tags[-1:] != [b"IEND"]:
        raise ValueError("missing PNG chunks or trailing data")


def validate(name, data):
    if not 0 < len(data) <= LIMIT:
        raise ValueError("empty or oversized image")
    if name.endswith(".png"):
        validate_png(data)
        return data
    root = ElementTree.fromstring(data)
    if root.tag != "{http://www.w3.org/2000/svg}svg":
        raise ValueError("not an SVG")
    if name in ANIMATIONS:
        css = "".join(root.itertext())
        if not all(f"@keyframes step{i}" in css for i in range(4)) or "prefers-reduced-motion" not in css:
            raise ValueError("incomplete four-mode animation")
    return data.replace(b"\r\n", b"\n")


def stage(directory):
    # Copy only the public allowlist. Never publish docs/link or docs/assets wholesale.
    directory.mkdir(parents=True, exist_ok=True)
    for name, path in FILES.items():
        data = validate(name, (ROOT / path).read_bytes())
        duplicate = ROOT / "docs/assets" / name
        if name.endswith(".png") and duplicate.is_file() and duplicate.read_bytes() != data:
            raise ValueError(f"site and README disagree on {name}")
        (directory / name).write_bytes(data)
    print(f"Staged {len(FILES)} verified images")


def download(url, name, expected):
    mime = "image/png" if name.endswith(".png") else "image/svg+xml"
    req = Request(url, headers={"User-Agent": "CozyTing-Link-README-check/1.0"})
    with urlopen(req, timeout=12) as resp:
        if resp.status != 200 or resp.headers.get_content_type() != mime:
            raise ValueError(f"HTTP {resp.status}, expected {mime}, got {resp.headers.get_content_type()}")
        data = validate(name, resp.read(LIMIT + 1))
    if expected is not None and hashlib.sha256(data).digest() != hashlib.sha256(expected).digest():
        raise ValueError("unexpected file contents")


def probe(item):
    url, name, expected = item
    for delay in (0, 3, 12, 30):
        if delay:
            time.sleep(delay)
        try:
            download(url, name, expected)
            print("OK", url, flush=True)
            return True
        except (HTTPException, OSError, ValueError, ElementTree.ParseError) as exc:
            print(f"{url} - {exc}", flush=True)
    return False


def online():
    checks = []
    for name, path in FILES.items():
        data = validate(name, (ROOT / path).read_bytes())
        checks.append((PAGES + name, name, data))
        # The mirror follows releases, so its main branch may carry an earlier screenshot.
        checks.append((CNB + path, name, None))
    checks.extend((url, "badge.svg", None) for url in BADGES)
    with ThreadPoolExecutor(max_workers=4) as pool:
        failed = [row[0] for row, ok in zip(checks, pool.map(probe, checks)) if not ok]
    if failed:
        raise SystemExit("Failed anonymous image checks:\n" + "\n".join(failed))
    print(f"Verified {len(checks)} public image URLs")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--stage", type=Path, metavar="ASSET_DIR")
    mode.add_argument("--online", action="store_true")
    args = parser.parse_args()
    if args.stage:
        stage(args.stage)
    else:
        online()
