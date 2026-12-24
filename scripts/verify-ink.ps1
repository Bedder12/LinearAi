[CmdletBinding()]
param(
    [int]$ExpectedStrokeCount = 2
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$runId = [guid]::NewGuid().ToString()
$testClass = 'com.example.myapplication.VerifyInkTest'
$evidence = "build/verify-ink/$runId"
$dir = Join-Path $root $evidence
$result = [ordered]@{
    status = 'inconclusive'
    device = 'pixelApi35'
    expectedStrokeCount = $ExpectedStrokeCount
    tests = 0
    failed = 0
    skipped = 0
    evidence = $evidence
}
$exitCode = 2

Push-Location $root
try {
    $null = New-Item -ItemType Directory -Path $dir
    $gradleArgs = @(
        ':app:pixelApi35DebugAndroidTest', '--rerun', '--console=plain',
        '-Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader',
        "-Pandroid.testInstrumentationRunnerArguments.class=$testClass",
        "-Pandroid.testInstrumentationRunnerArguments.inkRunId=$runId",
        "-Pandroid.testInstrumentationRunnerArguments.inkExpectedStrokes=$ExpectedStrokeCount"
    )
    $started = [DateTime]::UtcNow
    $wrapper = if ([Environment]::OSVersion.Platform -eq 'Win32NT') { 'gradlew.bat' } else { 'gradlew' }
    # Gradle also writes warnings to stderr. Keep the console reserved for the JSON result.
    $ErrorActionPreference = 'Continue'
    & (Join-Path $root $wrapper) @gradleArgs > "$dir/gradle.log" 2>&1
    $result.gradleExit = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'

    $outputs = 'app/build/outputs'
    $reports = "$outputs/androidTest-results/managedDevice/debug/pixelApi35"
    $captures = "$outputs/managed_device_android_test_additional_output/debug/pixelApi35/ink-$runId"
    if (Test-Path -LiteralPath $captures) {
        Get-ChildItem -LiteralPath $captures -File | Copy-Item -Destination $dir
    }
    $xmlFiles = @(Get-ChildItem -LiteralPath $reports -Filter '*.xml' -File -ErrorAction SilentlyContinue |
        Where-Object { $_.LastWriteTimeUtc -ge $started })
    if ($xmlFiles.Count -ne 1) { throw 'Expected one fresh managed-device XML report. See gradle.log.' }
    Copy-Item -LiteralPath $xmlFiles[0].FullName -Destination "$dir/tests.xml"
    [xml]$xml = Get-Content -Raw -Encoding UTF8 -LiteralPath "$dir/tests.xml"
    $cases = $xml.SelectNodes("//testcase[@classname='$testClass']")
    $failures = $xml.SelectNodes("//testcase[@classname='$testClass']/*[self::failure or self::error]")
    $result.tests = $cases.Count
    $result.failed = $failures.Count
    $result.skipped = $xml.SelectNodes('//testcase/skipped').Count

    if ($result.failed -gt 0) {
        $result.reason = ($failures[0].InnerText.Trim() -split '\r?\n')[0]
        $result.status = 'fail'
        $exitCode = 1
    } else {
        if ($result.gradleExit -ne 0 -or $result.skipped -gt 0 -or $cases.Count -ne 2 -or
            $xml.SelectNodes('//testcase').Count -ne 2) {
            throw 'The focused instrumentation run was incomplete. See tests.xml and gradle.log.'
        }
        $measurements = Get-Content -Raw -Encoding UTF8 -LiteralPath "$dir/measurements.json" | ConvertFrom-Json
        if ($measurements.runId -ne $runId -or $measurements.api -ne 35 -or
            $measurements.restoredStrokeCount -ne $ExpectedStrokeCount) {
            throw 'Device evidence does not match this run.'
        }
        foreach ($name in 'blank', 'drawn', 'restored', 'workspace') {
            if ((Get-Item -LiteralPath "$dir/$name.png").Length -eq 0) { throw "Empty $name screenshot." }
        }
        $result.restoredStrokeCount = $measurements.restoredStrokeCount
        $result.revision = $measurements.revision
        $result.pendingRevisions = $measurements.pendingRevisions
        $result.status = 'pass'
        $exitCode = 0
    }
} catch {
    $result.reason = $_.Exception.Message
} finally {
    Pop-Location
}

try {
    $json = $result | ConvertTo-Json -Compress
    [System.IO.File]::WriteAllText("$dir/result.json", $json)
    Write-Output $json
} catch {
    $result.status = 'inconclusive'
    $result.reason = $_.Exception.Message
    $result | ConvertTo-Json -Compress
    exit 2
}
exit $exitCode
