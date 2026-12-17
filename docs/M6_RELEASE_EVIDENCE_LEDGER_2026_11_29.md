# M6 — Exact-release readiness and evidence ledger (29 November 2026)

Status: **IN PROGRESS / NOT CERTIFIED**. This document tracks the active Color Bento development line, not historic RC1. It is not approval for publication or a signed-artifact claim.

## Immutable reconciliation
- Factory baseline: `faefbd1df4408835d687340f24cce49dedb252a8`; CURRENT.yaml -> Master 27 / Golden Index 31 / Registry 2.
- Source main as observed: `f93708b2c4e7914c5da36e5d4b196a509619b13c`; post-merge Android CI run [46287681070](https://github.com/riccardopinato/Android-Omni-Cleaner/actions/runs/46287681070) PASS.
- PR #87 merged in that exact source; docs-only CI optimization does **not** substitute release QA.
- PR #85 head `fe0eff764fea9b9d34182a0f2132ecbeb7b8ccf5` remains Draft and explicitly subject to owner aesthetic acceptance. Exact-head Android CI, OpenSpec, synthetic API, functional and visual checks PASS; visual artifact `omni-design-screenshots-fe0eff764fea9b9d34182a0f2132ecbeb7b8ccf5` at [run 46276881539](https://github.com/riccardopinato/Android-Omni-Cleaner/actions/runs/46276881539). These do not imply owner acceptance or transfer to current main.
- Current source identity according to ROADMAP.md: `com.riccardopinato.omnicleaner`, `1.0.0-rc2`, versionCode `15`. Confirm from final artifact.
- Historical signed RC1 `1.0.0-rc1` / 14 is **not** interchangeable. Its historical upload-signing cert fingerprint was `270B2B2378DB5A7C2615FA775AD716377B91D7AFA826D14CD7258635DDAECDF1`, requiring independent revalidation against the current keystore, APK, AAB and Play upload identity.

## Release convergence and blockers
1. [ ] **Aesthetic gate:** compare real screenshots of #85 light/dark, 360dp and large text against approved Home. Owner explicitly approves or requests changes. Keep PR in Draft and out of main until decision.
2. [ ] **Freeze:** after approved visual merge (if any), pin single final source SHA; avoid changing code afterward except release blockers and rerun checks after changes.
3. [ ] **Signing backups:** confirm two secure recoverable keystore backups; never transfer private keys/passwords to repo or chat. Confirm GitHub Secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` and variable `OMNI_EXPECTED_CERT_SHA256` without exposing values.
4. [ ] **Monetization configuration:** if production ads enabled, verify GitHub Secrets `OMNI_ADMOB_APP_ID`, `OMNI_ADMOB_BANNER_ID`, `OMNI_ADMOB_INTERSTITIAL_ID`; verify UMP, `app-ads.txt`, and Play product `premium_unlock`. Missing settings are BLOCKED, never replaced with fake IDs.
5. [ ] **Signed release run:** explicitly dispatch `.github/workflows/release-candidate.yml` on frozen source. Record its full source SHA, run ID, `RELEASE_IDENTITY.txt`, `SHA256SUMS.txt`, APK/AAB fingerprints, version and package. Never reuse historical release artifact or debug APK.
6. [ ] **Physical Android acceptance on exact APK:** Standard/Deep Cleaning, permissions/all-files access, large-file and duplicate review, keeper preservation, Safe Trash restore and permanent purge, MediaStore trash confirmation, Gallery original aspect/video preview, SAF/EXIF export, partial media permission, process death, restart, installation and in-place update with no data loss. Record OEM/API, signed artifact digest, before/after checks and outcomes.
7. [ ] **Google Play Internal Testing:** upload the same signed AAB; record Play evidence and signing identity; test purchase / pending / cancellation / restore / refund / ad suppression and consent on Play-installed version, not sideload debug.
8. [ ] **Play policy & listing:** validate `MANAGE_EXTERNAL_STORAGE` declaration, exact-artifact Data Safety, privacy-policy URL, SDK disclosures, contact details, ratings, screenshots, and store listing before any production rollout.

## Evidence semantics
- **PASS** only when source or artifact and observed verification are linked.
- **NOT VERIFIED** for checks not executed.
- **BLOCKED** for missing prerequisite or unavailable physical/provider access.
- **FAIL** for an executed unsuccessful test.
- CI green and emulator visuals cannot substitute for physical data-safety, signing or Play provider tests.
- Final verdict remains **M6 BLOCKED / STORE NOT READY** until all gates above are evidenced. No automatic Store submission.

References: [ROADMAP.md](../ROADMAP.md), [STEP10_STORE_RELEASE_CERTIFICATION.md](../STEP10_STORE_RELEASE_CERTIFICATION.md), [RELEASE_EVIDENCE_RC1.md](../RELEASE_EVIDENCE_RC1.md), [PR #85](https://github.com/riccardopinato/Android-Omni-Cleaner/pull/85), [PR #87](https://github.com/riccardopinato/Android-Omni-Cleaner/pull/87).
