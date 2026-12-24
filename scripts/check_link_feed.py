"""Offline release metadata validation. Does not sign, publish or download anything."""
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
REPO = "matrix-matrix/cozyting-link"
RELEASES = f"https://github.com/{REPO}/releases"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def version(value):
    require(re.fullmatch(r"\d+\.\d+\.\d+", value), f"Invalid version {value!r}")
    return tuple(map(int, value.split(".")))


def check_asset(asset, tag, name, folder):
    require(asset["name"] == name, f"Expected {name}")
    require(asset["download_url"] == f"{RELEASES}/download/{tag}/{name}", f"Bad URL for {name}")
    require(asset["size_bytes"] > 0, f"Empty {name}")
    require(re.fullmatch("[0-9a-f]{64}", asset["sha256"]), f"Invalid hash for {name}")
    if folder:
        data = (folder / name).read_bytes()
        require(len(data) == asset["size_bytes"], f"Size mismatch for {name}")
        require(hashlib.sha256(data).hexdigest() == asset["sha256"], f"Digest mismatch for {name}")


def verify(feed, folder=None):
    require(feed["repo"] == REPO and feed["schema_version"] == 1, "Wrong feed")
    phone = feed["channels"]["stable"]
    pc = feed["windows"]
    # The two platforms can have different release tags.
    for entry in (phone, pc):
        version(entry["version"])
        require(entry["tag"] == "v" + entry["version"], "Tag does not match platform version")
    require(not phone["prerelease"] and phone["release_url"] == f"{RELEASES}/tag/{phone['tag']}", "Wrong Android release")
    require(pc["arch"] == "x64" and pc["signature"], "Missing Windows metadata")
    check_asset(pc, pc["tag"], f"CozyTing-Windows-{pc['version']}-x64-Setup.exe", folder)
    assets = phone["android"]["assets"]
    require(any(a["abi"] == "arm64-v8a" for a in assets), "ARM64 APK missing")
    for a in assets:
        require(a["signed"] is True and re.fullmatch("[a-z0-9_-]+", a["abi"]), "Invalid Android build")
        if a["abi"] == "arm64-v8a" and version(phone["version"]) >= (1, 0, 8):
            require(re.fullmatch("[A-Za-z0-9+/]{86}==", a.get("link_signature", "")), "Missing signed Android link")
        check_asset(a, phone["tag"], f"CozyTing-Link-Android-{phone['version']}-{a['abi']}.apk", folder)
    android = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
    app = re.search(r'(?m)^\s*versionName\s*=\s*"([^"]+)"', android).group(1)
    desktop = ElementTree.parse(ROOT / "windows/App/CozyTing.csproj").findtext(".//Version")
    installer = (ROOT / "windows/Setup.iss").read_text(encoding="utf-8-sig")
    require(f'#define MyVersion "{desktop}"' in installer, "Installer and project versions differ")
    require(version(desktop) >= version(pc["version"]), "Windows source predates feed")
    require(version(app) >= version(phone["version"]), "Android source predates feed")
    print("OK: Android", phone["tag"], "Windows", pc["tag"])


if __name__ == "__main__":
    verify(json.loads((ROOT / "update.json").read_text(encoding="utf-8")),
           Path(sys.argv[1]) if len(sys.argv) > 1 else None)
    if len(sys.argv) == 1:
        subprocess.run([sys.executable, str(ROOT / "tests/check_mirror.py")], check=True)
