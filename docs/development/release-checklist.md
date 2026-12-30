# Release checklist and automation contract

## Before creating a version tag

1. Update only the version of the extension being released. MangaYun uses `vX.Y.Z`; NoyManga uses `noymanga-vX.Y.Z`. The other extension keeps its own version.
2. Confirm the tag is new and points to the reviewed commit. A failed or draft run may resume the same tag; a published tag and release are immutable. Never move a published tag to repair an artifact.
3. Build and sign both release APKs in GitHub Actions only. The workflow uses the existing release keystore and verifies each APK’s package, version code, version name, and certificate fingerprint. Never assemble release APKs locally.
4. Before publishing, compare the generated source-info and APK manifest for each extension. Require both packages, both independently versioned APKs, matching `repo.json` and `index.min.json`, valid raster icon URLs, and no version downgrade or package removal relative to the previous live repository.
5. The repository `signingKey` must match the SHA-256 certificate fingerprint on both official APKs. The tracked verifier pins the certificate established by the released MangaYun APK; a metadata value that disagrees with the APK must not be treated as the signing identity.
6. Generate release notes from the previous supported repository release (`vX.Y.Z` or `noymanga-vX.Y.Z`) and list both extension versions in the combined snapshot. Ensure checkout fetches all tags and history needed for that comparison.
7. Stage the complete snapshot and verify it before any Release mutation. Upload to a draft, download it again, verify every APK and metadata file, then promote it as latest. A failed staging or uploaded-asset check must stop before promotion.
8. When a signature or protocol constant changes, update the Kotlin core, `rust/core-rs/src/port.rs`, and `cases.jsonl` together, re-pin `MangaYunSigningTest`, and run the `.github/scripts` suite. CI does not build the Rust port; `test_mangayun_signing_parity.py` is the only executed check over it.

## After publishing

1. Record the tag, commit, successful tag-triggered workflow run, and both APK asset names together. A `main` push or the `noymanga-preview-apk` artifact does not update the official repository.
2. Verify the stable `repo.json` and `index.min.json` URLs. They must contain exactly MangaYun and NoyManga with independently correct versions and APK URLs. Download both APKs and confirm package, version, and signer match the metadata; confirm both PNG icon URLs return valid PNGs.
3. Confirm the promotion points `releases/latest` at the complete snapshot. If live verification fails, restore the previous latest Release and preserve all published tags and history.
4. For an installed-device check, install the exact official APK from the verified Release and record the host’s displayed extension version. A preview APK may be debug-signed; uninstall it before installing the official release once.
5. For site regressions, identify which boundary failed (API signing/DTO, detail/chapter API, image host/Referer, or installed artifact). Preserve sanitized status, response body, request host and relevant headers; exclude cookies and account tokens.
6. After a repair, repeat build, staged/uploaded asset, live URL, and installed-version checks as applicable. Resolve only the behavior verified against the target release.

## Rollback and destructive changes

- Keep historical Releases and tags for updates and rollback. Do not prune old releases by a fixed global count across both extension families.
- Never force-push, move a published tag, or replace a published Release. Use a new version for corrections.
- Keep the previous known-good Release available until the new stable URLs verify; restore the previous latest pointer if promotion validation fails.
- Keep machine-local AI state ignored, but preserve reusable project contracts and release procedures in tracked `docs/`.
