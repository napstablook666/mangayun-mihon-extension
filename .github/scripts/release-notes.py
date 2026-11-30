#!/usr/bin/env python3
"""Generate resilient release notes from commits since the previous version tag."""

from __future__ import annotations

import argparse
import re
import subprocess

CATEGORY_PATTERNS = (
    ("🚀 新功能", re.compile(r"^feat(?:\([^)]*\))?:\s*")),
    ("⚡ 性能优化", re.compile(r"^perf(?:\([^)]*\))?:\s*")),
    ("🐛 修复", re.compile(r"^fix(?:\([^)]*\))?:\s*")),
    ("🔧 杂项", re.compile(r"^(?:chore|ci|docs)(?:\([^)]*\))?:\s*")),
)


def build_notes(tag: str, commits: list[str], previous_tag: str | None) -> str:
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

    return f"## {tag}\n\n### 更新内容\n\n" + "\n\n".join(sections)


def collect_commits(tag: str) -> tuple[str | None, list[str]]:
    previous = subprocess.run(
        ["git", "describe", "--tags", "--abbrev=0", f"{tag}^"],
        check=False,
        capture_output=True,
        text=True,
    ).stdout.strip() or None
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
    args = parser.parse_args()
    previous, commits = collect_commits(args.tag)
    print(build_notes(args.tag, commits, previous), end="")


if __name__ == "__main__":
    main()
