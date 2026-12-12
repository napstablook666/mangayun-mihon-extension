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

SCRIPT_ROOT = Path(__file__).resolve().parents[2]
MANGAYUN_PACKAGE = f"{PACKAGE_PREFIX}zh.mangayun"
NOYMANGA_PACKAGE = f"{PACKAGE_PREFIX}zh.noymanga"
MODULES = {
    MANGAYUN_PACKAGE: {
        "icon": "src/zh/mangayun/res/mipmap-xxxhdpi/ic_launcher.png",
        "tag_prefix": "v",
    },
    NOYMANGA_PACKAGE: {
        "icon": "src/zh/noymanga/res/mipmap-xxxhdpi/ic_launcher.png",
        "tag_prefix": "noymanga-v",
    },
}
VERSION_PATTERN = re.compile(r"\d+\.\d+\.\d+")


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source-info", type=Path, action="append", required=True, help="source-info.json; repeat with --apk for a combined release")
    parser.add_argument("--apk", type=Path, action="append", required=True, help="release APK paired by position with --source-info")
    parser.add_argument("--aapt", type=Path, required=True, help="Android SDK aapt executable used to inspect APK manifests")
    parser.add_argument("--tag", required=True, help="primary release tag: vX.Y.Z or noymanga-vX.Y.Z")
    parser.add_argument("--repository", required=True)
    parser.add_argument("--signing-key", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--legacy-index", type=Path, help="also write a Keiyoushi-style index.min.json")
    parser.add_argument("--previous-repository", type=Path, help="current repository JSON used to reject package removal or version downgrades")
    return parser.parse_args()


def primary_tag(tag: str) -> tuple[str, str]:
    for package_name, module in MODULES.items():
        prefix = module["tag_prefix"]
        if tag.startswith(prefix):
            version = tag.removeprefix(prefix)
            if VERSION_PATTERN.fullmatch(version):
                return package_name, version
    raise SystemExit(f"invalid release tag: {tag!r}")


def validate_release(source_info: dict, apk: Path, aapt: Path, primary_version: str | None) -> None:
    """Fail before metadata generation unless the source info and APK agree."""
    if not apk.is_file() or apk.suffix != ".apk":
        raise SystemExit(f"--apk must point to an existing APK: {apk}")
    package_name = source_info.get("packageName", "")
    module = MODULES.get(package_name)
    if module is None:
        raise SystemExit(f"unsupported packageName in source info: {package_name!r}")
    version_name = source_info.get("versionName", "")
    version_code = source_info.get("versionCode")
    if not isinstance(version_code, int) or version_code < 0:
        raise SystemExit(f"invalid versionCode in source info: {version_code!r}")
    if primary_version is not None and version_name != primary_version:
        raise SystemExit(f"release tag version {primary_version} does not match source-info versionName {version_name!r}")
    expected_apk_name = f"tachiyomi-{package_name.removeprefix(PACKAGE_PREFIX)}-v{version_name}.apk"
    if apk.name != expected_apk_name:
        raise SystemExit(f"APK filename {apk.name!r} does not match expected {expected_apk_name!r}")
    if not (SCRIPT_ROOT / module["icon"]).is_file():
        raise SystemExit(f"missing PNG icon for {package_name}: {module['icon']}")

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

def build_legacy_index(releases: list[tuple[dict, Path]]) -> list[dict]:
    """Build Keiyoushi-style index.min.json entries for all shipped extensions."""
    return [
        {
            "name": source_info["name"],
            "pkg": source_info["packageName"],
            "apk": apk.name,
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
        for source_info, apk in releases
    ]


def build_repository(releases: list[tuple[dict, Path]], tag: str, repository_name: str, signing_key: str) -> dict:
    release_base = f"https://github.com/{repository_name}/releases/download/{tag}"
    extensions = []
    for source_info, apk in releases:
        package_name = source_info["packageName"]
        icon_path = MODULES[package_name]["icon"]
        extensions.append(
            {
                "name": source_info["name"],
                "packageName": package_name,
                "resources": {
                    "apkUrl": f"{release_base}/{apk.name}",
                    "iconUrl": f"https://raw.githubusercontent.com/{repository_name}/{tag}/{icon_path}",
                },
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
            },
        )
    return {
        "name": "MangaYun + NoyACG",
        "badgeLabel": "MANGA",
        "signingKey": signing_key.lower(),
        "contact": {"website": f"https://github.com/{repository_name}", "discord": None},
        "extensionList": {"extensions": extensions},
        "extensionListUrl": None,
    }

def validate_previous_repository(releases: list[tuple[dict, Path]], previous_repository: dict) -> None:
    previous_extensions = previous_repository.get("extensionList", {}).get("extensions")
    if not isinstance(previous_extensions, list):
        raise SystemExit("previous repository does not contain an extension list")
    previous_by_package = {}
    for extension in previous_extensions:
        package_name = extension.get("packageName")
        if package_name in previous_by_package:
            raise SystemExit(f"duplicate package in previous repository: {package_name!r}")
        previous_by_package[package_name] = extension

    current_packages = {source_info["packageName"] for source_info, _ in releases}
    missing_packages = previous_by_package.keys() - current_packages
    if missing_packages:
        raise SystemExit(f"release would remove existing packages: {sorted(missing_packages)!r}")

    for source_info, _ in releases:
        package_name = source_info["packageName"]
        previous = previous_by_package.get(package_name)
        if previous is None:
            continue
        old_code = previous.get("versionCode")
        new_code = source_info["versionCode"]
        if not isinstance(old_code, int) or old_code < 0:
            raise SystemExit(f"invalid previous versionCode for {package_name}: {old_code!r}")
        if new_code < old_code:
            raise SystemExit(f"versionCode downgrade for {package_name}: {old_code} -> {new_code}")
        if new_code == old_code and source_info["versionName"] != previous.get("versionName"):
            raise SystemExit(f"versionName changed without a versionCode increase for {package_name}")


def run_generator(args: argparse.Namespace, source_infos: list[dict]) -> tuple[dict, list[dict] | None]:
    if not re.fullmatch(r"[0-9a-fA-F]{64}", args.signing_key):
        raise SystemExit("--signing-key must be a 64-character SHA-256 fingerprint")
    if len(args.source_info) != len(args.apk) or len(source_infos) != len(args.apk):
        raise SystemExit("each --source-info must have exactly one position-matched --apk")
    if not source_infos:
        raise SystemExit("at least one source-info/APK pair is required")

    primary_package, primary_version = primary_tag(args.tag)
    package_names = [source_info.get("packageName") for source_info in source_infos]
    if len(package_names) != len(set(package_names)):
        raise SystemExit("duplicate packageName in release inputs")
    if primary_package not in package_names:
        raise SystemExit(f"primary release tag {args.tag!r} has no matching primary source-info")

    releases = []
    for source_info, apk in zip(source_infos, args.apk, strict=True):
        if not source_info.get("sources"):
            raise SystemExit("source info must contain at least one source")
        if source_info.get("contentWarning") not in CONTENT_WARNINGS:
            raise SystemExit("unsupported contentWarning in source info")
        primary_version_for_input = primary_version if source_info.get("packageName") == primary_package else None
        validate_release(source_info, apk, args.aapt, primary_version_for_input)
        releases.append((source_info, apk))

    if args.previous_repository is not None:
        validate_previous_repository(releases, args.previous_repository)
    repository = build_repository(releases, args.tag, args.repository, args.signing_key)
    legacy_index = build_legacy_index(releases) if args.legacy_index is not None else None
    return repository, legacy_index


def main() -> None:
    args = parse_args()
    try:
        source_infos = [json.loads(path.read_text(encoding="utf-8")) for path in args.source_info]
        previous_repository = (
            json.loads(args.previous_repository.read_text(encoding="utf-8"))
            if args.previous_repository is not None
            else None
        )
        if previous_repository is not None:
            args.previous_repository = previous_repository
    except (OSError, json.JSONDecodeError) as error:
        raise SystemExit(f"unable to read release metadata: {error}") from error
    try:
        repository, legacy_index = run_generator(args, source_infos)
    except (KeyError, TypeError) as error:
        raise SystemExit(f"incomplete source info: {error}") from error

    args.output.write_text(json.dumps(repository, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.legacy_index is not None and legacy_index is not None:
        args.legacy_index.write_text(json.dumps(legacy_index, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
if __name__ == "__main__":
    main()
