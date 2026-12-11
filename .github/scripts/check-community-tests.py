#!/usr/bin/env python3
"""Require an executed, passing community test suite before publishing."""

from __future__ import annotations

import argparse
from pathlib import Path
from xml.etree import ElementTree

SUITE = "eu.kanade.tachiyomi.extension.zh.mangayun.MangaYunCommunityTest"
DEFAULT_REPORT = (
    Path(__file__).resolve().parents[2]
    / "src/zh/mangayun/build/test-results/testDebugUnitTest"
    / f"TEST-{SUITE}.xml"
)


def validate_report(report: Path) -> int:
    suite = ElementTree.parse(report).getroot()
    if suite.tag != "testsuite" or suite.get("name") != SUITE:
        raise ValueError("expected the MangaYunCommunityTest JUnit report")
    cases = suite.findall("testcase")
    if not cases:
        raise ValueError("community tests did not execute any test cases")
    for case in cases:
        for outcome in ("failure", "error", "skipped"):
            if case.find(outcome) is not None:
                raise ValueError(f"community test {case.get('name')!r}: {outcome}")
    return len(cases)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path, nargs="?", default=DEFAULT_REPORT)
    args = parser.parse_args()
    try:
        count = validate_report(args.report)
    except (OSError, ElementTree.ParseError, ValueError) as error:
        parser.exit(1, f"Community test report check failed: {error}\n")
    print(f"Community tests: {count} executed, no failures, errors or skips")


if __name__ == "__main__":
    main()
