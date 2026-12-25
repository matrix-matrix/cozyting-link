"""Verify the Windows dependency table after the locked NuGet restore and Cargo build."""
import argparse
import json
import os
import re
import subprocess
import tarfile
import tomllib
from hashlib import sha256
from pathlib import Path
from xml.etree import ElementTree

WIN = Path(__file__).resolve().parents[1]
ROOT = WIN.parent
TARGET = "x86_64-pc-windows-msvc"
TABLE = WIN / "COMPONENTS.md"
MARK = "<!-- locked-dependencies -->"


def nuget():
    folder = Path(os.environ.get("NUGET_PACKAGES", Path.home() / ".nuget" / "packages"))
    locked = json.loads((WIN / "App/packages.lock.json").read_text(encoding="utf8"))
    seen = {}
    for group in locked["dependencies"].values():
        for name, record in group.items():
            key = name, record["resolved"]
            if key in seen and seen[key]["contentHash"] != record["contentHash"]:
                raise ValueError(f"Conflicting lock entries for {key}")
            seen.setdefault(key, record)
    for (name, version), record in sorted(seen.items()):
        location = folder / name.lower() / version
        meta = ElementTree.parse(location / f"{name.lower()}.nuspec")
        license_id = meta.find(".//{*}license")
        if license_id is None or license_id.get("type") != "expression":
            raise ValueError(f"Check license manually for {name}")
        files = sorted(p for p in location.glob("*") if p.name.upper() in {"LICENSE.TXT", "THIRD-PARTY-NOTICES.TXT"})
        if name.startswith("NAudio."):
            files = [WIN / "NAudio-LICENSE.txt"]
        if not files:
            raise ValueError(f"No redistribution notice for {name}")
        notices = [(p.name, p.read_text(encoding="utf-8-sig")) for p in files]
        yield name, version, license_id.text, record["type"], f"https://www.nuget.org/packages/{name}/{version}", notices


def rust():
    # Use the Windows target only. Exclude the Android JNI stack, CLI and dev dependencies.
    tree = subprocess.check_output(
        ["cargo", "tree", "--locked", "--offline", "-p", "cozyting-core", "--target", TARGET,
         "--edges", "normal,build", "--prefix", "none", "--format", "{p}|{l}"],
        cwd=ROOT, encoding="utf8")
    locked = tomllib.loads((ROOT / "Cargo.lock").read_text(encoding="utf8"))
    hashes = {(p["name"], p["version"]): p["checksum"] for p in locked["package"] if "checksum" in p}
    cache = Path(os.environ.get("CARGO_HOME", Path.home() / ".cargo")) / "registry" / "cache"
    rows = set()
    for line in tree.splitlines():
        if line.startswith("cozyting-core "):
            continue
        package, license_id = line.removesuffix(" (*)").split("|", 1)
        name, version, *_ = package.split()
        rows.add((name, version.removeprefix("v"), license_id.replace("MIT/Apache-2.0", "MIT OR Apache-2.0")))
    for name, version, license_id in sorted(rows):
        path = next((p for p in cache.glob(f"*/{name}-{version}.crate")
                     if sha256(p.read_bytes()).hexdigest() == hashes[name, version]), None)
        if not path or not license_id:
            raise ValueError(f"Verify locked crate {name} {version} and its license")
        notices = []
        with tarfile.open(path, "r:gz") as archive:
            for member in sorted(archive, key=lambda item: item.name):
                if member.isfile() and re.fullmatch(r"[^/]+/(?:LICENSE[^/]*|COPYRIGHT|NOTICE[^/]*)", member.name):
                    notices.append((Path(member.name).name, archive.extractfile(member).read().decode("utf-8-sig")))
        if not notices:
            raise ValueError(f"No license file in {name} {version}")
        yield name, version, license_id, "Core", f"https://crates.io/crates/{name}/{version}", notices


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--refresh", action="store_true", help="Refresh the tracked table for review")
    parser.add_argument("--notices", type=Path, help="Generate third-party license texts for the installer")
    args = parser.parse_args()
    source = TABLE.read_text(encoding="utf8")
    header, marker, _ = source.partition(MARK)
    if not marker:
        raise ValueError("Missing table marker")
    table = [header + marker, "", "| Package / 包 / パッケージ | Version / 版本 / 版 | License / 许可证 / ライセンス | Scope / 范围 / 区分 |",
             "| --- | --- | --- | --- |"]
    notes = ["CozyTing Link for Windows · Third-party notices", ""]
    packages, crates = list(nuget()), list(rust())
    if not packages or not crates:
        raise ValueError("Missing dependency graph")
    for name, version, license_id, kind, url, notices in packages + crates:
        table.append(f"| [{name}]({url}) | {version} | {license_id} | {kind} |")
        notes.extend([f"=== {name} {version} ===", url, license_id, ""])
        for filename, content in notices:
            notes.extend([filename, content.strip().replace("\r\n", "\n"), ""])
    result = "\n".join(table) + "\n"
    if args.refresh:
        TABLE.write_text(result, encoding="utf8", newline="\n")
    elif result != source:
        raise SystemExit("Dependency change detected. Review licenses and run components.py --refresh.")
    if args.notices:
        args.notices.write_text("\n".join(notes), encoding="utf8", newline="\n")
    print(f"Verified {len(packages)} NuGet packages and {len(crates)} Windows Rust dependencies.")


if __name__ == "__main__":
    main()
