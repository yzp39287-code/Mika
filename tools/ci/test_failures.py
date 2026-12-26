#!/usr/bin/env python3
"""Print failed JUnit test cases from test-results XML, one per line.

Used by GitHub Actions failure diagnostics so failed test names and the first
failure message are emitted as public check-run annotations (no extra deps).
"""
import glob
import sys
import xml.etree.ElementTree as ET


def main(argv):
    patterns = argv[1:] or ["app/build/test-results/testDebugUnitTest/*.xml"]
    for pattern in patterns:
        for path in sorted(glob.glob(pattern)):
            try:
                root = ET.parse(path).getroot()
            except Exception:
                continue
            for case in root.iter("testcase"):
                failures = list(case.findall("failure")) + list(case.findall("error"))
                for failure in failures:
                    lines = (failure.attrib.get("message") or failure.text or "").strip().splitlines()
                    message = (lines[0] if lines else "failed").replace("%", "%25")
                    # GitHub annotations are line-oriented; keep each one short.
                    message = " ".join(message.split())[:300]
                    cls = case.attrib.get("classname", "?")
                    name = case.attrib.get("name", "?")
                    print(f"{cls}.{name}: {message}")


if __name__ == "__main__":
    main(sys.argv)
