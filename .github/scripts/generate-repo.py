#!/usr/bin/env python3
"""Validate a release APK and build the Mihon repository metadata."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
from pathlib import Path

CONTENT_WARNINGS = {
    0: "CONTENT_WARNING_UNSPECIFIED",
    1: "CONTENT_WARNING_SAFE",
    2: "CONTENT_WARNING_MIXED",
    3: "CONTENT_WARNING_NSFW",
}
CONTENT_WARNING_SAFE = 1
PACKAGE_PREFIX = "eu.kanade.tachiyomi.extension."


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source-info", type=Path, required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--aapt", type=Path, required=True, help="Android SDK aapt executable used to inspect the APK manifest")
    parser.add_argument("--tag", required=True)
    parser.add_argument("--repository", required=True)
    parser.add_argument("--signing-key", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--legacy-index", type=Path, help="also write a Keiyoushi-style index.min.json")
    return parser.parse_args()


def validate_release(source_info: dict, apk: Path, aapt: Path, tag: str) -> None:
    """Fail before producing metadata unless tag, filename and APK manifest agree."""
    if not re.fullmatch(r"v\d+\.\d+\.\d+", tag):
        raise SystemExit(f"invalid release tag: {tag!r}")
    if not apk.is_file() or apk.suffix != ".apk":
        raise SystemExit(f"--apk must point to an existing APK: {apk}")
    package_name = source_info.get("packageName", "")
    if not package_name.startswith(PACKAGE_PREFIX):
        raise SystemExit(f"unexpected packageName in source info: {package_name!r}")
    version_name = source_info.get("versionName", "")
    version_code = source_info.get("versionCode")
    if version_name != tag.removeprefix("v"):
        raise SystemExit(f"release tag {tag} does not match source-info versionName {version_name!r}")
    expected_apk_name = f"tachiyomi-{package_name.removeprefix(PACKAGE_PREFIX)}-v{version_name}.apk"
    if apk.name != expected_apk_name:
        raise SystemExit(f"APK filename {apk.name!r} does not match expected {expected_apk_name!r}")

    try:
        result = subprocess.run(
            [str(aapt), "dump", "badging", str(apk)],
            check=True,
            capture_output=True,
            text=True,
        )
    except (OSError, subprocess.CalledProcessError) as error:
        raise SystemExit(f"unable to inspect APK manifest with aapt: {error}") from error
    match = re.search(
        r"^package: name='([^']+)' versionCode='([^']+)' versionName='([^']*)'",
        result.stdout,
        re.MULTILINE,
    )
    if match is None:
        raise SystemExit("aapt output did not contain APK package/version metadata")
    apk_package, apk_version_code, apk_version_name = match.groups()
    expected = (package_name, str(version_code), version_name)
    actual = (apk_package, apk_version_code, apk_version_name)
    if actual != expected:
        raise SystemExit(f"APK manifest {actual!r} does not match source info {expected!r}")


def build_legacy_index(source_info: dict, apk_name: str) -> list[dict]:
    """Keiyoushi-style index.min.json entries, read by Mihon's legacy store URL check."""
    return [
        {
            "name": source_info["name"],
            "pkg": source_info["packageName"],
            "apk": apk_name,
            "lang": source_info["sources"][0]["lang"],
            "code": source_info["versionCode"],
            "version": source_info["versionName"],
            "nsfw": 0 if source_info["contentWarning"] == CONTENT_WARNING_SAFE else 1,
            "sources": [
                {
                    "id": source["id"],
                    "lang": source["lang"],
                    "name": source["name"],
                    "baseUrl": source["baseUrl"],
                }
                for source in source_info["sources"]
            ],
        }
    ]


def build_repository(source_info: dict, apk: Path, tag: str, repository_name: str, signing_key: str) -> dict:
    release_base = f"https://github.com/{repository_name}/releases/download/{tag}"
    icon_url = (
        f"https://raw.githubusercontent.com/{repository_name}/{tag}/"
        "src/zh/mangayun/res/mipmap-xxxhdpi/ic_launcher.png"
    )
    extension = {
        "name": source_info["name"],
        "packageName": source_info["packageName"],
        "resources": {"apkUrl": f"{release_base}/{apk.name}", "iconUrl": icon_url},
        "extensionLib": source_info["extensionLib"],
        "versionCode": source_info["versionCode"],
        "versionName": source_info["versionName"],
        "contentWarning": CONTENT_WARNINGS[source_info["contentWarning"]],
        "sources": [
            {
                "id": source["id"],
                "name": source["name"],
                "language": source["lang"],
                "homeUrl": source["baseUrl"],
                "mirrorUrls": source.get("mirrorUrls", []),
            }
            for source in source_info["sources"]
        ],
    }
    return {
        "name": "MangaYun",
        "badgeLabel": "MANGA",
        "signingKey": signing_key.lower(),
        "contact": {"website": f"https://github.com/{repository_name}", "discord": None},
        "extensionList": {"extensions": [extension]},
        "extensionListUrl": None,
    }


def run_generator(args: argparse.Namespace, source_info: dict) -> tuple[dict, list[dict] | None]:
    if not re.fullmatch(r"[0-9a-fA-F]{64}", args.signing_key):
        raise SystemExit("--signing-key must be a 64-character SHA-256 fingerprint")
    if not source_info.get("sources"):
        raise SystemExit("source info must contain at least one source")
    if source_info.get("contentWarning") not in CONTENT_WARNINGS:
        raise SystemExit("unsupported contentWarning in source info")

    validate_release(source_info, args.apk, args.aapt, args.tag)
    repository = build_repository(source_info, args.apk, args.tag, args.repository, args.signing_key)
    legacy_index = build_legacy_index(source_info, args.apk.name) if args.legacy_index is not None else None
    return repository, legacy_index


def main() -> None:
    args = parse_args()
    try:
        source_info = json.loads(args.source_info.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        raise SystemExit(f"unable to read source info: {error}") from error
    try:
        repository, legacy_index = run_generator(args, source_info)
    except (KeyError, TypeError) as error:
        raise SystemExit(f"incomplete source info: {error}") from error

    args.output.write_text(json.dumps(repository, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.legacy_index is not None and legacy_index is not None:
        args.legacy_index.write_text(json.dumps(legacy_index, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
