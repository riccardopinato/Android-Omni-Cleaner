# Storage permission policy — MAXI STEP 4

Reviewed: 2026-12-25 (source-only, RC2 main `0e95fbf827d11eab4a064a66e7e50dc6cad156b2`)

## Product decision

Android Omni Cleaner uses two explicit capability lanes.

### Standard Cleaning

Standard Cleaning must remain useful without `MANAGE_EXTERNAL_STORAGE`.

Examples:
- Gallery Cleaner through MediaStore, including Android 14+ Selected Photos Access;
- EXIF Privacy through user-selected SAF trees;
- manual maintenance flows;
- scoped cleanup paths; this is not broad access to the shared Safe Trash payload.

The app must not ask for All files access at first launch merely to make these
scoped features work.

On Android 14+ Gallery Cleaner recognizes Selected Photos Access as a valid
partial capability via `READ_MEDIA_VISUAL_USER_SELECTED`. Partial access is
shown truthfully in the UI and the user can explicitly reopen the Android media
selection flow. It is never upgraded to "full access" in app state.

### Deep Cleaning

Deep Cleaning is the shared-storage filesystem analysis lane, limited to accessible paths:
- storage overview;
- empty/small folders;
- large files;
- duplicates;
- thumbnail/cache directories;
- accessible app-residue review.

On Android 11+ this lane may require `MANAGE_EXTERNAL_STORAGE` because its core
user-facing purpose is repeated on-device storage analysis across many directories.
The permission is requested only after the user explicitly chooses to enable Deep
Cleaning. The queued Bento scan rechecks access and primary storage availability before consuming a pending item. When denied or unmounted, the pending item is preserved and requires explicit resume; this is not evidence that an already-running scan survives permission revocation.

Google Play approval is **not assumed**. The declaration strategy maps Deep
Cleaning to the permitted **file management / maintenance** use: the app's core
purpose includes locating, reviewing and managing files/folders outside
app-specific storage (large files, duplicates and folder maintenance).

The permission is never justified by Gallery media access or user-selected EXIF
processing: Gallery uses MediaStore and EXIF uses SAF. Store readiness remains
blocked until the declaration is reviewed and accepted.

On Android 10 (API 29), a targetSdk 36 app uses scoped storage and the legacy read
permission must not be represented as equivalent to full-filesystem access. The
app therefore keeps Standard Cleaning available but does not claim a complete
Deep Cleaning scan.

On Android 9 and lower, legacy read + write storage permissions remain the platform
capability for the reconstructed donor behavior and are requested together, just-in-time.

## Destructive-flow rules

1. Scan results are snapshots, never permanent authorization to delete.
2. Selected files are revalidated immediately before mutation.
3. Duplicate deletion requires both the selected file and a surviving keeper to
   still match the recovered donor SHA-256 group.
4. Well-known top-level user folders such as DCIM, Download, Documents, Pictures,
   Music and Movies are never removed as empty-folder candidates.
5. Media use Android's system trash request.
6. Eligible non-media files may enter the hidden shared-storage Safe Trash only after revalidation. It is not private app storage, can survive uninstall, and does not by itself reclaim bytes.
7. Large non-media files have no permanent-delete fallback.
8. Thumbnail deletion requires size + modified time + SHA-256 to remain unchanged.
9. App residues remain review-only where package visibility makes uninstall state ambiguous.
10. Moving an item to Safe Trash or Android trash is **not** reported as bytes already freed.
    Only actual deletion may be counted as reclaimed bytes.

## RC2 — Play Console All files access draft (not submitted)

**Candidate scope.** Main reference above, `com.riccardopinato.omnicleaner`
`1.0.0-rc2` (15), target 36. Repeat on the exact signed release manifest;
approval, MediaStore/SAF device behavior and OEM behavior stay open.

