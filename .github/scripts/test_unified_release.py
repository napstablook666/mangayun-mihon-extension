from __future__ import annotations

import contextlib
import copy
import importlib.util
import io
import json
import subprocess
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
PUBLISHER = ROOT / ".github/workflows/release-mangayun.yml"
PREVIEW = ROOT / ".github/workflows/build-noymanga.yml"
REPOSITORY_URL = "https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/repo.json"
LEGACY_URL = "https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/index.min.json"
PINNED_CERTIFICATE = "".join((
    "87be6613", "fa041670", "cbe89167", "2f561a0f",
    "03c780e2", "38b1919d", "50dc663e", "3a55e3e1",
))

def load_verifier():
    spec = importlib.util.spec_from_file_location("verify_repo", ROOT / ".github/scripts/verify-repo.py")
    if spec is None or spec.loader is None:
        raise RuntimeError("missing repository verifier")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


verifier = load_verifier()


class RepositoryVerifierIntegrationTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.evidence = Path(self.temp.name) / "evidence"
        self.responses: dict[str, bytes] = {}
        responses = self.responses

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self) -> None:
                body = responses.get(self.path)
                self.send_response(200 if body is not None else 404)
                self.end_headers()
                self.wfile.write(body if body is not None else b"not found")

            def log_message(self, _format: str, *args) -> None:
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=lambda: self.server.serve_forever(poll_interval=0.01))
        self.thread.start()
        self.addCleanup(self.stop_server)
        self.base_url = f"http://127.0.0.1:{self.server.server_port}"
        self.extensions = []
        self.legacy = []
        for module, version, code in (("mangayun", "1.6.17", 106017), ("noymanga", "1.6.1", 106001)):
            package = f"eu.kanade.tachiyomi.extension.zh.{module}"
            apk_name = f"tachiyomi-zh.{module}-v{version}.apk"
            self.extensions.append({
                "packageName": package,
                "versionName": version,
                "versionCode": code,
                "resources": {"apkUrl": f"{self.base_url}/{apk_name}", "iconUrl": f"{self.base_url}/{module}.png"},
            })
            self.legacy.append({"pkg": package, "version": version, "code": code, "apk": apk_name})
            self.responses[f"/{apk_name}"] = json.dumps({
                "package": package, "version": version, "code": code, "signer": PINNED_CERTIFICATE,
            }).encode()
            icon = ROOT / f"src/zh/{module}/res/mipmap-xxxhdpi/ic_launcher.png"
            self.responses[f"/{module}.png"] = icon.read_bytes()
        self.repository = {
            "name": "MangaYun + NoyACG", "badgeLabel": "MANGA", "signingKey": PINNED_CERTIFICATE,
            "extensionList": {"extensions": self.extensions},
        }
        self.publish_documents()

    def stop_server(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)
        self.assertFalse(self.thread.is_alive())

    def publish_documents(self) -> None:
        self.responses["/repo.json"] = json.dumps(self.repository).encode()
        self.responses["/index.min.json"] = json.dumps(self.legacy).encode()

    @staticmethod
    def sdk_run(command, **_kwargs):
        # APK bytes are fixture data; only the external SDK inspection is faked.
        metadata = json.loads(Path(command[-1]).read_bytes())
        if command[1:3] == ["dump", "badging"]:
            output = f"package: name='{metadata['package']}' versionCode='{metadata['code']}' versionName='{metadata['version']}'\n"
        elif command[1:3] == ["verify", "--print-certs"]:
            output = f"Signer #1 certificate SHA-256 digest: {metadata['signer']}\n"
        else:
            raise AssertionError(f"unexpected SDK command: {command!r}")
        return subprocess.CompletedProcess(command, 0, stdout=output, stderr="")

    def run_verifier(self) -> dict:
        with patch.object(verifier.subprocess, "run", side_effect=self.sdk_run):
            return verifier.verify(
                f"{self.base_url}/repo.json", f"{self.base_url}/index.min.json",
                Path("aapt"), Path("apksigner"), self.evidence,
            )

    def assert_no_success_evidence(self) -> None:
        self.assertFalse((self.evidence / "verification.json").exists())

    def test_both_indexes_downloads_icons_metadata_and_signers_pass(self) -> None:
        result = self.run_verifier()
        self.assertEqual(result["result"], "verified")
        self.assertEqual({row["package"] for row in result["packages"]}, verifier.EXPECTED_PACKAGES)
        self.assertEqual({row["signing_key"] for row in result["packages"]}, {PINNED_CERTIFICATE})
        self.assertEqual({row["version_name"] for row in result["packages"]}, {"1.6.17", "1.6.1"})
        self.assertTrue((self.evidence / "verification.json").is_file())
        self.assertEqual(len(list((self.evidence / "downloads").glob("*.apk"))), 2)

    def test_main_uses_the_same_loopback_verification_path(self) -> None:
        argv = [
            "verify-repo.py", "--repository-url", f"{self.base_url}/repo.json",
            "--legacy-index-url", f"{self.base_url}/index.min.json", "--aapt", "aapt",
            "--apksigner", "apksigner", "--evidence-dir", str(self.evidence),
        ]
        output = io.StringIO()
        with patch.object(sys, "argv", argv), patch.object(verifier.subprocess, "run", side_effect=self.sdk_run), contextlib.redirect_stdout(output):
            verifier.main()
        self.assertEqual(json.loads(output.getvalue())["result"], "verified")

    def test_missing_or_duplicate_packages_in_either_index_fail(self) -> None:
        for target in ("repository", "legacy"):
            for duplicate in (False, True):
                with self.subTest(target=target, duplicate=duplicate):
                    original_repository = copy.deepcopy(self.repository)
                    original_legacy = copy.deepcopy(self.legacy)
                    entries = self.repository["extensionList"]["extensions"] if target == "repository" else self.legacy
                    entries.pop()
                    if duplicate:
                        entries.append(copy.deepcopy(entries[0]))
                    self.publish_documents()
                    with self.assertRaisesRegex(ValueError, "exactly both"):
                        self.run_verifier()
                    self.assert_no_success_evidence()
                    self.repository = original_repository
                    self.legacy = original_legacy

    def test_external_http_urls_are_rejected_before_downloading(self) -> None:
        with self.assertRaisesRegex(ValueError, "must use HTTPS"):
            verifier.verify(
                "http://example.invalid/repo.json", f"{self.base_url}/index.min.json",
                Path("aapt"), Path("apksigner"), self.evidence,
            )
        self.assert_no_success_evidence()

        self.repository["extensionList"]["extensions"][0]["resources"]["apkUrl"] = "http://example.invalid/release.apk"
        self.publish_documents()
        with self.assertRaisesRegex(ValueError, "must use HTTPS"):
            self.run_verifier()
        self.assert_no_success_evidence()

    def test_bad_icon_and_missing_apk_http_responses_fail(self) -> None:
        apk_path = "/" + self.legacy[0]["apk"]
        for path, replacement in (("/mangayun.png", b"<html>error</html>"), (apk_path, None)):
            with self.subTest(path=path):
                original = self.responses[path]
                if replacement is None:
                    del self.responses[path]
                else:
                    self.responses[path] = replacement
                with self.assertRaises((ValueError, verifier.urllib.error.URLError)):
                    self.run_verifier()
                self.assert_no_success_evidence()
                self.responses[path] = original

    def test_apk_and_legacy_version_disagreements_fail(self) -> None:
        self.repository["extensionList"]["extensions"][0]["versionName"] = "1.6.18"
        self.publish_documents()
        with self.assertRaisesRegex(ValueError, "APK metadata disagrees"):
            self.run_verifier()
        self.assert_no_success_evidence()
        self.repository["extensionList"]["extensions"][0]["versionName"] = "1.6.17"
        self.legacy[0]["code"] = 106018
        self.publish_documents()
        with self.assertRaisesRegex(ValueError, "index.min.json metadata disagrees"):
            self.run_verifier()
        self.assert_no_success_evidence()

    def test_repository_certificate_change_and_debug_signed_apk_fail(self) -> None:
        self.repository["signingKey"] = "f" * 64
        self.publish_documents()
        with self.assertRaisesRegex(ValueError, "signingKey differs"):
            self.run_verifier()
        self.repository["signingKey"] = PINNED_CERTIFICATE
        self.publish_documents()
        path = "/" + self.legacy[1]["apk"]
        metadata = json.loads(self.responses[path])
        metadata["signer"] = "d" * 64
        self.responses[path] = json.dumps(metadata).encode()
        with self.assertRaisesRegex(ValueError, "APK signer differs"):
            self.run_verifier()
        self.assert_no_success_evidence()


