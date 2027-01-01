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

    def run_scan_check(self, log):
        with tempfile.TemporaryDirectory() as directory:
            log_path = os.path.join(directory, "osv-scan.log")
            with open(log_path, "w", encoding="utf-8") as handle:
                handle.write(log)
            with contextlib.redirect_stdout(io.StringIO()):
                return check_gradle_lockfile.main(["check", "app/gradle.lockfile", log_path])

    def test_scanned_lockfile_passes(self):
        log = "Scanned /work/app/gradle.lockfile file and found 270 packages\n"
        self.assertEqual(0, self.run_scan_check(log))

    def test_scan_without_the_lockfile_fails(self):
        log = "Scanned /work/tsnet/go.mod file and found 48 packages\n"
        self.assertEqual(1, self.run_scan_check(log))

    def test_scan_with_no_packages_in_the_lockfile_fails(self):
        log = "Scanned /work/app/gradle.lockfile file and found 0 packages\n"
        self.assertEqual(1, self.run_scan_check(log))

    def run_resolved_check(self, report):
        with tempfile.TemporaryDirectory() as directory:
            report_path = os.path.join(directory, "dependencies.txt")
            with open(report_path, "w", encoding="utf-8") as handle:
                handle.write(report)
            with contextlib.redirect_stdout(io.StringIO()):
                return check_gradle_lockfile.main(["check", "--resolved", report_path])

    def test_resolved_tree_passes(self):
        report = "+--- com.example:lib:1.0\nBUILD SUCCESSFUL in 5s\n"
        self.assertEqual(0, self.run_resolved_check(report))

    def test_unresolved_dependency_fails(self):
        report = "+--- com.example:lib:1.0\n|    \\--- com.example:gone:2.0 FAILED\nBUILD SUCCESSFUL in 5s\n"
        self.assertEqual(1, self.run_resolved_check(report))


    def run_graph_check(self, content):
        with tempfile.TemporaryDirectory() as directory:
            if content is not None:
                with open(os.path.join(directory, "graph.json"), "w", encoding="utf-8") as handle:
                    handle.write(content)
            with contextlib.redirect_stdout(io.StringIO()):
                return check_gradle_lockfile.main(["check", "--graph", directory])

    def test_graph_with_a_maven_package_passes(self):
        graph = '{"manifests":{"a":{"resolved":{"x":{"package_url":"pkg:maven/com.example/lib@1.0"}}}}}'
        self.assertEqual(0, self.run_graph_check(graph))

    def test_empty_or_missing_graph_fails(self):
        self.assertEqual(1, self.run_graph_check('{"manifests":{}}'))
        self.assertEqual(1, self.run_graph_check(None))


if __name__ == "__main__":
    unittest.main()