**Candidate declaration text (review before submitting).** Omni Cleaner is an
on-device shared-file maintenance utility. When the user explicitly enables Deep
Cleaning, it inventories accessible shared folders to identify large files,
duplicate files across directories, and folder-maintenance candidates for user
review. MediaStore cannot provide this general inventory of non-media folders;
SAF grants access to selected files and subtrees and cannot select the primary
storage or Download root on Android 11+. This limits cross-directory inventory
and duplicate comparison outside the granted trees. It does not need broad
access for Gallery or for individually selected EXIF files. Denying broad access leaves Standard Cleaning available. Broad
access does not grant every path and is not authorization to delete. If this
cross-directory feature is not accepted by Play as core file maintenance, use
the scoped-only product path and omit the permission after separate approval.

| Capability / alternative | What RC2 source supports | Boundary |
| --- | --- | --- |
| MediaStore | Existing scoped Gallery/media lookup and system trash confirmation | Not a general inventory of arbitrary non-media folders or metadata paths. |
| SAF selected file / folder | Existing EXIF selection and named coverage scan for user-granted trees; read-only fallback when the provider will not persist write access | Per-URI/granted subtree; on Android 11+ root and Download root selection are restricted, and not all folders/providers can be persisted. Do not frame repeated grants as permission to scan across all folders. |
| All files access (Android 11+) | `StorageAccess` checks platform state and mounted primary storage. `StorageCapability` leaves Standard available when denied. Broad primary inventory adds accessible cross-folder file analysis. | Other apps’ private data and inaccessible roots stay out. Secondary/provider coverage is not assumed. No permission approval or full-device coverage claimed. |
| Android 10 / older | API 29 remains scoped; API <=28 uses the legacy read+write capability | Legacy flags are not a substitute for the API 30+ grant. |

**Video/evidence script (not performed).** On an isolated QA device, verify
package/version, grant state and test with synthetic duplicate non-media
documents in two accessible shared folders. Capture: (1) Standard entry with
grant denied; (2) actual MediaStore and SAF scoped alternatives; (3) user-tapped
disclosure and system grant; (4) read-only Deep review locating both synthetic
paths; (5) revoke and reopen the same flow, with no new broad scan and Standard
still accessible. Record Android/OEM/SHA and outcomes; stop at review, never
delete files for this recording. Additional read-only checks: excluded paths,
provider-denied grant and no live AdMob traffic in QA (demo IDs or ads disabled). Real deletion,
restore, FGS declaration and media permissions remain separate release checks.

## Current official policy basis

Android Developers — Manage all files on a storage device:
https://developer.android.com/training/data-storage/manage-all-files

Android Developers — Storage Access Framework documents and tree restrictions:
https://developer.android.com/training/data-storage/shared/documents-files

Google Play — All files access permission:
https://support.google.com/googleplay/android-developer/answer/10467955

Google Play classifies All files access as high-risk/sensitive. Its current
permitted-use table explicitly includes file management where the core purpose
is access, editing and management — including maintenance — of files/folders
outside app-specific storage. Approval is still review-based.

Play submission wording must therefore describe the real core functionality:
user-directed on-device storage/file management and maintenance, not a vague
"booster" claim.

If Play does not approve broad access, the architecture can ship a scoped-only
variant by disabling Deep Cleaning while retaining Standard Cleaning. The app
must never disguise a rejected/unapproved permission path.

This document records the product justification; it does not claim that Google
Play has approved the app.


## Policy re-check 2026-10-14

Current Google Play policy still treats `MANAGE_EXTERNAL_STORAGE` as a
high-risk/sensitive permission. The permission should be removed when broad
access is not necessary, and apps that retain it must submit the Play permission
declaration and pass review.

The current permitted-use guidance includes **file management** when the core
purpose is viewing, editing or managing — explicitly including maintenance — of
files/folders outside app-specific storage.

Omni Cleaner therefore keeps the permission isolated to the explicit Deep
Cleaning lane and keeps MediaStore/SAF-capable features scoped. This is a
policy-eligibility rationale, not an approval claim.

Official policy:
https://support.google.com/googleplay/android-developer/answer/10467955
