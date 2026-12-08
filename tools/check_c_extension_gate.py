#!/usr/bin/env python3
"""Fail if the dedicated real-extension gate was absent, partial, skipped or red."""
from pathlib import Path
import os
import sys
import xml.etree.ElementTree as ET


def check(path, expected=None):
    if expected is None:
        expected = int(os.environ.get("C_EXTENSION_EXPECTED", "380"))
    suite = ET.parse(path).getroot()
    cases = suite.findall("testcase")
    if not suite.get("name", "").endswith(".RealExtensionCompatibilityIT"):
        raise ValueError("wrong test suite")
    if len(cases) != expected or int(suite.get("tests", "0")) != expected:
        raise ValueError(f"expected exactly {expected} real module comparisons, got {len(cases)}")
    for attr in ("skipped", "failures", "errors"):
        if int(suite.get(attr, "0")) != 0:
            raise ValueError(f"nonzero {attr}")
    if any(c.find(tag) is not None for c in cases for tag in ("skipped", "failure", "error")):
        raise ValueError("skipped or unsuccessful test case")
    print(f"real C extension gate: {expected} executed, 0 failures/errors/skips")


if __name__ == "__main__":
    if len(sys.argv) not in (2, 3):
        raise SystemExit("usage: check_c_extension_gate.py <surefire XML> [expected]")
    expected = int(sys.argv[2]) if len(sys.argv) == 3 else None
    try:
        check(Path(sys.argv[1]), expected)
    except (OSError, ValueError, ET.ParseError) as exc:
        raise SystemExit(f"real C extension gate FAILED: {exc}") from exc
