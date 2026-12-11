from __future__ import annotations

import json
import subprocess
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / ".github" / "workflows" / "build-noymanga.yml"
MANGAYUN_WORKFLOW = ROOT / ".github" / "workflows" / "release-mangayun.yml"
EVIDENCE = ROOT / "docs" / "development" / "noymanga-api-evidence.json"


class NoyMangaWorkflowContractTests(unittest.TestCase):
    def test_dedicated_workflow_runs_required_checks_and_uploads_distinct_apk(self) -> None:
        workflow = WORKFLOW.read_text(encoding="utf-8")

        self.assertIn("workflow_dispatch:", workflow)
        self.assertIn("push:", workflow)
        self.assertIn("pull_request:", workflow)
        self.assertIn('"src/zh/noymanga/**"', workflow)
        self.assertIn("actions/setup-java@v4", workflow)
        self.assertIn('java-version: "21"', workflow)
        self.assertIn("actions/setup-python@v5", workflow)
        self.assertIn(
            "PYTHONDONTWRITEBYTECODE=1 python -m unittest discover -s .github/scripts -p 'test_*.py' -v",
            workflow,
        )
        self.assertIn(
            "./gradlew :src:zh:noymanga:testDebugUnitTest :src:zh:noymanga:lintRelease --no-daemon",
            workflow,
        )
        self.assertIn(
            "./gradlew :src:zh:noymanga:assembleRelease --no-daemon",
            workflow,
        )
        self.assertIn("actions/upload-artifact@v4", workflow)
        self.assertIn("name: noymanga-release-apk", workflow)
        self.assertIn(
            "path: src/zh/noymanga/build/outputs/apk/release/*.apk",
            workflow,
        )
        self.assertNotIn("mangayun-release-apk", workflow)

    def test_workflow_has_no_release_publication_or_index_replacement_path(self) -> None:
        workflow = WORKFLOW.read_text(encoding="utf-8").lower()

        for forbidden in (
            "generate-repo.py",
            "repo.json",
            "index.min.json",
            "gh release",
            "git tag",
            "release-mangayun.yml",
        ):
            self.assertNotIn(forbidden, workflow)
        self.assertIn("permissions:\n  contents: read", workflow)

    def test_mangayun_workflow_stays_separate_and_unmodified(self) -> None:
        mangayun = MANGAYUN_WORKFLOW.read_text(encoding="utf-8")
        self.assertNotIn("noymanga", mangayun.lower())

        git = ROOT / ".git"
        if git.exists():
            changed = subprocess.run(
                ["git", "diff", "HEAD", "--", ".github/workflows/release-mangayun.yml"],
                cwd=ROOT,
                check=True,
                capture_output=True,
                text=True,
            )
            self.assertEqual("", changed.stdout.strip())

    def test_dated_sanitized_live_evidence_contains_required_observations(self) -> None:
        evidence_text = EVIDENCE.read_text(encoding="utf-8")
        evidence = json.loads(evidence_text)

        self.assertRegex(evidence["observed_at"], r"^2026-12-11$")
        self.assertTrue(evidence["sanitized"])

        login = evidence["login"]
        self.assertEqual(200, login["http_status"])
        self.assertEqual("ok", login["business_status"])
        cookie = login["session_cookie"]
        self.assertEqual("NOY_SESSION", cookie["name"])
        self.assertTrue(cookie["present"])
        self.assertFalse(cookie["value_recorded"])
        self.assertNotIn('"value":', evidence_text.lower())
        self.assertNotIn('"password":', evidence_text.lower())
        self.assertGreater(evidence["catalog"]["popular"]["count"], 0)
        self.assertGreater(evidence["catalog"]["latest"]["count"], 0)
        self.assertGreater(evidence["catalog"]["search"]["count"], 0)

        book = evidence["book"]
        self.assertGreater(book["id"], 0)
        self.assertGreater(book["chapter_count"], 0)
        self.assertGreater(book["chapter_id"], 0)

        reader = evidence["reader"]
        self.assertEqual(39, reader["page_count"])
        self.assertEqual(200, reader["image"]["http_status"])
        self.assertEqual("image/webp", reader["image"]["content_type"])

        check_in = evidence["check_in"]
        self.assertTrue(check_in["today"])
        self.assertEqual(0, check_in["sign_requests"])


if __name__ == "__main__":
    unittest.main()
