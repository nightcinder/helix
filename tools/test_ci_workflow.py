"""Guards values that .github/workflows/ci.yml must hand to the build.

Run: python3 -m unittest -v tools/test_ci_workflow.py
"""
import os
import re
import unittest

CI_YML = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".github", "workflows", "ci.yml")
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


if __name__ == "__main__":
    unittest.main()
