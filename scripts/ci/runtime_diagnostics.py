"""Summarize one failed full pixelApi35 invocation without publishing raw inputs."""

import argparse
import json
import os
import re
import xml.etree.ElementTree as ET
from pathlib import Path

from verification import counts

OUTPUT = Path("build/verification/diagnostics/runtime-failure.json")
EXCEPTIONS = {
    "java.lang.AssertionError": "assertion_failure",
    "org.junit.ComparisonFailure": "assertion_failure",
    "android.database.sqlite.SQLiteException": "sqlite_exception",
    "android.database.sqlite.SQLiteDatabaseLockedException": "sqlite_exception",
    "android.database.sqlite.SQLiteConstraintException": "sqlite_exception",
    "android.database.SQLException": "database_exception",
    "java.lang.IllegalStateException": "unknown",
}
LOG_PREFIX = r"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}) +\d+ +\d+ "
EVENT = re.compile(
    LOG_PREFIX + r"[IE] TestRunner: "
    r"(started|finished|failed): (\w+)\(([\w.]+)\)$", re.MULTILINE
)
HEADER = re.compile(LOG_PREFIX + r"E TestRunner: (?:Caused by: )?([\w.]+)(?=:|$)", re.MULTILINE)
DEATH = re.compile(
    LOG_PREFIX + r"I ActivityManager: Process com\.example\.myapplication \(pid \d+\) has died:",
    re.MULTILINE,
)


def read(path, limit, *, tail=False):
    """Treat unavailable or oversized structured evidence as unknown."""
    try:
        if path.is_symlink() or not path.is_file():
            return None
        with path.open("rb") as stream:
            if tail and path.stat().st_size > limit:
                stream.seek(-limit, 2)
                stream.readline(limit)  # Discard a possible partial first line.
            data = stream.read(limit + 1)
        if len(data) <= limit:
            return data.decode("utf-8", errors="replace").replace("\r\n", "\n")
    except OSError:
        return None


def declared_cases():
    # Only emit identifiers independently present in this checkout's Android tests.
    root = Path("app/src/androidTest/java")
    names = set()
    for path in root.glob("com/example/myapplication/**/*Test.kt"):
        cls = ".".join(path.relative_to(root).with_suffix("").parts)
        source = read(path, 256 * 1024) or ""
        if (re.fullmatch(r"com\.example\.myapplication(?:\.[a-z]\w*)*\.[A-Z]\w*Test", cls, re.ASCII)
                and source.startswith(f"package {cls.rsplit('.', 1)[0]}\n")
                and re.search(rf"^class {path.stem}\b", source, re.MULTILINE)):
            for method in re.findall(r"^\s*@Test\s+fun (\w{1,160})\(\)", source, re.MULTILINE | re.ASCII):
                names.add(f"{cls}#{method}")
    return names


def exit_code(value):
    if value and re.fullmatch(r"[0-9]{1,3}", value) and int(value) <= 255:
        return int(value)


def metadata(key, pattern):
    value = os.getenv(key, "")
    return value if re.fullmatch(pattern, value) else None


def report_fields(folder, known, result):
    path = folder / "TEST-pixelApi35.xml"
    xml = read(path, 2 * 1024 * 1024)
    if xml is None:
        return "missing" if not path.exists() else "unavailable"
    try:
        if "<!DOCTYPE" in xml or "\x00" in xml:
            return "malformed"
        root = ET.fromstring(xml)
    except (ET.ParseError, ValueError, LookupError):
        return "malformed"
    if root.tag not in ("testsuite", "testsuites"):
        return "malformed"

    cases = list(root.iter("testcase"))
    totals = counts(root)
    result["recordedCases"] = len(cases)
    result["skippedCases"] = totals["skipped"]
    result["failedCases"] = 0
    seen = set()
    for case in cases:
        name = f"{case.get('classname')}#{case.get('name')}"
        result["lastRecordedCase"] = name if name in known else None
        seen.add(name)
        failures = case.findall("failure") + case.findall("error")
        if failures:
            result["failedCases"] += 1
            failure = failures[-1]
            result["lastFailedCase"] = result["lastRecordedCase"]
            # Exception headers only. Never copy a type, message or trace from XML.
            classes = re.findall(r"(?:\A|\nCaused by: )([\w.]+)(?=:|\n|$)", (failure.text or "").strip())
            classes.insert(0, failure.get("type"))
            result["exceptionClass"] = next((c for c in reversed(classes) if c in EXCEPTIONS), None)
    if known and seen <= known:
        result["missingCases"] = len(known - seen)
    elif seen - known:
        result["expectedCases"] = None
    if not cases:
        return "empty"
    if result["failedCases"] or totals["skipped"] or result["validationOutcome"] == "failure":
        return "failed"
    return "passed" if result["validationOutcome"] == "success" else "unknown"


