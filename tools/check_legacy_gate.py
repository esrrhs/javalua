#!/usr/bin/env python3
"""Fail unless the legacy-module gate executed exactly four comparisons."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def check(path):
    suite = ET.parse(path).getroot()
    cases = suite.findall("testcase")
    if not suite.get("name", "").endswith(".LegacyModuleCompatibilityIT"):
        raise ValueError("wrong test suite")
    if len(cases) != 4 or int(suite.get("tests", "0")) != 4:
        raise ValueError(f"expected exactly 4 legacy module comparisons, got {len(cases)}")
    for attr in ("skipped", "failures", "errors"):
        if int(suite.get(attr, "0")) != 0:
            raise ValueError(f"nonzero {attr}")
    if any(c.find(tag) is not None for c in cases for tag in ("skipped", "failure", "error")):
        raise ValueError("skipped or unsuccessful test case")
    print("legacy module gate: 4 executed, 0 failures/errors/skips")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: check_legacy_gate.py <surefire XML>")
    try:
        check(Path(sys.argv[1]))
    except (OSError, ValueError, ET.ParseError) as exc:
        raise SystemExit(f"legacy module gate FAILED: {exc}") from exc
