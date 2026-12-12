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

    def run_generator(
        self,
        *,
        tag: str = "v1.6.12",
        source_infos: list[dict] | None = None,
        apk_paths: list[Path] | None = None,
        badging: str | list[str] | None = None,
        previous_repository: dict | None = None,
    ) -> tuple[Path, Path]:
        source_infos = source_infos or [self.source_info]
        apk_paths = apk_paths or [self.apk]
        source_paths = []
        for index, source_info in enumerate(source_infos):
            source_path = self.root / f"source-info-{index}.json"
            source_path.write_text(json.dumps(source_info), encoding="utf-8")
            source_paths.append(source_path)
        output = self.root / "repo.json"
        legacy = self.root / "index.min.json"
        if badging is None:
            badgings = [
                f"package: name='{source_info['packageName']}' versionCode='{source_info['versionCode']}' versionName='{source_info['versionName']}'\n"
                for source_info in source_infos
            ]
        elif isinstance(badging, str):
            badgings = [badging]
        else:
            badgings = badging
        argv = ["generate-repo.py"]
        for source_path in source_paths:
            argv.extend(["--source-info", str(source_path)])
        for apk_path in apk_paths:
            argv.extend(["--apk", str(apk_path)])
        argv.extend([
            "--aapt", str(self.aapt), "--tag", tag, "--repository", "owner/repo",
            "--signing-key", "a" * 64, "--output", str(output), "--legacy-index", str(legacy),
        ])
        if previous_repository is not None:
            previous_path = self.root / "previous-repo.json"
            previous_path.write_text(json.dumps(previous_repository), encoding="utf-8")
            argv.extend(["--previous-repository", str(previous_path)])
        completed = [Mock(stdout=output_text) for output_text in badgings]
        with patch.object(sys, "argv", argv), patch.object(generate_repo.subprocess, "run", side_effect=completed):
            generate_repo.main()
        return output, legacy

    @staticmethod
    def make_noymanga_source_info(version_name: str = "1.6.1", version_code: int = 106001) -> dict:
        return {
            "name": "NoyManga",
            "packageName": "eu.kanade.tachiyomi.extension.zh.noymanga",
            "extensionLib": "mihon-api",
            "versionCode": version_code,
            "versionName": version_name,
            "contentWarning": 2,
            "sources": [{"id": "noymanga", "lang": "zh", "name": "NoyManga", "baseUrl": "https://noymanga.com"}],
        }

    @staticmethod
    def assert_decodable_png(test: unittest.TestCase, path: Path) -> None:
        import struct
        import zlib

        data = path.read_bytes()
        test.assertTrue(data.startswith(bytes((137, 80, 78, 71, 13, 10, 26, 10))), f"invalid PNG signature: {path}")
        offset = 8
        compressed = bytearray()
        dimensions = None
        has_end = False
        while offset < len(data):
            length = struct.unpack_from(">I", data, offset)[0]
            chunk_type = data[offset + 4 : offset + 8]
            chunk_data = data[offset + 8 : offset + 8 + length]
            expected_crc = struct.unpack_from(">I", data, offset + 8 + length)[0]
            test.assertEqual(zlib.crc32(chunk_type + chunk_data) & 0xFFFFFFFF, expected_crc, f"bad PNG CRC: {path}")
            if chunk_type == b"IHDR":
                width, height, bit_depth, color_type, compression, filtering, interlace = struct.unpack(">IIBBBBB", chunk_data)
                dimensions = (width, height, bit_depth, color_type, compression, filtering, interlace)
            elif chunk_type == b"IDAT":
                compressed.extend(chunk_data)
            elif chunk_type == b"IEND":
                has_end = True
                break
            offset += 12 + length
        test.assertTrue(has_end, f"PNG is missing IEND: {path}")
        test.assertIsNotNone(dimensions, f"PNG is missing IHDR: {path}")
        width, height, bit_depth, color_type, compression, filtering, interlace = dimensions
        test.assertGreaterEqual(min(width, height), 192)
        test.assertEqual(width, height)
        test.assertEqual((bit_depth, color_type, compression, filtering, interlace), (8, 6, 0, 0, 0))
        pixels = zlib.decompress(compressed)
        test.assertEqual(len(pixels), height * (width * 4 + 1))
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

    def test_invalid_tag_format_fails_before_writing_metadata(self) -> None:
        with self.assertRaisesRegex(SystemExit, "invalid release tag"):
            self.run_generator(tag="v1.6")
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



    def test_combined_release_includes_both_extensions_and_decodable_png_icons(self) -> None:
        noymanga_info = self.make_noymanga_source_info()
        noymanga_apk = self.root / "tachiyomi-zh.noymanga-v1.6.1.apk"
        noymanga_apk.write_bytes(b"test-noymanga-apk")
        output, legacy = self.run_generator(
            tag="noymanga-v1.6.1",
            source_infos=[self.source_info, noymanga_info],
            apk_paths=[self.apk, noymanga_apk],
        )

        repository = json.loads(output.read_text(encoding="utf-8"))
        index = json.loads(legacy.read_text(encoding="utf-8"))
        self.assertEqual(repository["name"], "MangaYun + NoyACG")
        extensions = {item["packageName"]: item for item in repository["extensionList"]["extensions"]}
        self.assertEqual(set(extensions), {generate_repo.MANGAYUN_PACKAGE, generate_repo.NOYMANGA_PACKAGE})
        self.assertEqual(extensions[generate_repo.MANGAYUN_PACKAGE]["versionName"], "1.6.12")
        self.assertEqual(extensions[generate_repo.NOYMANGA_PACKAGE]["versionName"], "1.6.1")
        self.assertEqual(
            extensions[generate_repo.MANGAYUN_PACKAGE]["resources"]["apkUrl"],
            "https://github.com/owner/repo/releases/download/noymanga-v1.6.1/" + self.apk.name,
        )
        self.assertEqual(
            extensions[generate_repo.NOYMANGA_PACKAGE]["resources"]["apkUrl"],
            "https://github.com/owner/repo/releases/download/noymanga-v1.6.1/" + noymanga_apk.name,
        )
        self.assertIn("src/zh/mangayun/res/mipmap-xxxhdpi/ic_launcher.png", extensions[generate_repo.MANGAYUN_PACKAGE]["resources"]["iconUrl"])
        self.assertIn("src/zh/noymanga/res/mipmap-xxxhdpi/ic_launcher.png", extensions[generate_repo.NOYMANGA_PACKAGE]["resources"]["iconUrl"])
        self.assertEqual({item["pkg"] for item in index}, set(extensions))
        self.assertEqual({item["version"] for item in index}, {"1.6.12", "1.6.1"})

        for module in generate_repo.MODULES.values():
            self.assert_decodable_png(self, generate_repo.SCRIPT_ROOT / module["icon"])

    def test_missing_release_pair_fails_before_writing_metadata(self) -> None:
        noymanga_info = self.make_noymanga_source_info()
        with self.assertRaisesRegex(SystemExit, "exactly one position-matched --apk"):
            self.run_generator(source_infos=[self.source_info, noymanga_info], apk_paths=[self.apk])
        self.assertFalse((self.root / "repo.json").exists())
        self.assertFalse((self.root / "index.min.json").exists())

    def test_duplicate_package_fails_before_writing_metadata(self) -> None:
        with self.assertRaisesRegex(SystemExit, "duplicate packageName"):
            self.run_generator(source_infos=[self.source_info, self.source_info], apk_paths=[self.apk, self.apk])
        self.assertFalse((self.root / "repo.json").exists())
        self.assertFalse((self.root / "index.min.json").exists())

    def test_noymanga_primary_tag_must_match_its_version(self) -> None:
        noymanga_info = self.make_noymanga_source_info(version_name="1.6.2", version_code=106002)
        noymanga_apk = self.root / "tachiyomi-zh.noymanga-v1.6.2.apk"
        noymanga_apk.write_bytes(b"test-noymanga-apk")
        with self.assertRaisesRegex(SystemExit, "release tag version 1.6.1"):
            self.run_generator(
                tag="noymanga-v1.6.1",
                source_infos=[self.source_info, noymanga_info],
                apk_paths=[self.apk, noymanga_apk],
            )
        self.assertFalse((self.root / "repo.json").exists())
        self.assertFalse((self.root / "index.min.json").exists())

    def test_tag_must_name_one_of_the_included_primary_extensions(self) -> None:
        with self.assertRaisesRegex(SystemExit, "has no matching primary source-info"):
            self.run_generator(tag="noymanga-v1.6.1")
        self.assertFalse((self.root / "repo.json").exists())

    def test_previous_repository_rejects_version_downgrade_and_name_reuse(self) -> None:
        old_mangayun = {"packageName": generate_repo.MANGAYUN_PACKAGE, "versionCode": 13, "versionName": "1.6.13"}
        with self.assertRaisesRegex(SystemExit, "versionCode downgrade"):
            self.run_generator(previous_repository={"extensionList": {"extensions": [old_mangayun]}})
        self.assertFalse((self.root / "repo.json").exists())

        same_code_old_name = {"packageName": generate_repo.MANGAYUN_PACKAGE, "versionCode": 12, "versionName": "1.6.11"}
        with self.assertRaisesRegex(SystemExit, "without a versionCode increase"):
            self.run_generator(previous_repository={"extensionList": {"extensions": [same_code_old_name]}})
        self.assertFalse((self.root / "repo.json").exists())

    def test_previous_repository_packages_cannot_be_dropped(self) -> None:
        old_mangayun = {"packageName": generate_repo.MANGAYUN_PACKAGE, "versionCode": 12, "versionName": "1.6.12"}
        old_noymanga = {"packageName": generate_repo.NOYMANGA_PACKAGE, "versionCode": 106001, "versionName": "1.6.1"}
        with self.assertRaisesRegex(SystemExit, "would remove existing packages"):
            self.run_generator(previous_repository={"extensionList": {"extensions": [old_mangayun, old_noymanga]}})
        self.assertFalse((self.root / "repo.json").exists())
        self.assertFalse((self.root / "index.min.json").exists())


