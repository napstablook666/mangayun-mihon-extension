# Release checklist and automation contract

## Before creating a version tag

1. Update the extension version once in its build configuration. Build from the exact commit that will receive the tag.
2. Confirm the version tag is new and points to that commit. Never replace a published tag to repair an artifact.
3. Build and lint the release APK in GitHub Actions only; never assemble APKs locally. The source-info JSON is generated during the workflow's `assembleRelease`; never compare against an old build directory before that workflow rebuilds it.
4. Before metadata files or GitHub Release assets are written, require all of these to agree:
   - tag `vX.Y.Z`;
   - generated source-info `versionName == X.Y.Z` and `versionCode`;
   - APK filename `tachiyomi-<module>-vX.Y.Z.apk`;
   - APK manifest package name, version code and version name from `aapt dump badging`;
   - generated repo metadata and legacy index refer to that APK and same source-info.
5. A failed check stops publication before `repo.json`, `index.min.json`, or Release API mutations. Diagnose and rebuild from the intended commit; do not manually rename an old APK to satisfy the check.
6. Test release-note generation for scoped Conventional Commit subjects, no matching categories, no previous tag, and empty commit range. Ensure checkout fetches tags and enough history for the comparison.

## After publishing

1. Verify the tag commit and successful workflow run.
2. Inspect Release notes and all required asset names; download or query repository indexes and verify the embedded version and APK URL.
3. Install the exact Release APK on a test device and record the extension version shown by the host app before testing the reported bug. A green build alone does not prove the correct artifact was delivered.
4. For site regressions, identify which boundary failed (API signing/DTO, details/chapter API, image host/Referer, or installed artifact). Preserve sanitized status, response body, request host and relevant headers; exclude cookies and account tokens.
5. On repair, repeat build, publication asset, and installed-version checks. Mark resolved only after the originally reported scenario succeeds on that version.

## Rollback and destructive changes

- Do not force-push, move an existing release tag, or silently replace an established version. Stop and report if the expected tag/Release already exists unexpectedly.
- Prefer a corrective version with a new tag. Keep the previous known-good artifact available until replacement verification completes.
- Pruning releases/tags is destructive: list exact candidates and verify retention policy before deletion. A cleanup error may be non-fatal only if publication succeeded and the retained versions are checked separately.
- Keep machine-local AI state ignored, but preserve reusable project contracts and release procedures in Git-tracked `docs/`.
