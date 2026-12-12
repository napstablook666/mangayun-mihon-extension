#!/usr/bin/env python3
"""Verify that the live Mihon repository and every published download are usable."""

from __future__ import annotations

import argparse
import json
import re
import struct
import subprocess
import tempfile
import urllib.error
import urllib.request
import zlib
from collections.abc import Callable
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlparse

EXPECTED_PACKAGES = {
    "eu.kanade.tachiyomi.extension.zh.mangayun",
    "eu.kanade.tachiyomi.extension.zh.noymanga",
}
# SHA-256 fingerprint of the official v1.6.17 APK certificate, verified with apksigner.
EXPECTED_SIGNING_KEY = "".join((
    "87be6613", "fa041670", "cbe89167", "2f561a0f",
    "03c780e2", "38b1919d", "50dc663e", "3a55e3e1",
))
MODULE_ICON_PATHS = {
    "eu.kanade.tachiyomi.extension.zh.mangayun": "src/zh/mangayun/res/mipmap-xxxhdpi/ic_launcher.png",
    "eu.kanade.tachiyomi.extension.zh.noymanga": "src/zh/noymanga/res/mipmap-xxxhdpi/ic_launcher.png",
}
PACKAGE_PATTERN = re.compile(r"^package: name='([^']+)' versionCode='([^']+)' versionName='([^']*)'", re.MULTILINE)
SIGNER_PATTERN = re.compile(r"certificate SHA-256 digest:\s*([0-9a-fA-F]{64})")
AssetLoader = Callable[[str, str, str], bytes]

def is_secure_url(url: str) -> bool:
    parsed = urlparse(url)
    loopback = parsed.scheme == "http" and parsed.hostname in {"127.0.0.1", "localhost", "::1"}
    return parsed.scheme == "https" or loopback


def require_secure_url(url: str, purpose: str) -> None:
    if not is_secure_url(url):
        raise ValueError(f"{purpose} URL must use HTTPS: {url}")



