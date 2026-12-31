# MAXI STEP 10 — Store & Release Certification

Status: **HISTORICAL RC1 SIGNED EVIDENCE VERIFIED / CURRENT RC2 RELEASE NOT CERTIFIED**

Proposed current source reservation (source only): `1.0.0-rc2` / versionCode 16, based on `main@74bf8aa450779d790675f579da3f5fb6548423df`. This is not a signed, frozen or uploaded candidate.

The historical M6 ads-off QA APK code 15 was signed and emitted on `f8e404940e2e9f7ac9bb271d9cc487d8df7ec8f1` in [run 46298588156](https://github.com/riccardopinato/Android-Omni-Cleaner/actions/runs/46298588156). The successful identity/signature check and upload logs record APK artifact 15325087114 (4,181,223 bytes) and identity report 15325780156; artifacts are no longer listed, and the historical QA APK is not current-source or commercial evidence. The companion production release run 46298588083 failed before build on production monetization configuration. Code 15 is the documented signed QA floor, not proof of Play distribution. Confirm the maximum previously distributed/reserved version and live Console state before any new signing or upload; any higher discovered code requires a new reservation. The existing permanent signing identity, privacy/provider gates and physical M6 checks remain mandatory. Do not trigger a signed-artifact workflow in the public repository for private Internal delivery; use a separately authorized qualified private path.
The historical signed RC1 was `1.0.0-rc1` / versionCode 14, from source
`a753baa8ad0b647be747050ac7e2f6d1fde85465`. That artifact is **not**
a build of current `main`, and does not establish RC2 signing, upgrade,
physical storage safety or Store readiness. Preserve the historical record in
`RELEASE_EVIDENCE_RC1.md`; do not recreate artifacts from a stale release PR.

This step converts a source-complete app into an artifact-bound, production
identity that can be tested through Google Play and eventually declared Store
Ready.

## Source-side work implemented

### AAB build gate

The full Android CI lane now compiles:
- debug APK;
- androidTest APK;
- release APK;
- release AAB.

This proves source/build compatibility only. The ordinary CI release artifact may
remain unsigned and is not a Store artifact.

### Persistent production signing lane

Manual workflow:
`.github/workflows/release-candidate.yml`

The workflow is fail-closed and requires:

GitHub Secrets:
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

GitHub Actions variable:
- `OMNI_EXPECTED_CERT_SHA256`

When production advertising is required it also requires:

GitHub Secrets:
- `OMNI_ADMOB_APP_ID`
- `OMNI_ADMOB_BANNER_ID`
- `OMNI_ADMOB_INTERSTITIAL_ID`

The workflow:
1. refuses to run without persistent signing identity;
2. restores the keystore only in the runner temp directory;
3. runs locale parity, release lint, JVM tests and androidTest compilation;
4. builds release APK + AAB;
5. verifies both APK and AAB signers;
6. compares both certificate SHA-256 fingerprints with the expected pinned fingerprint;
7. generates artifact SHA-256;
8. uploads signed APK, AAB and release-identity evidence;
9. removes the temporary keystore.

No debug-signing fallback exists.

## RC1 source-freeze hardening

- production version identity moved off the recovery line;
- Performance Lab remains available in debug builds but is hidden and hard-blocked in release builds;
- AdMob load diagnostics are debug-only;
- targetSdk 36 satisfies the Google Play target-API requirement in force for new apps after 31 August 2026;
- release scope is frozen: only blocker/regression/policy/signing/provider fixes are accepted before v1.0.

## One-time user action gate — production key

For any new signed release candidate (RC2 or later), separately from the historical RC1:

1. reuse the existing permanent release/upload signing identity; never generate a replacement key silently;
2. verify at least two secure backups and their recoverability;
3. store alias/passwords in a password manager;
4. extract the public certificate SHA-256 fingerprint;
5. create the four GitHub Secrets above;
6. create repository variable `OMNI_EXPECTED_CERT_SHA256`;
7. run **Android Release Candidate** manually;
8. retain source SHA, workflow run, certificate SHA-256 and artifact SHA-256.

Do not send the keystore or its passwords through chat.

## Google Play gate

Required outside source control:
- create the Play app for `com.riccardopinato.omnicleaner`;
- configure Play App Signing/upload key strategy;
- upload the exact signed AAB to Internal Testing;
- activate `premium_unlock`;
- add license testers;
- install from Play, not sideload, for Billing evidence;
- verify purchase, cancel, pending, acknowledgement, already-owned, restore after reinstall and revocation/refund;
- retain screenshots/logical evidence bound to the exact artifact.

## AdMob / UMP gate

Required outside source control:
- real AdMob app;
- banner + interstitial IDs;
- UMP Privacy & messaging configuration;
- developer website;
- published privacy policy;
- real app-ads.txt line;
- AdMob verification;
- physical banner/interstitial placement check;
- Premium verified to generate zero ad requests.

No production identifiers are fabricated in source.

## Physical capability gate

Must be executed on the exact release candidate:
- storage scan;
- All files access/Deep Cleaning disclosure and health;
- file picker / SAF export;
- Gallery / MediaStore trash;
- Safe Trash restore + permanent delete;
- Android partial-media access where applicable;
- performance Step 9.7 evidence;
- install/update-in-place with the same signing identity.

## Store declarations

Before final verdict:
- final Privacy Policy public URL;
- final developer/legal name and contact email;
- Data Safety reconciled against exact production SDK/configuration;
- MANAGE_EXTERNAL_STORAGE declaration justified against actual product behavior;
- screenshots/listing;
- content rating / audience selections;
- app-ads.txt verified where ads are enabled.

## Verdict rules

`CERTIFIED` only when:
- exact source SHA known;
- exact signed AAB/APK hashes known;
- production certificate fingerprint verified;
- full CI green;
- physical device evidence complete;
- Play Internal Testing evidence complete;
- Billing/provider checks complete;
- Store declarations complete.

`BLOCKED` when a current-source signed artifact, external provider evidence,
physical-device acceptance or Store declarations are missing. Historical signing
evidence does **not** substitute for validation of the current application.

Current verdict: **BLOCKED — historical RC1 signing evidence is recorded, but
there is no evidence here of a signed current-source RC2 APK/AAB, exact-artifact
physical/OEM storage tests, Play Internal Testing, Billing, production Ads/UMP
or completed Store declarations.** PR #72 was an evaluation-only workflow
trigger and must **not** be merged into `main`.
