"""Guards what the build prints in the CI log about a failed unit test, which pubspec lock the Plezy AARs are
built from, how the security job runs its scans, and when MobSF records an inventory.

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


def security_workflow():
    with open(os.path.join(ROOT, ".github/workflows/security.yml"), encoding="utf-8") as handle:
        return handle.read()


def security_steps():
    """The text of each step of the security job, in order, without comment lines."""
    text = security_workflow().split("\n    steps:\n", 1)[1]
    text = "\n".join(line for line in text.splitlines() if not line.lstrip().startswith("#"))
    return [step for step in re.split(r"(?m)^      - ", text) if step.strip()]


class CiWorkflowTests(unittest.TestCase):
    def test_security_is_one_job(self):
        jobs = security_workflow().split("\njobs:\n", 1)[1]
        self.assertEqual(["security"], re.findall(r"(?m)^  ([\w-]+):", jobs))

    def test_a_failed_security_scan_does_not_skip_the_others(self):
        for step in security_steps():
            condition = re.search(r"(?m)^(?:        )?if: (.*)$", step)
            self.assertIsNotNone(condition, f"no `if` on the step: {step.splitlines()[0]}")
            self.assertTrue(
                condition.group(1).startswith("${{ !cancelled()"),
                f"the step must run after a failure: {step.splitlines()[0]}",
            )

    def test_osv_results_are_published_only_with_the_app_lockfile(self):
        steps = security_steps()
        lockfile = [step for step in steps if "--write-locks" in step]
        publish = [step for step in steps if "category: osv-scanner" in step]
        self.assertEqual((1, 1), (len(lockfile), len(publish)))
        self.assertIn("        id: lockfile\n", lockfile[0])
        self.assertIn(
            "steps.lockfile.outcome == 'success'",
            publish[0],
            "a result without the Gradle dependencies would close their open alerts",
        )

    def test_the_security_job_keeps_every_scan_and_runs_gradle_last(self):
        steps = security_steps()

        def position(marker):
            found = [index for index, step in enumerate(steps) if marker in step]
            self.assertTrue(found, f"no security step has {marker!r}")
            return found[0]

        gradle = position("uses: actions/setup-java@")
        for scan in (
            '/betterleaks" git .',
            "python3 tools/check_public.py",
            "uses: zizmorcore/zizmor-action@",
            '/semgrep" scan',
        ):
            self.assertLess(position(scan), gradle, f"{scan!r} must come before the Gradle steps")
        self.assertLess(gradle, position("./gradlew"))
        self.assertLess(position("./gradlew"), position("scan source -r"))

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

    def test_plezy_aars_are_built_from_the_committed_pubspec_lock(self):
        with open(os.path.join(ROOT, ".github/actions/plezy-aar/action.yml"), encoding="utf-8") as handle:
            commands = [line.strip() for line in handle if line.strip().startswith("flutter pub get")]
        self.assertEqual(
            ["flutter pub get --enforce-lockfile"],
            commands,
            "osv-scanner scans the committed lock, so a build from other versions must fail",
        )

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


if __name__ == "__main__":
    unittest.main()