def fetch(url: str, timeout: int = 30) -> tuple[bytes, str]:
    require_secure_url(url, "repository asset")
    request = urllib.request.Request(url, headers={"User-Agent": "unified-extension-repo-verifier/1"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        final_url = response.geturl()
        require_secure_url(final_url, "redirected repository asset")
        return response.read(), response.headers.get("Content-Type", "")


def validate_png(data: bytes, url: str) -> tuple[int, int]:
    signature = bytes((137, 80, 78, 71, 13, 10, 26, 10))
    if not data.startswith(signature):
        raise ValueError(f"icon is not a PNG: {url}")
    offset = len(signature)
    compressed = bytearray()
    dimensions: tuple[int, int, int, int, int, int, int] | None = None
    saw_end = False
    while offset + 12 <= len(data):
        length = struct.unpack_from(">I", data, offset)[0]
        end = offset + 12 + length
        if end > len(data):
            raise ValueError(f"truncated PNG chunk: {url}")
        kind = data[offset + 4 : offset + 8]
        chunk = data[offset + 8 : offset + 8 + length]
        crc = struct.unpack_from(">I", data, offset + 8 + length)[0]
        if zlib.crc32(kind + chunk) & 0xFFFFFFFF != crc:
            raise ValueError(f"invalid PNG CRC: {url}")
        if kind == b"IHDR":
            if length != 13:
                raise ValueError(f"invalid PNG IHDR: {url}")
            dimensions = struct.unpack(">IIBBBBB", chunk)
        elif kind == b"IDAT":
            compressed.extend(chunk)
        elif kind == b"IEND":
            saw_end = True
            offset = end
            break
        offset = end
    if not saw_end or dimensions is None:
        raise ValueError(f"incomplete PNG: {url}")
    width, height, depth, color_type, compression, filtering, interlace = dimensions
    png_format = (depth, color_type, compression, filtering, interlace)
    if min(width, height) < 192 or width != height or png_format != (8, 6, 0, 0, 0):
        raise ValueError(f"unsupported or undersized PNG icon: {url}")
    pixels = zlib.decompress(compressed)
    if len(pixels) != height * (width * 4 + 1):
        raise ValueError(f"invalid PNG pixel data: {url}")
    return width, height


def inspect_apk(
    apk: bytes,
    apk_url: str,
    aapt: Path,
    apksigner: Path,
    run: Callable | None = None,
) -> tuple[str, str, int, str]:
    run = run or subprocess.run
    apk_name = Path(urlparse(apk_url).path).name or "download.apk"
    try:
        with tempfile.TemporaryDirectory(prefix="unified-repo-verifier-") as temporary_directory:
            apk_path = Path(temporary_directory) / apk_name
            apk_path.write_bytes(apk)
            badging = run([str(aapt), "dump", "badging", str(apk_path)], check=True, capture_output=True, text=True)
            package = PACKAGE_PATTERN.search(badging.stdout)
            if package is None:
                raise ValueError(f"aapt output has no package metadata: {apk_url}")
            signer = run(
                [str(apksigner), "verify", "--print-certs", str(apk_path)],
                check=True,
                capture_output=True,
                text=True,
            )
            signers = SIGNER_PATTERN.findall(signer.stdout + signer.stderr)
            if len(signers) != 1:
                raise ValueError(f"apksigner must report exactly one SHA-256 signer: {apk_url}")
            package_name, version_code, version_name = package.groups()
            return package_name, version_name, int(version_code), signers[0].lower()
    except (OSError, subprocess.CalledProcessError) as error:
        raise ValueError(f"unable to inspect APK {apk_url}: {error}") from error


def verify_documents(
    repository: dict,
    legacy_index: list[dict],
    asset_loader: AssetLoader,
    aapt: Path,
    apksigner: Path,
    evidence_dir: Path,
    run: Callable | None = None,
) -> dict:
    if repository.get("name") != "MangaYun + NoyACG" or repository.get("badgeLabel") != "MANGA":
        raise ValueError("repository identity differs from the established Mihon repository")
    if repository.get("signingKey", "").lower() != EXPECTED_SIGNING_KEY:
        raise ValueError("repo.json signingKey differs from the established MangaYun certificate")
    extensions = repository.get("extensionList", {}).get("extensions")
    if not isinstance(extensions, list):
        raise ValueError("repo.json extensionList.extensions must be an array")
    packages = [extension.get("packageName") for extension in extensions]
    if len(packages) != len(set(packages)) or set(packages) != EXPECTED_PACKAGES:
        raise ValueError(f"repo.json must contain exactly both supported packages; got {packages!r}")
    legacy_packages = [entry.get("pkg") for entry in legacy_index] if isinstance(legacy_index, list) else []
    if len(legacy_packages) != len(set(legacy_packages)) or set(legacy_packages) != EXPECTED_PACKAGES:
        raise ValueError("index.min.json must contain exactly both supported packages")

    downloads = evidence_dir / "downloads"
    downloads.mkdir(parents=True, exist_ok=True)
    (downloads / "repo.json").write_text(json.dumps(repository, indent=2) + "\n", encoding="utf-8")
    (downloads / "index.min.json").write_text(json.dumps(legacy_index, indent=2) + "\n", encoding="utf-8")
    legacy_by_package = {entry["pkg"]: entry for entry in legacy_index}
    results = []
    for extension in extensions:
        package_name = extension["packageName"]
        resources = extension.get("resources", {})
        apk_url = resources.get("apkUrl", "")
        icon_url = resources.get("iconUrl", "")
        require_secure_url(apk_url, f"APK for {package_name}")
        require_secure_url(icon_url, f"icon for {package_name}")
        apk = asset_loader(apk_url, package_name, "apk")
        icon = asset_loader(icon_url, package_name, "icon")
        apk_name = Path(urlparse(apk_url).path).name
        icon_name = f"{package_name.rsplit('.', 1)[-1]}-icon.png"
        (downloads / apk_name).write_bytes(apk)
        (downloads / icon_name).write_bytes(icon)
        icon_width, icon_height = validate_png(icon, icon_url)
        apk_package, apk_version_name, apk_version_code, signer = inspect_apk(apk, apk_url, aapt, apksigner, run)
        apk_metadata = (apk_package, apk_version_name, apk_version_code)
        repository_metadata = (package_name, extension.get("versionName"), extension.get("versionCode"))
        if apk_metadata != repository_metadata:
            raise ValueError(f"APK metadata disagrees with repo.json for {package_name}")
        if signer != EXPECTED_SIGNING_KEY:
            raise ValueError(f"APK signer differs from the established certificate for {package_name}")
        legacy = legacy_by_package[package_name]
        legacy_metadata = (legacy.get("version"), legacy.get("code"), legacy.get("apk"))
        expected_legacy = (apk_version_name, apk_version_code, apk_name)
        if legacy_metadata != expected_legacy:
            raise ValueError(f"index.min.json metadata disagrees with repo.json for {package_name}")
        results.append(
            {
                "package": package_name,
                "version_name": apk_version_name,
                "version_code": apk_version_code,
                "apk_url": apk_url,
                "apk_bytes": len(apk),
                "icon_url": icon_url,
                "icon_dimensions": [icon_width, icon_height],
                "signing_key": signer,
            }
        )

    evidence = {
        "verified_at": datetime.now(timezone.utc).isoformat(),
        "repository_name": repository.get("name"),
        "packages": results,
        "result": "verified",
    }
    (evidence_dir / "verification.json").write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
    return evidence


def verify(
    repository_url: str,
    legacy_index_url: str,
    aapt: Path,
    apksigner: Path,
    evidence_dir: Path,
    fetcher: Callable = fetch,
    run: Callable | None = None,
) -> dict:
    evidence_dir.mkdir(parents=True, exist_ok=True)
    repository_bytes, _ = fetcher(repository_url)
    legacy_bytes, _ = fetcher(legacy_index_url)
    repository = json.loads(repository_bytes)
    legacy_index = json.loads(legacy_bytes)
    (evidence_dir / "downloads").mkdir(parents=True, exist_ok=True)
    (evidence_dir / "downloads" / "repo.json").write_bytes(repository_bytes)
    (evidence_dir / "downloads" / "index.min.json").write_bytes(legacy_bytes)

    def load_asset(url: str, _package_name: str, _kind: str) -> bytes:
        data, _ = fetcher(url)
        return data

    return verify_documents(repository, legacy_index, load_asset, aapt, apksigner, evidence_dir, run)


def verify_staged(
    staged_dir: Path,
    aapt: Path,
    apksigner: Path,
    evidence_dir: Path,
    run: Callable | None = None,
) -> dict:
    repository = json.loads((staged_dir / "repo.json").read_text(encoding="utf-8"))
    legacy_index = json.loads((staged_dir / "index.min.json").read_text(encoding="utf-8"))

    def load_asset(url: str, package_name: str, kind: str) -> bytes:
        if kind == "apk":
            path = staged_dir / Path(urlparse(url).path).name
        else:
            path = Path(__file__).resolve().parents[2] / MODULE_ICON_PATHS[package_name]
        return path.read_bytes()

    return verify_documents(repository, legacy_index, load_asset, aapt, apksigner, evidence_dir, run)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--repository-url")
    source.add_argument("--staged-dir", type=Path)
    parser.add_argument("--legacy-index-url")
    parser.add_argument("--aapt", type=Path, required=True)
    parser.add_argument("--apksigner", type=Path, required=True)
    parser.add_argument("--evidence-dir", type=Path, required=True)
    args = parser.parse_args()
    try:
        if args.staged_dir is not None:
            result = verify_staged(args.staged_dir, args.aapt, args.apksigner, args.evidence_dir)
        else:
            if not args.legacy_index_url:
                parser.error("--legacy-index-url is required with --repository-url")
            result = verify(args.repository_url, args.legacy_index_url, args.aapt, args.apksigner, args.evidence_dir)
    except (OSError, ValueError, urllib.error.URLError, json.JSONDecodeError) as error:
        raise SystemExit(f"repository verification failed: {error}") from error
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
