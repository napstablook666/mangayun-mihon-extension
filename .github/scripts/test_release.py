from __future__ import annotations

import importlib.util
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch


def load_script(name: str, filename: str):
    path = Path(__file__).parent / filename
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Unable to load {path}")
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


generate_repo = load_script("generate_repo", "generate-repo.py")
release_notes = load_script("release_notes", "release-notes.py")
community_tests = load_script("community_tests", "check-community-tests.py")


class ReleaseMetadataTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.apk = self.root / "tachiyomi-zh.mangayun-v1.6.12.apk"
        self.apk.write_bytes(b"test-apk")
        self.source_info = {
            "name": "MangaYun",
            "packageName": "eu.kanade.tachiyomi.extension.zh.mangayun",
            "extensionLib": "mihon-api",
            "versionCode": 12,
            "versionName": "1.6.12",
            "contentWarning": 1,
            "sources": [{"id": "mangayun", "lang": "zh", "name": "MangaYun", "baseUrl": "https://mangayun.com"}],
        }
        self.aapt = self.root / "aapt"

    def run_generator(self, *, tag: str = "v1.6.12", badging: str | None = None) -> tuple[Path, Path]:
        source_path = self.root / "source-info.json"
        source_path.write_text(json.dumps(self.source_info), encoding="utf-8")
        output = self.root / "repo.json"
        legacy = self.root / "index.min.json"
        if badging is None:
            badging = "package: name='eu.kanade.tachiyomi.extension.zh.mangayun' versionCode='12' versionName='1.6.12'\n"
        completed = Mock(stdout=badging)
        with patch.object(sys, "argv", [
            "generate-repo.py", "--source-info", str(source_path), "--apk", str(self.apk),
            "--aapt", str(self.aapt), "--tag", tag, "--repository", "owner/repo",
            "--signing-key", "a" * 64, "--output", str(output), "--legacy-index", str(legacy),
        ]), patch.object(generate_repo.subprocess, "run", return_value=completed):
            generate_repo.main()
        return output, legacy

    def test_matching_tag_source_info_filename_and_manifest_pass(self) -> None:
        output, legacy = self.run_generator()
        repository = json.loads(output.read_text(encoding="utf-8"))
        index = json.loads(legacy.read_text(encoding="utf-8"))
        self.assertEqual(repository["extensionList"]["extensions"][0]["versionName"], "1.6.12")
        self.assertEqual(index[0]["apk"], self.apk.name)

    def test_tag_mismatch_fails_before_writing_metadata(self) -> None:
        with self.assertRaisesRegex(SystemExit, "does not match source-info"):
            self.run_generator(tag="v1.6.13")
        self.assertFalse((self.root / "repo.json").exists())
        self.assertFalse((self.root / "index.min.json").exists())

    def test_manifest_mismatch_fails_before_writing_metadata(self) -> None:
        wrong_badging = "package: name='eu.kanade.tachiyomi.extension.zh.mangayun' versionCode='11' versionName='1.6.11'\n"
        with self.assertRaisesRegex(SystemExit, "APK manifest"):
            self.run_generator(badging=wrong_badging)
        self.assertFalse((self.root / "repo.json").exists())
        self.assertFalse((self.root / "index.min.json").exists())

    def test_wrong_apk_filename_fails_before_manifest_check(self) -> None:
        self.apk = self.root / "tachiyomi-zh.mangayun-v1.6.11.apk"
        self.apk.write_bytes(b"test-apk")
        with self.assertRaisesRegex(SystemExit, "APK filename"):
            self.run_generator()
        self.assertFalse((self.root / "repo.json").exists())



class ReleaseNoteParsingTests(unittest.TestCase):
    def test_collect_commits_since_previous_tag_uses_full_tag_history(self) -> None:
        responses = [Mock(stdout="v1.6.11\n"), Mock(stdout="fix(api): nonce\n")]
        with patch.object(release_notes.subprocess, "run", side_effect=responses) as run:
            previous, commits = release_notes.collect_commits("v1.6.12")
        self.assertEqual(previous, "v1.6.11")
        self.assertEqual(commits, ["fix(api): nonce"])
        self.assertEqual(run.call_args_list[1].args[0], ["git", "log", "v1.6.11..v1.6.12", "--format=%s"])

class ReleaseNotesTests(unittest.TestCase):
    def test_scoped_conventional_commits_are_grouped(self) -> None:
        notes = release_notes.build_notes("v2.0.0", ["feat(api): add lookup", "fix: handle empty body"], "v1.9.0")
        self.assertIn("🚀 新功能\n- add lookup", notes)
        self.assertIn("🐛 修复\n- handle empty body", notes)

    def test_unknown_commit_subject_is_preserved(self) -> None:
        notes = release_notes.build_notes("v2.0.0", ["Merge branch custom"], "v1.9.0")
        self.assertIn("📝 其他\n- Merge branch custom", notes)

    def test_no_previous_tag_does_not_claim_initial_release(self) -> None:
        notes = release_notes.build_notes("v2.0.0", [], None)
        self.assertIn("检查标签与检出深度", notes)
        self.assertNotIn("初始版本", notes)

    def test_no_matching_categories_does_not_drop_commits(self) -> None:
        notes = release_notes.build_notes("v2.0.0", ["refactor: keep this"], "v1.9.0")
        self.assertIn("- refactor: keep this", notes)

    def test_collect_commits_without_previous_tag(self) -> None:
        responses = [Mock(stdout=""), Mock(stdout="")]
        with patch.object(release_notes.subprocess, "run", side_effect=responses) as run:
            previous, commits = release_notes.collect_commits("v2.0.0")
        self.assertIsNone(previous)
        self.assertEqual(commits, [])
        self.assertEqual(run.call_count, 2)


class CommunityTestReportTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.report = Path(self.temp.name) / "TEST-community.xml"

    def write_report(self, cases: str) -> None:
        self.report.write_text(
            f'<testsuite name="{community_tests.SUITE}">{cases}</testsuite>',
            encoding="utf-8",
        )

    def test_passing_report_counts_executed_cases(self) -> None:
        self.write_report('<testcase name="mapping"/><testcase name="pagination"/>')
        self.assertEqual(community_tests.validate_report(self.report), 2)

    def test_missing_or_malformed_report_fails(self) -> None:
        with self.assertRaises(FileNotFoundError):
            community_tests.validate_report(self.report)
        self.report.write_text("not XML", encoding="utf-8")
        with self.assertRaises(community_tests.ElementTree.ParseError):
            community_tests.validate_report(self.report)

    def test_empty_report_fails_instead_of_accepting_no_source(self) -> None:
        self.write_report("")
        with self.assertRaisesRegex(ValueError, "did not execute"):
            community_tests.validate_report(self.report)

    def test_wrong_suite_fails(self) -> None:
        self.report.write_text('<testsuite name="OtherTest"><testcase/></testsuite>', encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "expected the MangaYunCommunityTest"):
            community_tests.validate_report(self.report)

    def test_failed_error_and_skipped_cases_fail(self) -> None:
        for outcome in ("failure", "error", "skipped"):
            with self.subTest(outcome=outcome):
                self.write_report(f'<testcase name="mapping"><{outcome}/></testcase>')
                with self.assertRaisesRegex(ValueError, outcome):
                    community_tests.validate_report(self.report)


if __name__ == "__main__":
    unittest.main()
