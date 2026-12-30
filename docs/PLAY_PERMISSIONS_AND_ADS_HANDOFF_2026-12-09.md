# Android Omni Cleaner — Play permissions and monetization declaration handoff

Source snapshot: `main@59bbe00dd50e03b589b3826d545c1cd5fb3d5aae` (9 December 2026).
**SOURCE REVIEW ONLY** — not a submitted Play Console declaration, permission approval, signing evidence or certified Data Safety answer.

For the RC2-specific All files declaration, evidence-video instructions and
SAF alternative matrix, use [Storage permission policy](../STORAGE_PERMISSION_POLICY.md).
This older SDK/monetization walkthrough is not a second declaration.

RC2 storage scope rechecked against `main@0e95fbf827d11eab4a064a66e7e50dc6cad156b2` (25 December 2026); the manifest and Gradle inputs are unchanged. See Storage permission policy for the queued-scan boundary; physical and Play checks remain open.

## 1. Effective source inputs (recheck merged release AAB)

| Evidence in inspected source | Intended functionality | Mandatory assessment before Play |
| --- | --- | --- |
| `MANAGE_EXTERNAL_STORAGE` | Optional Deep Cleaning analysis of accessible shared files/folders | Demonstrate core use, user-invoked opt-in and lack of practical SAF-only alternative; submit Google Play All files access declaration if this permission is retained. Otherwise remove from final build after evaluating functionality. |
| `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_VISUAL_USER_SELECTED` | Photo/video review, selected media | Verify system Photo Picker and Android 14+ partial-access flows; justify any retained broad photos/videos permission as required for core functionality and submit the applicable Play declaration. |
| `READ_EXTERNAL_STORAGE` maxSdk 32; `WRITE_EXTERNAL_STORAGE` maxSdk 29 | Historical Android storage behavior | Check merged manifest and legacy-device behavior; do not claim current broad access from legacy flags. |
| `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC` | `BentoScanService` declares `foregroundServiceType="dataSync"` | Verify whether long scanning truly qualifies for `dataSync`, user-initiated visible flow, notification, stop/cancel and duration restrictions. Produce Play FGS form and video for the final candidate. |
| `POST_NOTIFICATIONS` | Foreground/long-running operations | Verify just-in-time request, refusal handling and Android 13+ behavior. |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Ads/consent/purchases provider network | Map UMP/AdMob and Google Billing traffic into Data Safety; don't assert zero data collection based solely on local file scanning. |

**`QUERY_ALL_PACKAGES` is absent from the inspected main AndroidManifest.xml**. Verify merged manifests from libraries before answering the broad installed-apps questionnaire.
**No permission is considered Google-approved by this document.**

## 2. Ads and monetization behavior seen in source

Use Google demo ad units, verified test-device mode, or disable ads before any QA, including Play test tracks; never generate live ad impressions or clicks. Confirm production configuration separately without intentional live traffic.

- Gradle direct SDKs: Google Mobile Ads `play-services-ads:25.5.0`, UMP `4.0.0`, Play Billing `9.1.0`. Verify transitive SDKs on exact AAB.
- Debug uses Google test AdMob IDs. Release only enables Ads when all production IDs are injected; do not expose live IDs in repo.
- `ConsentManager` updates UMP consent on request and exposes the privacy-options requirement; test actual launcher behavior on every session and rejection/revocation.
- `AdManager` checks eligibility and Premium, and attempts interstitial **after** completed cleanup with policy threshold three actions and at least 180 seconds between displayed interstitials (see `AdRequestPolicy`). Confirm actual UX, natural pause, no unexpected or forced non-dismissible ads in real Play build.
- The AdMob SDK controls dismissal of a normal interstitial; don't claim the app can force users to watch unskippable ads in violation of Play policies.
- Test no-fill, offline, denial/revocation, restored Premium and subsequent ad requests/SDK initialization on a real tester device.
- `premium_unlock` requires Play purchase and refund/revoke validation: source package and SDK presence do not certify active catalog or entitlement.

## 3. App data and user-facing guarantees

- Core scanner reads local file names, paths, sizes, hashes, EXIF. The PDF requires verifying the actual data processing and deletion behavior, not promising generic "boosts."
- Safe Trash deliberately persists reversible copies in shared storage that can outlive uninstall; disclose remaining storage and users' deletion options honestly.
- Before a Store screenshot/policy claim, test preview-and-confirm delete, Gallery MediaStore Trash, SAF selection, Safe Trash restore vs permanent deletion and partial-photo permissions.
- Enforce no fake scan results, RAM/CPU optimization, antivirus, speed promises or coercive ads in final listing.

## 4. Owner/Play Console submission packet — unresolved

- [ ] Permanent upload signing certificate + exact eventual RC2 `1.0.0-rc2` versionCode 16 AAB SHA-256 (source reservation only, see Step 10); neither historical RC1 nor the signed ads-off QA code 15 establishes this release.
- [ ] Public HTTPS Privacy Policy naming legal developer, support email, and reachable in-app link; fields absent from Release Kit.
- [ ] Data Safety answers reflecting final Google Mobile Ads, UMP and Billing data collection and retention.
- [ ] All files permission declaration and accompanying video/proof if used.
- [ ] FGS declaration and requested video, service type reconciled.
- [ ] Ads, target audience, IARC, financial/health forms, contact, commercial pricing and product setup.
- [ ] Real-device Android test: Samsung and Redmi; denied permission, batch delete restore, premium restore/refund and Ads consent.
- [ ] Play Internal Testing install with the exact AAB, then owner decides review/production.

References: `app/src/main/AndroidManifest.xml`, `app/build.gradle.kts`, `monetization/AdManager.kt`, `ConsentManager.kt`, `AdRequestPolicy.kt`, `DATA_SAFETY.md`, `STEP10_STORE_RELEASE_CERTIFICATION.md`.
