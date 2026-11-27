"""Compare surefire results with the failures the README documents.

Usage: check_results.py <label> <comma-separated expected failing tests>

Writes a results table to the GitHub job summary and exits non-zero if any
test's outcome differs from what is expected.
"""

import glob
import os
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    label = sys.argv[1]
    expected = {t.strip() for t in sys.argv[2].split(",") if t.strip()}

    results = {}
    for path in sorted(glob.glob("target/surefire-reports/TEST-*.xml")):
        for case in ET.parse(path).getroot().iter("testcase"):
            name = f"{case.get('classname')}.{case.get('name')}"
            if case.find("skipped") is not None:
                results[name] = "skipped"
            elif case.find("failure") is not None or case.find("error") is not None:
                results[name] = "fail"
            else:
                results[name] = "pass"

    if not results:
        print("No surefire reports found; the build probably failed before tests ran.")
        return 1

    problems = []
    rows = []
    for name, outcome in sorted(results.items()):
        if outcome == "skipped":
            want = "skipped"
        else:
            want = "fail" if name in expected else "pass"
        ok = outcome == want
        if not ok:
            problems.append(f"{name}: expected {want}, got {outcome}")
        rows.append(f"| `{name}` | {outcome} | {want} | {'yes' if ok else '**NO**'} |")
    for name in sorted(expected - results.keys()):
        problems.append(f"{name}: expected fail, but the test did not run")

    summary = [
        f"### {label}",
        "",
        "A `fail` on an expected-failure test is the bug reproducing.",
        "",
        "| Test | Result | Expected | Matches |",
        "|---|---|---|---|",
        *rows,
        "",
    ]
    if problems:
        summary += ["**Results differ from the README:**", ""]
        summary += [f"- {p}" for p in problems]
    else:
        summary.append("Results match the README.")
    text = "\n".join(summary) + "\n"

    print(text)
    out = os.environ.get("GITHUB_STEP_SUMMARY")
    if out:
        with open(out, "a", encoding="utf-8") as f:
            f.write(text)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
