"""Fails unless a Gradle lockfile exists and names at least one releaseRuntimeClasspath dependency.

`gradlew dependencies` exits 0 when a dependency does not resolve, and Gradle then writes no lockfile, so
osv-scanner would pass without having checked any Android dependency.

With the osv-scanner output as a second argument it also fails unless the scanner reports that lockfile as
scanned.

With --resolved and the `gradlew dependencies` output it fails when that output marks a dependency FAILED,
so a lockfile that holds only part of the tree cannot pass.

With --graph and the folder of the generated dependency graph it fails when no file there names a Maven
package, so an empty graph is not submitted as if it were the app's.

Run: python3 tools/check_gradle_lockfile.py app/gradle.lockfile [osv-scan.log]
     python3 tools/check_gradle_lockfile.py --graph dependency-graph-reports
     python3 tools/check_gradle_lockfile.py --resolved dependencies.txt
"""
import glob
import os
import re
import sys

# group:artifact:version=configuration[,configuration...]
LOCKED = re.compile(r"^[^#\s:=]+:[^:=]+:[^=]+=(?:[^,]+,)*releaseRuntimeClasspath(?:,|$)")


def check_scanned(path, log_path):
    # "Scanned /abs/app/gradle.lockfile file and found 270 packages"
    scanned = re.compile(rf"Scanned (?:.*/)?{re.escape(path)} file and found [1-9]\d* package")
    with open(log_path, encoding="utf-8", errors="replace") as handle:
        if any(scanned.search(line) for line in handle):
            return 0
    print(f"::error::osv-scanner did not report {path} as scanned")
    return 1


def check_resolved(report_path):
    with open(report_path, encoding="utf-8", errors="replace") as handle:
        failed = [line.rstrip() for line in handle if line.rstrip().endswith(" FAILED")]
    if not failed:
        return 0
    print("\n".join(failed))
    print("::error::Gradle did not resolve every release dependency: not all of them would be scanned")
    return 1


def check_graph(folder):
    for path in glob.glob(os.path.join(folder, "*.json")):
        with open(path, encoding="utf-8", errors="replace") as handle:
            if "pkg:maven/" in handle.read():
                return 0
    print(f"::error::No Maven package in a dependency graph under {folder}: nothing to submit")
    return 1


def main(argv):
    if len(argv) == 3 and argv[1] == "--graph":
        return check_graph(argv[2])
    if len(argv) == 3 and argv[1] == "--resolved":
        return check_resolved(argv[2])
    if len(argv) not in (2, 3):
        print("usage: check_gradle_lockfile.py <gradle.lockfile> [osv-scan.log]", file=sys.stderr)
        return 2
    path = argv[1]
    if len(argv) == 3:
        return check_scanned(path, argv[2])
    try:
        with open(path, encoding="utf-8") as handle:
            locked = sum(1 for line in handle if LOCKED.match(line.strip()))
    except OSError as error:
        print(f"::error::No Gradle lockfile at {path} ({error.strerror}): no Android dependency would be scanned")
        return 1
    if not locked:
        print(f"::error::{path} locks no releaseRuntimeClasspath dependency: no Android dependency would be scanned")
        return 1
    print(f"{path}: {locked} releaseRuntimeClasspath dependencies")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
