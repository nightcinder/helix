"""Fails unless a Gradle lockfile exists and names at least one releaseRuntimeClasspath dependency.

`gradlew dependencies` exits 0 when a dependency does not resolve, and Gradle then writes no lockfile, so
the osv-scanner job would pass without having checked any Android dependency.

Run: python3 tools/check_gradle_lockfile.py app/gradle.lockfile
"""
import re
import sys

# group:artifact:version=configuration[,configuration...]
LOCKED = re.compile(r"^[^#\s:=]+:[^:=]+:[^=]+=(?:[^,]+,)*releaseRuntimeClasspath(?:,|$)")


def main(argv):
    if len(argv) != 2:
        print("usage: check_gradle_lockfile.py <gradle.lockfile>", file=sys.stderr)
        return 2
    path = argv[1]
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
