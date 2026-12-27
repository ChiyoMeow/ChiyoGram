"""Verify Gradle JUnit XML reports actually executed required test suites."""

from __future__ import annotations

import argparse
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Dict, List, Tuple


def parse_reports(report_dir: Path) -> Dict[str, Tuple[int, int, int, int]]:
    """Return suite_name -> (tests, skipped, failures, errors)."""
    if not report_dir.is_dir():
        raise FileNotFoundError(f"JUnit report directory does not exist: {report_dir}")

    suites: Dict[str, Tuple[int, int, int, int]] = {}
    for xml_file in sorted(report_dir.glob("TEST-*.xml")):
        root = ET.parse(xml_file).getroot()
        if root.tag != "testsuite":
            continue
        name = root.attrib.get("name", xml_file.stem)
        tests = int(root.attrib.get("tests", "0"))
        skipped = int(root.attrib.get("skipped", "0"))
        failures = int(root.attrib.get("failures", "0"))
        errors = int(root.attrib.get("errors", "0"))
        suites[name] = (tests, skipped, failures, errors)
    return suites


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report-dir", type=Path, required=True, help="Gradle JUnit XML report directory")
    parser.add_argument(
        "--require-suite",
        action="append",
        default=[],
        help="Fully-qualified test class name that must have executed with zero failures/skips",
    )
    parser.add_argument("--min-total", type=int, default=1, help="Minimum total executed tests across all suites")
    args = parser.parse_args()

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
    if total_executed < args.min_total:
        problems.append(f"Total executed tests ({total_executed}) < required minimum ({args.min_total})")
    if total_failures > 0 or total_errors > 0:
        problems.append(f"Found failing tests: failures={total_failures}, errors={total_errors}")

    for req in args.require_suite:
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
