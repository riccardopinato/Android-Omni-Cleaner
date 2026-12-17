# Omni Cleaner — Quiet Utility detail-screen reconciliation (29 November 2026)

Status: **SOURCE_IMPLEMENTED / CI_PENDING / USER_VISUAL_ACCEPTANCE_REQUIRED**.
Supersedes historical UI experiment [PR #40](https://github.com/riccardopinato/Android-Omni-Cleaner/pull/40); target integration source baseline `main@cfe49422984e9a399d4c2378e6d0f204c6bde563`.

## Authoritative product/design scope

- Existing app Product Bible, main's Soft Pastel Color Bento and home illustrations take precedence. No replacement palette, UI kit, icons or third-party assets.
- User-curated Design-App [Omni dossier](https://github.com/riccardopinato/Design-App/blob/main/PER_APP/omni-cleaner.md) and DCL-002 / DCL-004 / DCL-007 require simpler dedicated-tool hierarchy, original-aspect media and clear secondary navigation.
- This is NOT a new five-mockup interactive approval cycle: it recovers two already proposed, narrow changes from an open historical PR, preserving its **not aesthetically approved** status until new user review.
- Do not merge this PR solely because source CI is green.

## Source changes (scoped)

1. `OmniPremiumWaveBackground(showBottomWave = false)` on feature pages draws only a restrained neutral/dark gradient. On the approved Home (`showBottomWave = true`), its decorative top/bottom paths and palette are unchanged. Existing drawWithCache remains.
2. `OmniDetailFrame` Back control is the existing first-party `OmniTextButton`, 48dp tall and still tagged `omni_home_back` for UI tests. It remains a navigation affordance; the screen's scan/review CTA keeps primary emphasis.

## Explicit non-changes

No edits to source palette/tile definitions, Gallery data, pixels/video rendering, Safe Trash, MediaStore, scan/cancellation, permissions, SQL, database, billing, ads, signing or Android package version.

## Evidence required before merge

- Exact-source Android CI unit/lint and build, Compose navigation acceptance, visual screenshots for Home and dedicated pages light/dark, 360dp and large text.
- Manual owner review of before/after screenshots or working preview: confirm a quieter page surface and Back hierarchy without loss of brand or contrast.
- Existing `main` M0–M5 Safe Operations gates must remain PASS. Passing emulators does not imply physical OEM acceptance or a release APK.

No automatic APK, merge or store release is authorized by this source-only candidate.

## Cycle 09B exact-source reconciliation

- Composed with `main@f9d5773fa46e71ec60aea154772720fc6631250a` (#100 queue recovery), without changing Color Bento, media, storage, ads or signing behavior.
- Historical #85's light Back text was 3.51:1 against the sampled detail gradient at 14sp. Only this label now uses the existing theme's `onPrimaryContainer`; contrast is checked using the fresh screenshots, not asserted from tokens alone.
- The existing visual workflow captures the dedicated Review Center at 360dp/150%, both themes, and taps its actual Back button to return to Home. Review these in addition to the normal light/dark images. Approval remains a separate owner decision.
