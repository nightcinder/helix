"""Guards the CI log of a failed unit test, when MobSF records an inventory, and that every security scan runs.

Run: python3 -m unittest -v tools/test_ci_workflow.py
"""
import os
import re
import unittest

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
ROOT_BUILD = os.path.join(ROOT, "build.gradle.kts")
# Modules of the root build that have, or may get, unit tests.
MODULE_BUILDS = ("app", "media-plezy/native/libass", "media-plezy/native/plezy_native")


def kotlin_code(path):
    """A Gradle script without its comments."""
    with open(path, encoding="utf-8") as handle:
        lines = [line for line in handle.read().splitlines() if not line.lstrip().startswith("//")]
    return re.sub(r"(?s)/\*.*?\*/", "", "\n".join(lines))


class CiWorkflowTests(unittest.TestCase):
    def test_failed_unit_tests_print_message_and_stack_trace(self):
        why = "CI keeps no test report, so a failure the log leaves out cannot be explained"
        block = re.search(
            r"(?ms)^subprojects \{\n    tasks\.withType<Test>\(\)\.configureEach \{\n(.*?)^\}",
            kotlin_code(ROOT_BUILD),
        )
        self.assertIsNotNone(block, why)
        self.assertIn("exceptionFormat = TestExceptionFormat.FULL", block.group(1), why)
        # Gradle's FULL format leaves out suppressed exceptions, so a listener prints those.
        self.assertIn("addTestListener(", block.group(1), why)
        self.assertIn('filter { "Suppressed:" in it }', block.group(1), why)
        self.assertIn("logger.lifecycle(", block.group(1), why)

    def test_no_module_overrides_the_test_log(self):
        for module in MODULE_BUILDS:
            path = os.path.join(ROOT, module, "build.gradle.kts")
            with open(path, encoding="utf-8") as handle:
                script = handle.read()
            self.assertNotIn("testLogging", script, f"{path} would override the root build's test log")
            self.assertNotIn("TestExceptionFormat", script, f"{path} would override the root build's test log")

    def test_mobsf_inventory_needs_a_settled_baseline(self):
        with open(os.path.join(ROOT, ".github/workflows/mobsf.yml"), encoding="utf-8") as handle:
            workflow = handle.read()
        step = re.search(r"(?ms)^      - name: Inventory and scan\n(.*?)^        run:", workflow)
        self.assertIsNotNone(step)
        self.assertIn(
            "if: ${{ !cancelled() && steps.baseline.outcome == 'success' }}",
            step.group(1),
            "an inventory that was never diffed must not be attached to the release",
        )
        self.assertIn("        id: baseline\n", workflow)

    def test_one_failed_security_scan_does_not_stop_the_others(self):
        with open(os.path.join(ROOT, ".github/workflows/security.yml"), encoding="utf-8") as handle:
            steps = re.split(r"(?m)^(?=      - )", handle.read().split("    steps:\n", 1)[1])
        steps = [step for step in steps if step.startswith("      - ") and "actions/checkout@" not in step]
        self.assertTrue(steps)
        for step in steps:
            # Without a status function GitHub adds success() and skips the step after any failure.
            self.assertRegex(step, r"(?m)^        if: \$\{\{ !cancelled\(\)", step)


if __name__ == "__main__":
    unittest.main()
