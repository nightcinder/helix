"""Guards what the CI build needs: values from .github/workflows/ci.yml, and what the build prints in its log.

Run: python3 -m unittest -v tools/test_ci_workflow.py
"""
import os
import re
import unittest

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
CI_YML = os.path.join(ROOT, ".github", "workflows", "ci.yml")
ROOT_BUILD = os.path.join(ROOT, "build.gradle.kts")
SPOTIFY_ENV = "HELIX_SPOTIFY_CLIENT_ID: ${{ vars.HELIX_SPOTIFY_CLIENT_ID }}"


def apk_build_steps(workflow):
    """The text of each step that builds an APK, without comment lines."""
    code = "\n".join(line for line in workflow.splitlines() if not line.lstrip().startswith("#"))
    steps = re.split(r"(?m)^      - ", code)[1:]
    return [step for step in steps if re.search(r"\bassemble\w*", step)]


def step_env(step):
    """The lines of the step's own `env:` map."""
    block = re.search(r"(?m)^        env:\n((?:          .*\n)+)", step + "\n")
    return [line.strip() for line in block.group(1).splitlines()] if block else []


class CiWorkflowTests(unittest.TestCase):
    def test_apk_build_gets_the_spotify_client_id(self):
        with open(CI_YML, encoding="utf-8") as handle:
            steps = apk_build_steps(handle.read())
        self.assertTrue(steps, "ci.yml has no step that builds an APK")
        for step in steps:
            self.assertIn(
                SPOTIFY_ENV,
                step_env(step),
                "without it the CI build of Helix shows 'Spotify not configured' (docs/configuration.md)",
            )

    def test_failed_unit_tests_print_message_and_stack_trace(self):
        with open(ROOT_BUILD, encoding="utf-8") as handle:
            code = "\n".join(line for line in handle.read().splitlines() if not line.lstrip().startswith("//"))
        self.assertRegex(
            code,
            r"(?m)^subprojects \{\n    tasks\.withType<Test>\(\)\.configureEach \{\n        testLogging \{\n"
            r"            exceptionFormat = TestExceptionFormat\.FULL\n",
            "without it a failed test in CI shows only the exception class and a line, and CI keeps no test report",
        )


if __name__ == "__main__":
    unittest.main()
