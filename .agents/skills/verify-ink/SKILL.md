---
name: verify-ink
description: Verify Linear AI handwriting input, canvas bounds and Room persistence on the managed Pixel API 35 emulator. Use for repeatable Android ink regression checks and screenshot evidence.
---

# Verify Android ink

Run from the repository root in PowerShell with a Gradle-compatible JDK, Android SDK
(`ANDROID_HOME` or `local.properties`) and emulator acceleration. Use the existing
[Pixel 5 API 35 AOSP target](../../../app/build.gradle.kts). The
[entry point](../../../scripts/verify-ink.ps1) selects SwiftShader for this invocation.
Keep the test on the managed emulator. Never clear a user's app data or switch to a connected device.

On Windows with Windows PowerShell or PowerShell Core the script uses `gradlew.bat`.

```powershell
powershell.exe -NoProfile -File .\scripts\verify-ink.ps1
```

On Linux with PowerShell Core it uses `gradlew`.

```bash
chmod +x gradlew
pwsh -NoProfile -File scripts/verify-ink.ps1
```

The [runtime job](../../../.github/workflows/android-runtime.yml) preserves the full suite's
reports before running this check separately. See the [gate guide](../../../docs/development/VERIFICATION.md)
for SDK and KVM requirements. In `android-runtime-results`, check the full reports under
`verification/full/` and the focused artifacts under `verify-ink/<run-id>/`. The two
focused cases also run in the full suite. CI excludes the Gradle log.

Read the JSON on stdout and check `$LASTEXITCODE`. The `evidence` path points to a new
`build/verify-ink/<run-id>/` directory. Inspect `result.json`, `gradle.log`, `tests.xml`,
`measurements.json`, `workspace.png` (toolbar context) and the blank, drawn and restored
canvas PNGs. Some files may be absent on an incomplete run. Share only synthetic captures
and reviewed results. Keep the raw Gradle log local.

- **pass (0)** requires both focused tests and fresh device evidence.
- **fail (1)** means a test reported a failure. Compare the assertion with the screenshots and measurements.
- **inconclusive (2)** means the run or evidence is incomplete. Diagnose the log before retrying.

The [scenario](../../../app/src/androidTest/java/com/example/myapplication/VerifyInkTest.kt)
injects two horizontal touch strokes from 20% to 80% of the drawable canvas width, with
24 moves 16 ms apart. It draws at mid-height and 12 px below the canvas top. It closes the
Activity and disposable Room database, then reopens both without sync. IDs, encoded strokes,
revision 2 and ordered outbox revisions 1 and 2 must survive unchanged. When comparing
decoded Ink samples with the original queued points, allow 0.1 px and 1 ms for quantization.

In each rendered frame, at least 90% of the intended columns must contain ink for each line.
The detector counts pixels whose mean RGB value drops by at least 64 from the blank canvas.
Any such pixel beyond the paths' 8 px margin fails the check. Compare `outsideBounds` with
the saved and queued X coordinates to investigate an overshoot. The second test checks
that a missing line and one stray pixel each trigger a failure.

To test failure reporting, run the same command with `-ExpectedStrokeCount 3`. Expect a
**fail** for the restored count with both synthetic strokes still saved. Rerun normally afterward.

Report the exact command, device/API, counts, evidence paths and any observed anomalies.
These checks cover settled synthetic touch strokes and database reopen. They do not prove
physical stylus behavior, transient rendering during input, process-death recovery or live sync.
Do not claim the reported visual defect reproduced without matching runtime evidence.
