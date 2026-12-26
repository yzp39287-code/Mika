#!/usr/bin/env python3
"""Print lint errors from an Android lint XML report, one per line.

Used by GitHub Actions failure diagnostics so lint errors are visible as public
check-run annotations and in the job summary. Warnings are ignored.
"""
import sys
import xml.etree.ElementTree as ET


def main(argv):
    args = list(argv[1:])
    path = None
    limit = 200
    i = 0
    while i < len(args):
        if args[i] == "--limit" and i + 1 < len(args):
            limit = int(args[i + 1]); i += 2; continue
        if path is None:
            path = args[i]
        i += 1
    if path is None:
        print("usage: lint_failures.py <lint-results-debug.xml> [--limit N]", file=sys.stderr)
        return 2
    try:
        root = ET.parse(path).getroot()
    except Exception as e:  # noqa: BLE001 - diagnostic helper only
        print(f"cannot parse {path}: {e}", file=sys.stderr)
        return 1
    printed = 0
    for issue in root.iter("issue"):
        severity = (issue.attrib.get("severity") or "").lower()
        if severity not in ("error", "fatal"):
            continue
        message = " ".join((issue.attrib.get("message") or issue.attrib.get("id") or "lint error").split())
        message = message.replace("%", "%25")[:300]
        loc = issue.find("location")
        file = (loc.attrib.get("file") if loc is not None else None) or "?"
        if file.startswith("/"):
            file = file.lstrip("/")
        line = loc.attrib.get("line") if loc is not None else None
        where = f"{file}:{line}" if line else file
        issue_id = issue.attrib.get("id", "?")
        print(f"{where} [{issue_id}] {message}")
        printed += 1
        if printed >= limit:
            break
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