class UnifiedWorkflowContractTests(unittest.TestCase):
    def setUp(self) -> None:
        self.publisher = PUBLISHER.read_text(encoding="utf-8")
        self.preview = PREVIEW.read_text(encoding="utf-8")

    def test_both_tag_families_build_test_and_lint_both_extensions(self) -> None:
        for tag in ('"v*"', '"noymanga-v*"'):
            self.assertIn(tag, self.publisher)
        for module in ("mangayun", "noymanga"):
            for task in ("testDebugUnitTest", "spotlessKotlinCheck", "assembleRelease"):
                self.assertIn(f":src:zh:{module}:{task}", self.publisher)
        self.assertIn("group: official-extension-repository", self.publisher)
        for path in ('"gradle/**"', '"settings.gradle.kts"', '"gradlew.bat"'):
            self.assertIn(path, self.publisher)
        self.assertIn(":src:zh:mangayun:lintRelease", self.publisher)
        self.assertIn(":src:zh:noymanga:lintRelease", self.publisher)
        self.assertIn("cancel-in-progress: false", self.publisher)
        self.assertIn("queue: max", self.publisher)
        self.assertIn("if: github.event_name == 'push' && startsWith(github.ref, 'refs/tags/')", self.publisher)

    def test_signing_and_previous_repository_gates_precede_publication(self) -> None:
        self.assertEqual(verifier.EXPECTED_SIGNING_KEY, PINNED_CERTIFICATE)
        self.assertIn('runpy.run_path(".github/scripts/verify-repo.py")["EXPECTED_SIGNING_KEY"]', self.publisher)
        self.assertNotIn(".omt3/", self.publisher)
        self.assertIn("--previous-repository previous/repo.json", self.publisher)
        self.assertIn('gh release download "$previous_tag" --pattern repo.json', self.publisher)
        self.assertIn("--apksigner", self.publisher)
        stage = self.publisher.index("--evidence-dir evidence/staged")
        upload = self.publisher.index("gh release upload")
        uploaded = self.publisher.index("--evidence-dir evidence/uploaded")
        promote = self.publisher.index("--draft=false --latest")
        self.assertLess(stage, upload)
        self.assertLess(upload, uploaded)
        self.assertLess(uploaded, promote)

    def test_drafts_can_resume_published_tags_are_immutable_and_history_is_retained(self) -> None:
        self.assertIn("--verify-tag --draft", self.publisher)
        self.assertIn("Published releases are immutable", self.publisher)
        self.assertIn("jq -r '.draft'", self.publisher)
        self.assertIn("--clobber", self.publisher)
        self.assertNotIn("gh release delete", self.publisher)
        self.assertNotIn("--cleanup-tag", self.publisher)
        self.assertIn('gh release edit "$PREVIOUS_TAG" --latest', self.publisher)
        self.assertIn("releases/latest/download/repo.json", self.publisher)
        self.assertIn("releases/latest/download/index.min.json", self.publisher)

    def test_preview_is_read_only_and_never_publishes_or_uses_release_secrets(self) -> None:
        self.assertIn("permissions:\n  contents: read", self.preview)
        self.assertIn("name: noymanga-preview-apk", self.preview)
        for forbidden in ("generate-repo.py", "gh release", "contents: write", "secrets.", "signingkey.jks"):
            self.assertNotIn(forbidden, self.preview)


