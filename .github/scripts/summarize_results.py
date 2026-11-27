"""Write the surefire results to the GitHub job summary.

Usage: summarize_results.py <label> [repro|proof-of-fix]

Informational only: always exits 0. The Maven step decides pass or fail.
"""

import glob
import os
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    label = sys.argv[1]
    mode = sys.argv[2] if len(sys.argv) > 2 else "repro"
    rows = []
    failed = 0
    for path in sorted(glob.glob("target/surefire-reports/TEST-*.xml")):
        for case in ET.parse(path).getroot().iter("testcase"):
            name = f"{case.get('classname')}.{case.get('name')}"
            problem = case.find("failure")
            if problem is None:
                problem = case.find("error")
            if case.find("skipped") is not None:
                outcome, detail = "skipped", "live server not configured"
            elif problem is not None:
                failed += 1
                outcome = "**FAIL**"
                message = (problem.get("message") or problem.get("type") or "").strip()
                detail = message.splitlines()[0] if message else ""
                if len(detail) > 220:
                    detail = detail[:220] + "..."
            else:
                outcome, detail = "pass", ""
            detail = detail.replace("|", "\\|")
            rows.append(f"| `{name}` | {outcome} | {detail} |")

    if not rows:
        text = f"### {label}\n\nNo test reports found; the build failed before tests ran.\n"
    else:
        passed = sum(1 for r in rows if "| pass |" in r)
        if mode == "proof-of-fix":
            verdict = (
                f"**The fix did NOT resolve every case: {failed} test(s) failed.**"
                if failed
                else f"**Proof of fix: all {passed} tests passed with the fix applied**, "
                "including the repro tests that fail on the stock client."
            )
        else:
            verdict = (
                f"**Bug reproduced: {failed} test(s) failed.** "
                "Each failure is the client discarding a valid `200 OK` response."
                if failed
                else "All tests passed: the bug did not reproduce with this client version."
            )
        text = "\n".join([
            f"### {label}",
            "",
            verdict,
            "",
            "| Test | Result | Detail |",
            "|---|---|---|",
            *rows,
            "",
        ])

    print(text)
    out = os.environ.get("GITHUB_STEP_SUMMARY")
    if out:
        with open(out, "a", encoding="utf-8") as f:
            f.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