class ReleaseNoteParsingTests(unittest.TestCase):
    def test_collect_commits_since_previous_tag_uses_full_tag_history(self) -> None:
        responses = [Mock(stdout="v1.6.11\npreview-test\n"), Mock(stdout="v1.6.11\n"), Mock(stdout="fix(api): nonce\n")]
        with patch.object(release_notes.subprocess, "run", side_effect=responses) as run:
            previous, commits = release_notes.collect_commits("v1.6.12")
        self.assertEqual(previous, "v1.6.11")
        self.assertEqual(commits, ["fix(api): nonce"])
        self.assertNotIn("preview-test", run.call_args_list[1].args[0])
        self.assertEqual(run.call_args_list[2].args[0], ["git", "log", "v1.6.11..v1.6.12", "--format=%s"])

    def test_release_notes_cli_compares_combined_snapshots_ignoring_unrelated_tag(self) -> None:
        import os
        import subprocess

        with tempfile.TemporaryDirectory() as temporary_directory:
            root = Path(temporary_directory)
            env = dict(os.environ, GIT_AUTHOR_NAME="Fixture", GIT_AUTHOR_EMAIL="fixture@example.invalid",
                       GIT_COMMITTER_NAME="Fixture", GIT_COMMITTER_EMAIL="fixture@example.invalid", PYTHONUTF8="1")

            def git(*arguments: str) -> None:
                subprocess.run(["git", "-C", str(root), *arguments], env=env, check=True, capture_output=True)

            git("init")
            git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "feat: old shared release")
            git("tag", "v1.6.17")
            git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "feat: noymanga first snapshot")
            git("tag", "noymanga-v1.6.1")
            git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "fix: preserve this change")
            git("tag", "unrelated-preview")
            git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "fix: latest shared change")
            git("tag", "v1.6.18")
            infos = []
            for module, name, version in (("mangayun", "MangaYun", "1.6.18"), ("noymanga", "NoyManga", "1.6.1")):
                path = root / f"{module}.json"
                path.write_text(json.dumps({"name": name, "versionName": version}), encoding="utf-8")
                infos.extend(["--source-info", str(path)])
            result = subprocess.run(
                [sys.executable, str(Path(release_notes.__file__)), "v1.6.18", *infos],
                cwd=root, env=env, check=True, capture_output=True, encoding="utf-8",
            )
            self.assertIn("noymanga-v1.6.1..v1.6.18", result.stdout)
            self.assertIn("MangaYun 1.6.18", result.stdout)
            self.assertIn("NoyManga 1.6.1", result.stdout)
            self.assertIn("preserve this change", result.stdout)
            self.assertIn("latest shared change", result.stdout)
            self.assertNotIn("old shared release", result.stdout)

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