def device_events(folder, known, result):
    latest = {}
    failed_name = exception = None
    death = False
    for name in sorted(known)[:128]:
        path = folder / f"logcat-{name.replace('#', '-')}.txt"
        log = read(path, 512 * 1024, tail=True) or ""
        for marker in EVENT.finditer(log):
            timestamp, event, method, cls = marker.groups()
            if f"{cls}#{method}" != name or timestamp <= latest.get(event, ""):
                continue
            latest[event] = timestamp
            if event == "failed":
                headers = HEADER.findall(log, marker.end())
                exception = next((c for _, c in reversed(headers) if c in EXCEPTIONS), None)
                failed_name = name
            else:
                result["lastStartedCase" if event == "started" else "lastFinishedCase"] = name
        if DEATH.search(log):
            death = True
    if failed_name and result["lastFailedCase"] in (None, failed_name):
        result["lastFailedCase"] = failed_name
        result["exceptionClass"] = result["exceptionClass"] or exception
    return death, bool(latest)


def categorize(result, log, death):
    if re.search(r"^(?:adb: )?error: device (?:'emulator-\d+' )?(?:offline|not found)$", log, re.MULTILINE):
        result["emulatorTransportStatus"] = "unavailable"
    if death or re.search(
        r"^(?:(?:INSTRUMENTATION_RESULT: shortMsg=|Instrumentation run failed due to )"
        r"Process (?:crashed|died)\.?|Test instrumentation process crashed)$", log, re.MULTILINE
    ):
        return "process_termination"
    if result["emulatorTransportStatus"] == "unavailable":
        return "emulator_transport"
    stream = re.search(
        r"^(?:Test run failed to complete\. )?Expected ([0-9]{1,6}) tests, received ([0-9]{1,6})$",
        log, re.MULTILINE,
    )
    if stream and int(stream[1]) > int(stream[2]):
        return "incomplete_instrumentation"
    if result["exceptionClass"]:
        return EXCEPTIONS[result["exceptionClass"]]
    if result["reportStatus"] in {"missing", "malformed", "empty"}:
        return result["reportStatus"] + "_report"
    return "unknown"


def collect(folder, console):
    outcome = "success|failure|cancelled|skipped"
    engine = read(folder / "test-result-exit-code.txt", 16)
    known = declared_cases()
    result = {
        "schemaVersion": 1,
        "workflowRunId": metadata("GITHUB_RUN_ID", r"[1-9][0-9]{0,19}"),
        "workflowRunAttempt": metadata("GITHUB_RUN_ATTEMPT", r"[1-9][0-9]{0,9}"),
        "testedCommit": metadata("GITHUB_SHA", "[0-9a-f]{40}"),
        "pullRequestHead": metadata("PR_HEAD", "[0-9a-f]{40}"),
        "device": "pixelApi35",
        "fullStepOutcome": metadata("FULL_OUTCOME", outcome),
        "validationOutcome": metadata("REPORT_OUTCOME", outcome),
        "gradleExitCode": exit_code(os.getenv("GRADLE_EXIT")),
        "instrumentationExitCode": exit_code(engine.strip() if engine else None),
        "expectedCases": len(known) or None, "missingCases": None,
        "recordedCases": None, "failedCases": None, "skippedCases": None,
        "lastRecordedCase": None, "lastFailedCase": None,
        "lastStartedCase": None, "lastFinishedCase": None,
        "exceptionClass": None, "emulatorTransportStatus": "unknown",
    }
    result["reportStatus"] = report_fields(folder, known, result)
    death, events = device_events(folder, known, result)
    log = read(console, 512 * 1024, tail=True) or ""
    result["terminationCategory"] = categorize(result, log, death)
    unavailable = [k for k, v in result.items() if v in (None, "unknown")]
    if not log:
        unavailable.append("gradleConsole")
    if not events:
        unavailable.append("testRunnerEvents")
    if result["terminationCategory"] != "process_termination":
        unavailable.append("processTermination")
    result["unavailableEvidence"] = unavailable
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reports", type=Path)
    parser.add_argument("console", type=Path)
    args = parser.parse_args()
    result = collect(args.reports, args.console)
    OUTPUT.parent.mkdir(parents=True)
    with OUTPUT.open("x", encoding="utf-8") as file:
        file.write(json.dumps(result, indent=2) + "\n")


if __name__ == "__main__":
    main()
