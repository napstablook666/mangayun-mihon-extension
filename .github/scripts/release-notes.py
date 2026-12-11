#!/usr/bin/env python3
"""Generate repository-wide notes for a combined extension release snapshot."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
from pathlib import Path

CATEGORY_PATTERNS = (
    ("🚀 新功能", re.compile(r"^feat(?:\([^)]*\))?:\s*")),
    ("⚡ 性能优化", re.compile(r"^perf(?:\([^)]*\))?:\s*")),
    ("🐛 修复", re.compile(r"^fix(?:\([^)]*\))?:\s*")),
    ("🔧 杂项", re.compile(r"^(?:chore|ci|docs)(?:\([^)]*\))?:\s*")),
)
RELEASE_TAG = re.compile(r"(?:v|noymanga-v)\d+\.\d+\.\d+")


def build_notes(
    tag: str,
    commits: list[str],
    previous_tag: str | None,
    shipped_versions: list[tuple[str, str]] | None = None,
) -> str:
    grouped: dict[str, list[str]] = {}
    uncategorized: list[str] = []

    for subject in commits:
        for heading, pattern in CATEGORY_PATTERNS:
            if pattern.match(subject):
                grouped.setdefault(heading, []).append(f"- {pattern.sub('', subject, count=1)}")
                break
        else:
            uncategorized.append(f"- {subject}")

    sections = [f"{heading}\n" + "\n".join(lines) for heading, lines in grouped.items()]
    if uncategorized:
        sections.append("📝 其他\n" + "\n".join(uncategorized))
    if not sections:
        message = "本次版本没有可归类的提交。" if previous_tag else "未找到可比较的提交历史，请检查标签与检出深度。"
        sections.append(f"ℹ️ 更新\n- {message}")

    inventory = ""
    if shipped_versions:
        inventory = "### 本次包含\n\n" + "\n".join(f"- {name} {version}" for name, version in shipped_versions)
        inventory += "\n\n两款扩展共用一个仓库链接，各自独立更新。以下记录整个仓库的变更。\n\n"
    comparison = f"比较范围：`{previous_tag}..{tag}`\n\n" if previous_tag else ""
    return f"## {tag}\n\n" + inventory + comparison + "### 更新内容\n\n" + "\n\n".join(sections)


def collect_commits(tag: str) -> tuple[str | None, list[str]]:
    if RELEASE_TAG.fullmatch(tag) is None:
        raise ValueError(f"unsupported release tag: {tag!r}")
    tags = subprocess.run(
        ["git", "tag", "--merged", f"{tag}^"],
        check=True,
        capture_output=True,
        text=True,
    ).stdout.splitlines()
    supported = [candidate for candidate in tags if RELEASE_TAG.fullmatch(candidate)]
    previous = None
    if supported:
        matches = [argument for candidate in supported for argument in ("--match", candidate)]
        previous = subprocess.run(
            ["git", "describe", "--tags", "--abbrev=0", *matches, f"{tag}^"],
            check=True,
            capture_output=True,
            text=True,
        ).stdout.strip()
    revision = f"{previous}..{tag}" if previous else tag
    result = subprocess.run(
        ["git", "log", revision, "--format=%s"],
        check=True,
        capture_output=True,
        text=True,
    )
    return previous, result.stdout.splitlines()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("tag")
    parser.add_argument("--source-info", type=Path, action="append", default=[])
    args = parser.parse_args()
    versions = []
    for path in args.source_info:
        source_info = json.loads(path.read_text(encoding="utf-8"))
        versions.append((source_info["name"], source_info["versionName"]))
    previous, commits = collect_commits(args.tag)
    print(build_notes(args.tag, commits, previous, versions), end="")


if __name__ == "__main__":
    main()