class RepositoryDocumentationContractTests(unittest.TestCase):
    def test_both_readmes_keep_one_repository_and_independent_versions(self) -> None:
        for filename in ("README.md", "README.en.md"):
            with self.subTest(filename=filename):
                text = (ROOT / filename).read_text(encoding="utf-8")
                for required in (REPOSITORY_URL, LEGACY_URL, "MangaYun", "NoyACG", "vX.Y.Z", "noymanga-vX.Y.Z", "./docs/development/noymanga.md", "noymanga-preview-apk"):
                    self.assertIn(required, text)
                self.assertNotIn("./gradlew :src:zh:mangayun:assembleRelease", text)

    def test_guide_and_checklist_explain_official_signing_and_cutover(self) -> None:
        guide = (ROOT / "docs/development/noymanga.md").read_text(encoding="utf-8")
        checklist = (ROOT / "docs/development/release-checklist.md").read_text(encoding="utf-8")
        for required in (REPOSITORY_URL, LEGACY_URL, "noymanga-vX.Y.Z", "noymanga-preview-apk", "MangaYun", "签名", "卸载", "release-checklist.md"):
            self.assertIn(required, guide)
        for required in ("noymanga-vX.Y.Z", "repo.json", "index.min.json", "certificate", "debug-signed", "Rollback", "latest", "draft", "historical"):
            self.assertIn(required, checklist)


if __name__ == "__main__":
    unittest.main()
