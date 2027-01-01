"""Tests for check_gradle_lockfile.py.

Run: python3 -m unittest -v tools/test_check_gradle_lockfile.py
"""
import contextlib
import io
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_gradle_lockfile  # noqa: E402

HEADER = "# This is a Gradle generated file for dependency locking.\n"


class CheckGradleLockfileTests(unittest.TestCase):
    def run_check(self, content):
        with tempfile.TemporaryDirectory() as directory:
            path = os.path.join(directory, "gradle.lockfile")
            if content is not None:
                with open(path, "w", encoding="utf-8") as handle:
                    handle.write(content)
            with contextlib.redirect_stdout(io.StringIO()):
                return check_gradle_lockfile.main(["check", path])

    def test_missing_file_fails(self):
        self.assertEqual(1, self.run_check(None))

    def test_empty_file_fails(self):
        self.assertEqual(1, self.run_check(""))

    def test_file_without_dependencies_fails(self):
        self.assertEqual(1, self.run_check(HEADER + "empty=releaseRuntimeClasspath\n"))

    def test_other_configuration_only_fails(self):
        self.assertEqual(1, self.run_check(HEADER + "com.example:lib:1.0=debugRuntimeClasspath\n"))

    def test_locked_release_dependency_passes(self):
        content = HEADER + "com.example:lib:1.0=releaseRuntimeClasspath\nempty=\n"
        self.assertEqual(0, self.run_check(content))


if __name__ == "__main__":
    unittest.main()
