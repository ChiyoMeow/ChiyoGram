"""Verify Gradle JUnit XML reports actually executed required test suites."""

from __future__ import annotations

import argparse
import re
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Dict, List, Optional, Tuple

REQUIRE_SUITE_RE = re.compile(r"--require-suite\s+([A-Za-z0-9_.$]+)")
MIN_TOTAL_RE = re.compile(r"--min-total\s+(\d+)")


def parse_workflow_expectations(workflow_path: Path) -> Tuple[List[str], Optional[int]]:
    """Extract required suites and --min-total from a CI workflow YAML without third-party YAML deps."""
    if not workflow_path.is_file():
        raise FileNotFoundError(f"CI workflow file does not exist: {workflow_path}")
    text = workflow_path.read_text(encoding="utf-8")
    suites = REQUIRE_SUITE_RE.findall(text)
    if not suites:
        raise ValueError(f"No --require-suite entries found in {workflow_path}")
    min_totals = [int(m) for m in MIN_TOTAL_RE.findall(text)]
    min_total = max(min_totals) if min_totals else None
    return suites, min_total


def _iter_testsuites(root: ET.Element):
    """Yield testsuite elements from either <testsuite> (JVM) or <testsuites> (Android instrumentation) XML."""
    if root.tag == "testsuite":
        yield root
    elif root.tag == "testsuites":
        for child in root.findall("testsuite"):
            yield child


def parse_reports(report_dir: Path) -> Dict[str, Tuple[int, int, int, int]]:
    """Return suite_name -> (tests, skipped, failures, errors)."""
    if not report_dir.is_dir():
        raise FileNotFoundError(f"JUnit report directory does not exist: {report_dir}")

    suites: Dict[str, Tuple[int, int, int, int]] = {}
    for xml_file in sorted(report_dir.glob("TEST-*.xml")):
        root = ET.parse(xml_file).getroot()
        for suite in _iter_testsuites(root):
            name = suite.attrib.get("name", xml_file.stem)
            tests = int(suite.attrib.get("tests", "0"))
            skipped = int(suite.attrib.get("skipped", "0"))
            failures = int(suite.attrib.get("failures", "0"))
            errors = int(suite.attrib.get("errors", "0"))
            if name in suites:
                prev = suites[name]
                suites[name] = (
                    prev[0] + tests,
                    prev[1] + skipped,
                    prev[2] + failures,
                    prev[3] + errors,
                )
            else:
                suites[name] = (tests, skipped, failures, errors)
    return suites


def run_self_test() -> int:
    import tempfile

    ci_yml = Path(__file__).resolve().parents[2] / ".github" / "workflows" / "ci.yml"
    suites, min_total = parse_workflow_expectations(ci_yml)
    assert len(suites) >= 74, f"Expected at least 74 CI suites, got {len(suites)}"
    assert min_total is not None and min_total >= 487, f"Expected --min-total >= 487, got {min_total}"
    assert "io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslatorFacadeTest" in suites

    # Verify parsing of both JVM <testsuite> and Android instrumentation <testsuites> XML formats.
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        (tmp_path / "TEST-jvm.xml").write_text(
            '<testsuite name="pkg.JvmSuite" tests="3" skipped="0" failures="0" errors="0" />',
            encoding="utf-8",
        )
        (tmp_path / "TEST-android-avd.xml").write_text(
            '<testsuites tests="9" failures="0" errors="0" skipped="0">'
            '<testsuite name="pkg.AndroidSuite" tests="9" skipped="0" failures="0" errors="0" />'
            '</testsuites>',
            encoding="utf-8",
        )
        parsed = parse_reports(tmp_path)
        assert parsed == {
            "pkg.JvmSuite": (3, 0, 0, 0),
            "pkg.AndroidSuite": (9, 0, 0, 0),
        }, f"Unexpected parsed suites: {parsed}"

    print(f"SELF_TEST_PASSED ({len(suites)} suites, min_total={min_total})")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true", help="Run built-in self-tests and exit")
    parser.add_argument("--report-dir", type=Path, help="Gradle JUnit XML report directory")
    parser.add_argument(
        "--require-suite",
        action="append",
        default=[],
        help="Fully-qualified test class name that must have executed with zero failures/skips",
    )
    parser.add_argument(
        "--from-ci-workflow",
        type=Path,
        default=None,
        help="Load --require-suite entries and --min-total threshold from the given CI workflow file",
    )
    parser.add_argument("--min-total", type=int, default=None, help="Minimum total executed tests across all suites")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if not args.report_dir:
        parser.error("--report-dir is required unless --self-test is set")

    required_suites = list(args.require_suite)
    min_total = args.min_total

    if args.from_ci_workflow:
        wf_suites, wf_min_total = parse_workflow_expectations(args.from_ci_workflow)
        for suite in wf_suites:
            if suite not in required_suites:
                required_suites.append(suite)
        if min_total is None and wf_min_total is not None:
            min_total = wf_min_total

    if min_total is None:
        min_total = 1

    suites = parse_reports(args.report_dir)
    if not suites:
        print(f"ERROR: No TEST-*.xml files found in {args.report_dir}")
        return 1

    total_executed = 0
    total_failures = 0
    total_errors = 0
    for name, (tests, skipped, failures, errors) in sorted(suites.items()):
        executed = tests - skipped
        total_executed += executed
        total_failures += failures
        total_errors += errors
        print(f"  {name}: tests={tests}, executed={executed}, skipped={skipped}, failures={failures}, errors={errors}")

    problems: List[str] = []
    if total_executed < min_total:
        problems.append(f"Total executed tests ({total_executed}) < required minimum ({min_total})")
    if total_failures > 0 or total_errors > 0:
        problems.append(f"Found failing tests: failures={total_failures}, errors={total_errors}")

    for req in required_suites:
        if req not in suites:
            problems.append(f"Required test suite did not produce an XML report: {req}")
            continue
        tests, skipped, failures, errors = suites[req]
        executed = tests - skipped
        if executed <= 0:
            problems.append(f"Required test suite executed 0 tests (tests={tests}, skipped={skipped}): {req}")
        if skipped > 0:
            problems.append(f"Required test suite has {skipped} skipped test(s): {req}")
        if failures > 0 or errors > 0:
            problems.append(f"Required test suite failed (failures={failures}, errors={errors}): {req}")

    if problems:
        print("JUnit report verification FAILED:")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(f"JUnit report verification PASSED: {len(suites)} suite(s), {total_executed} executed test(s).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
