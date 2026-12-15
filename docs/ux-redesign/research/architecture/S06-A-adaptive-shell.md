# S06-A — Available-width layout and safe drawing insets

**Scope:** Independent first implementation step for S06 (adaptive shell), based on S03 durable local workspace. S04 outage/conflict/recovery testing remains open and is *not* waived or marked complete.

## Implemented in this branch

- Apply Compose `safeDrawingPadding()` to the workspace root, including its loading/error state. The workspace content area is inside the system bars/cutouts, avoiding the S00 toolbar-overlap defect by design; device verification is still required.
- Classify width **after insets** per S01 and ADR-005: compact <600 dp; medium 600–839 dp; expanded 840–1199 dp; wide >=1200 dp.
- Allow the existing single-page rail only from expanded width and only when a minimum 560 dp canvas remains. In compact/medium widths, keep the drawing canvas primary without showing the current placeholder page sidebar. This does not add page navigation or change any document identity.
- Add JVM unit tests covering thresholds and canvas width constraints.

## Explicit non-goals

This is **not the whole S06**: no NavHost, Home/Library routes, back-stack/document-ID navigation, review panel, resize/rotation lifecycle test, TalkBack review or complete responsive toolbar. Those require subsequent S06 slices and device testing.

Does **not** touch Room schemas, outbox, FastAPI, request format, sync logic, or S04 recovery. Does not implement multi-page CRUD (S10), real page navigation (S08), partial-stroke erasing, or math checking.

## Verification needed

- Android CI: debug build, JVM tests and lint.
- Emulator/tablet: verify safe top inset on Android 15/16+, and the 600/840/1200 dp boundaries when possible; test phone, tablet, portrait/landscape, split-screen and software keyboard.
- Verify drawing on a saved document still produces the expected local Room revision and does not change it merely from resizing.
- Subsequent S06 step: choose and implement a stable document-keyed route owner and its recreation/back-stack tests before new destinations.
