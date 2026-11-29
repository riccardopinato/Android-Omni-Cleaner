# Android Omni Cleaner — seven-PR reconciliation

Date: 2026-11-29. Exact reference: `main@cfe49422984e9a399d4c2378e6d0f204c6bde563`. This is a source/code inventory, not production release certification.

| Historic PR | Source evidence against main | Action |
| --- | --- | --- |
| #39 R1 SQLite | Eight of nine changed file blobs identical to main (prepared update, instrumentation tests, workflow, benchmark, docs); ninth StorageInventoryRepository evolved with later background indexing while retaining `onIndexReconcile` callback | CLOSE AS SUPERSEDED without cherry-picking legacy repository code; physical matched device speedup still unverified |
| #49 Gallery video/accessibility QA | Main includes the identical `check-gallery-video-motion.py` blob; current screenshot script captures moving inline/fullscreen frame pairs and 200% Gallery, workflow uploads those images; main CI/visual gate passed on PR #77 | CLOSE AS SUPERSEDED, do not overwrite newer test scripts |
| #41 Unslop Clean eyebrow | `DesignComponents.kt` identical; both CleanHub/CleanScreen use nullable eyebrow; old Maestro taps bottom Clean tab while current app is a single Home, so old CI scripts must not be replayed | CLOSE AS SUPERSEDED without outdated navigation script |
| #76 Pop Fresh nine-color branch | Main contains a newer user-approved **Soft Pastel positional color system** and exact positional-palette tests. The older semantic/fixed Pop Fresh alternative would overwrite current approved aesthetics and routing | CLOSE AS SUPERSEDED, retain decision history; do not silently restore nine Pop Fresh feature-bound colors |
| #40 Quiet utility | Main still draws top decorative wave on secondary pages and filled Back CTA; useful narrow treatment adapted to current Home and source separately in a new review branch | CLOSE historical branch only after replacement PR exists; replacement stays Draft until screenshot + user aesthetic approval |
| #72 Evaluation APK | Contains release-workflow auto-trigger and version 15 / `1.0.1-rc1`; current main already version 15 / `1.0.0-rc2`. Historic PR explicitly prohibits merge. | CLOSE as stale evaluation-only code, **never merge** trigger/signing changes; current M6 must be separately authorized |
| #18 RC1 signing evidence | Main already has `RELEASE_EVIDENCE_RC1.md` with historical signer/artifact SHA evidence and explicit warning that it is not current-source; Step10 doc still wrongly describes signing as absent | Fix Step10 documentation in separate PR; close historic PR as superseded, not by replaying old RC1 source/version |

## Independence, no-replay guards
- Reconciliation uses **blob SHA** equality or inspected source semantics, not PR title or original outdated base mergeability.
- Main's Safe Trash M0–M5, SQLite, Gallery pixel evidence, current Color Bento palette and working navigation have precedence over pre-integration snapshots.
- No automatic product palette reversion, broad import of stale files, change of release keystore, APK generation or Store release.
- Every replacement branch must have its own exact-head PR CI and unresolved reviewer gates respected. Do not equate branch existence with source merged.
- Old PR closures preserve GitHub diff/history and explain precisely where the current functionality lives or why an experiment was superseded.

This audit record will be updated only if evidence after CI contradicts the classification.
