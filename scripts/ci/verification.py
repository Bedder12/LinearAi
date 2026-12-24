"""Validate this run's JUnit XML or evaluate GitHub Actions dependency conclusions."""

import argparse
import json
import os
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

REQUIRED = ("android", "android-runtime", "backend", "postgres", "docker")
CONCLUSIONS = {"success": "passed", "failure": "failed", "cancelled": "cancelled", "skipped": "skipped"}


def metadata():
    return {
        "schemaVersion": 1,
        "workflowRunId": os.getenv("GITHUB_RUN_ID"),
        "workflowRunAttempt": os.getenv("GITHUB_RUN_ATTEMPT"),
        "testedCommit": os.getenv("GITHUB_SHA"),
    }


def publish(path, result, summary):
    data = json.dumps(result, indent=2)
    with path.open("x", encoding="utf-8") as file:
        file.write(data + "\n")
    print(data)
    if os.getenv("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as file:
            file.write(summary + "\n")
    return 0 if result["status"] == "passed" else 1


def counts(suite):
    cases = list(suite.iter("testcase"))
    return {
        "tests": len(cases),
        "failures": sum(case.find("failure") is not None for case in cases),
        "errors": sum(case.find("error") is not None for case in cases),
        "skipped": sum(
            case.find("skipped") is not None or case.get("status") in {"notrun", "disabled", "skipped"}
            for case in cases
        ),
    }


def junit(source, output):
    # A new directory keeps a previous run's evidence from being mixed into this one.
    output.mkdir(parents=True)
    reports = sorted(source.glob("*.xml"))
    totals = dict.fromkeys(("tests", "failures", "errors", "skipped"), 0)
    problems = []
    if not reports:
        problems.append("Missing JUnit XML")
    for path in reports:
        try:
            if not path.is_file() or path.is_symlink():
                raise ValueError("expected a regular file")
            shutil.copyfile(path, output / path.name)
            root = ET.parse(output / path.name).getroot()
            cases = list(root.iter("testcase"))
            if root.tag not in ("testsuite", "testsuites") or not cases:
                raise ValueError("no test cases in a JUnit suite")
            if sum(len(s.findall("testcase")) for s in root.iter("testsuite")) != len(cases):
                raise ValueError("test case outside a test suite")
            if any(not case.get("name", "").strip() for case in cases):
                raise ValueError("unnamed test case")
            for key, value in counts(root).items():
                totals[key] += value
            # pytest and the managed device can wrap suites. Never count parent totals twice.
            for suite in root.iter():
                if suite.tag in ("testsuite", "testsuites"):
                    for key, value in counts(suite).items():
                        if key in suite.attrib and int(suite.attrib[key]) != value:
                            raise ValueError(f"{key} disagrees with test cases")
        except (ET.ParseError, OSError, ValueError, LookupError) as exc:
            problems.append(f"{path.name}: {exc}")

    executed = totals["tests"] - totals["skipped"]
    if not executed:
        problems.append("No tests executed")
    failed = problems or totals["failures"] or totals["errors"] or totals["skipped"]
    status = "failed" if failed else "passed"
    result = {**metadata(), "status": status, **totals, "executed": executed, "problems": problems}
    summary = (
        f"## {output.name} JUnit validation — {status}\n\n"
        f"{executed} executed, {totals['failures']} failures, {totals['errors']} errors, "
        f"{totals['skipped']} skipped.\n"
    )
    if problems:
        summary += "\nIncomplete or inconsistent reports. See `results.json` for details.\n"
    return publish(output / "results.json", result, summary)


def gate():
    try:
        needs = json.loads(os.getenv("NEEDS", "{}"))
    except json.JSONDecodeError:
        needs = None
    checks = {}
    for job in REQUIRED:
        if isinstance(needs, dict) and job not in needs:
            checks[job] = "missing"
            continue
        dependency = needs.get(job) if isinstance(needs, dict) else None
        value = dependency.get("result") if isinstance(dependency, dict) else None
        checks[job] = CONCLUSIONS.get(value, "invalid") if isinstance(value, str) else "invalid"

    report = metadata()
    report["testedCommit"] = os.getenv("TESTED_COMMIT")
    report["pullRequestHead"] = os.getenv("PR_HEAD") or None
    report["checks"] = checks
    report["utilityTests"] = os.getenv("UTILITY_TESTS")
    report["cancelled"] = os.getenv("CANCELLED") == "true"
    passed = (
        all(value == "passed" for value in checks.values())
        and report["utilityTests"] == "success"
        and not report["cancelled"]
        and report["testedCommit"] == os.environ.get("GITHUB_SHA")
        and report["testedCommit"]
        and report["workflowRunId"]
        and report["workflowRunAttempt"]
        and (os.getenv("GITHUB_EVENT_NAME") != "pull_request" or report["pullRequestHead"])
    )
    report["status"] = "passed" if passed else "failed"
    summary = [
        f"## Verification Gate — {report['status']}", "",
        f"Run {report['workflowRunId']} · attempt {report['workflowRunAttempt']}  ",
        f"Tested `{report['testedCommit']}` · PR head `{report['pullRequestHead'] or 'n/a'}`  ",
        f"Utility tests — {report['utilityTests']} · cancelled — {report['cancelled']}", "",
        "| Required job | Result |", "|---|---|",
        *(f"| {name} | {value} |" for name, value in checks.items()),
    ]
    return publish(Path("verification.json"), report, "\n".join(summary))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    validate = commands.add_parser("junit")
    validate.add_argument("source", type=Path)
    validate.add_argument("output", type=Path)
    commands.add_parser("gate")
    args = parser.parse_args()
    return junit(args.source, args.output) if args.command == "junit" else gate()


if __name__ == "__main__":
    raise SystemExit(main())
