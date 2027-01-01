"""Guards what the build prints in the CI log about a failed unit test, which pubspec lock the Plezy AARs are
built from, how the security job runs its scans, what the tsnet AAR cache key covers, when Flutter lint and the
Kotlin CodeQL analysis run, what may write in the dependency submission, and when MobSF records an inventory.

Run: python3 -m unittest -v tools/test_ci_workflow.py
"""
import os
import re
import shutil
import subprocess
import tempfile
import textwrap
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


def write_program(path, body):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as handle:
        handle.write(f"#!/bin/sh\n{body}\n")
    os.chmod(path, 0o700)


def run_step(name, folder):
    """Runs the `run` block of one security step in `folder`; returns its exit code and its step outputs."""
    step = next(step for step in security_steps() if step.startswith(f"name: {name}\n"))
    block = step.split("        run: |\n", 1)[1]
    script = "\n".join(line[10:] for line in block.splitlines())
    # The runner's shells: `shell: bash` adds pipefail, the default does not.
    shell = ["bash", "-e"] + (["-o", "pipefail"] if "        shell: bash\n" in step else [])
    outputs = os.path.join(folder, "outputs")
    open(outputs, "w", encoding="utf-8").close()
    env = dict(os.environ, RUNNER_TEMP=folder, GITHUB_OUTPUT=outputs)
    result = subprocess.run(shell + ["-c", script], cwd=folder, env=env, capture_output=True, check=False)
    with open(outputs, encoding="utf-8") as handle:
        return result.returncode, handle.read()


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

    def test_a_hung_scan_cannot_use_up_the_job(self):
        steps = security_steps()
        gradle = next(index for index, step in enumerate(steps) if "uses: actions/setup-java@" in step)
        # The first step is the checkout: without it there is nothing to scan.
        for step in steps[1:gradle]:
            limit = re.search(r"(?m)^        timeout-minutes: (\d+)$", step)
            self.assertIsNotNone(limit, f"no time limit on the step: {step.splitlines()[0]}")
            self.assertLessEqual(int(limit.group(1)), 10, step.splitlines()[0])

    def test_semgrep_results_are_published_only_from_a_finished_scan(self):
        for exit_code, finished in ((0, True), (1, True), (2, False), (7, False)):
            with self.subTest(exit_code=exit_code), tempfile.TemporaryDirectory() as tmp:
                write_program(os.path.join(tmp, "semgrep-venv/bin/semgrep"), f"exit {exit_code}")
                code, output = run_step("Scan with semgrep", tmp)
                self.assertEqual(exit_code, code)
                self.assertEqual("complete=true\n" if finished else "", output)
        self.assert_published_only_if("category: semgrep", "steps.semgrep.outputs.complete == 'true'")

    def test_osv_results_are_published_only_from_a_finished_scan_of_the_app_lockfile(self):
        scanned = "echo 'Scanned /w/app/gradle.lockfile file and found 2 packages'"
        other = "echo 'Scanned /w/tsnet/go.mod file and found 2 packages'"
        for output_line, exit_code, finished in (
            (scanned, 0, True),
            (scanned, 1, True),
            (scanned, 127, False),
            (scanned, 128, False),
            (other, 0, False),
        ):
            with self.subTest(exit_code=exit_code, output=output_line), tempfile.TemporaryDirectory() as tmp:
                write_program(os.path.join(tmp, "osv-scanner_linux_amd64"), f"{output_line}\nexit {exit_code}")
                os.makedirs(os.path.join(tmp, "tools"))
                os.makedirs(os.path.join(tmp, "app"))
                shutil.copy(os.path.join(ROOT, "tools/check_gradle_lockfile.py"), os.path.join(tmp, "tools"))
                with open(os.path.join(tmp, "app/gradle.lockfile"), "w", encoding="utf-8") as handle:
                    handle.write("com.example:library:1.0=releaseRuntimeClasspath\n")
                code, output = run_step("Scan dependencies", tmp)
                self.assertEqual(finished, output == "complete=true\n", output)
                if output_line == scanned:
                    self.assertEqual(exit_code, code)
                else:
                    self.assertNotEqual(0, code)
        self.assert_published_only_if("category: osv-scanner", "steps.osv.outputs.complete == 'true'")

    def test_result_files_are_uploaded_only_when_code_scanning_does_not_hold_them(self):
        steps = security_steps()
        for publish_id, sarif in (("publish-semgrep", "semgrep.sarif"), ("publish-osv", "osv.sarif")):
            with self.subTest(sarif=sarif):
                publish = [step for step in steps if f"        id: {publish_id}\n" in step]
                self.assertEqual(1, len(publish))
                self.assertIn(f"sarif_file: {sarif}\n", publish[0])
                artifact = [step for step in steps if f"path: {sarif}\n" in step]
                self.assertEqual(1, len(artifact))
                self.assertIn(f"if: ${{{{ !cancelled() && steps.{publish_id}.outcome != 'success' }}}}", artifact[0])
                self.assertLess(steps.index(publish[0]), steps.index(artifact[0]))

    def assert_published_only_if(self, category, condition):
        publish = [step for step in security_steps() if category in step]
        self.assertEqual(1, len(publish))
        self.assertIn(f"&& {condition} &&", publish[0])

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

    def test_tsnet_cache_key_covers_every_input(self):
        with open(os.path.join(ROOT, ".github/actions/build-tsnet/action.yml"), encoding="utf-8") as handle:
            action = handle.read()
        key = re.search(r"(?m)^        key: (tsnet-aar-.*)$", action)
        self.assertIsNotNone(key)
        for part in (
            "'tsnet/**'",
            "'tools/build-tsnet-aar.sh'",
            "'.github/actions/build-tsnet/action.yml'",
            "steps.toolchain.outputs.id",
            "runner.os",
            "runner.arch",
        ):
            self.assertIn(part, key.group(1), "a library built from other inputs must not be restored")
        self.assertNotIn("restore-keys", action, "a partial match would restore a stale library")

    @unittest.skipUnless(shutil.which("bash") and shutil.which("sha256sum"), "needs bash and sha256sum")
    def test_tsnet_key_names_the_android_jar_gomobile_uses(self):
        with open(os.path.join(ROOT, ".github/actions/build-tsnet/action.yml"), encoding="utf-8") as handle:
            action = handle.read()
        step = re.search(r"(?ms)^      id: toolchain\n.*?^      run: \|\n(.*?)\n\n", action)
        self.assertIsNotNone(step)
        script = textwrap.dedent(step.group(1))

        with tempfile.TemporaryDirectory() as sdk:
            javac = os.path.join(sdk, "javac")
            with open(javac, "w", encoding="utf-8") as handle:
                handle.write("#!/bin/sh\necho 'javac 21.0.1'\n")
            os.chmod(javac, 0o700)
            output = os.path.join(sdk, "github-output")
            env = dict(os.environ, ANDROID_HOME=sdk, GITHUB_OUTPUT=output, PATH=sdk + os.pathsep + os.environ["PATH"])

            def platform(name, jar):
                os.makedirs(os.path.join(sdk, "platforms", name), exist_ok=True)
                if jar is not None:
                    with open(os.path.join(sdk, "platforms", name, "android.jar"), "w", encoding="utf-8") as handle:
                        handle.write(jar)

            def run():
                if os.path.exists(output):
                    os.remove(output)
                result = subprocess.run(["bash", "-c", script], env=env, capture_output=True, text=True)
                if result.returncode != 0:
                    return None
                with open(output, encoding="utf-8") as handle:
                    return handle.read().strip()

            platform("android-38.0-beta2", "beta")
            self.assertIsNone(run(), "no platform gomobile can use must fail the step, not make a key")
            platform("android-9", "nine")
            platform("android-37.2", "first")
            platform("android-37-ext19", "ext")
            platform("android-39", None)
            first = run()
            self.assertRegex(first, r"^id=javac21\.0\.1-android-37\.2-[0-9a-f]{12}$")
            platform("android-37.2", "second")
            second = run()
            self.assertNotEqual(first, second, "a new revision of the same platform must rebuild")
            with open(javac, "w", encoding="utf-8") as handle:
                handle.write("#!/bin/sh\necho 'javac 21.0.2'\n")
            self.assertNotEqual(second, run(), "a JDK update must rebuild")

    @unittest.skipUnless(shutil.which("git") and shutil.which("bash"), "needs git and bash")
    def test_flutter_lint_runs_only_for_its_own_files(self):
        with open(os.path.join(ROOT, ".github/workflows/flutter-lint.yml"), encoding="utf-8") as handle:
            workflow = handle.read()
        step = re.search(r"(?ms)^        id: diff\n.*?^        run: \|\n(.*?)\n\n", workflow)
        self.assertIsNotNone(step)
        script = textwrap.dedent(step.group(1))

        cases = {
            "media-plezy/lib/main.dart": "true",
            "media-plezy/lib/\u00e9.dart": "true",
            ".github/workflows/flutter-lint.yml": "true",
            ".github/scripts/flutter_lint_report.py": "true",
            "app/build.gradle.kts": "false",
            "docs/media-plezy/notes.md": "false",
            ".github/workflows/ci.yml": "false",
        }
        for changed, expected in cases.items():
            with self.subTest(changed=changed):
                self.assertEqual(f"lint={expected}\n", self._run_diff_step(script, changed))

    def _run_diff_step(self, script, changed, **variables):
        """Runs the step's script on a repository whose head adds the file [changed]."""
        with tempfile.TemporaryDirectory() as repo:
            def git(*args):
                command = ["git", "-c", "user.name=t", "-c", "user.email=t@example.com",
                           "-c", "commit.gpgsign=false", *args]
                return subprocess.run(command, cwd=repo, check=True, capture_output=True, text=True).stdout.strip()

            git("init", "-q")
            git("commit", "-q", "--allow-empty", "-m", "base")
            base = git("rev-parse", "HEAD")
            os.makedirs(os.path.join(repo, os.path.dirname(changed)), exist_ok=True)
            with open(os.path.join(repo, changed), "w", encoding="utf-8") as handle:
                handle.write("x\n")
            git("add", changed)
            git("commit", "-q", "-m", "head")
            output = os.path.join(repo, "github-output")
            env = dict(os.environ, BASE_SHA=base, HEAD_SHA=git("rev-parse", "HEAD"), GITHUB_OUTPUT=output,
                       **variables)
            subprocess.run(["bash", "-c", script], cwd=repo, env=env, check=True, capture_output=True)
            with open(output, encoding="utf-8") as handle:
                return handle.read()

    @unittest.skipUnless(shutil.which("git") and shutil.which("bash"), "needs git and bash")
    def test_docs_only_pull_requests_skip_the_kotlin_analysis(self):
        with open(os.path.join(ROOT, ".github/workflows/codeql.yml"), encoding="utf-8") as handle:
            workflow = handle.read()
        step = re.search(r"(?ms)^        id: diff\n.*?^        run: \|\n(.*?)\n\n", workflow)
        self.assertIsNotNone(step)
        script = textwrap.dedent(step.group(1))
        cases = {
            "README.md": "false",
            "docs/testing.md": "false",
            "LICENSE": "false",
            "app/src/main/java/Main.kt": "true",
            "gradle/libs.versions.toml": "true",
            ".github/workflows/codeql.yml": "true",
        }
        for changed, expected in cases.items():
            with self.subTest(changed=changed):
                output = self._run_diff_step(script, changed, EVENT_NAME="pull_request")
                self.assertEqual(f"code={expected}\n", output)
        # A push or the weekly run always analyses.
        self.assertEqual("code=true\n", self._run_diff_step(script, "README.md", EVENT_NAME="schedule"))

        # The required check always reports: no workflow path filter, and the job itself runs on docs-only changes.
        self.assertNotIn("paths", workflow.split("\njobs:\n", 1)[0])
        kotlin = workflow.split("\n  analyze-kotlin:\n", 1)[1].split("\n  analyze:\n", 1)[0]
        self.assertIn("needs: [changes, plezy-aar]", kotlin)
        head, steps = kotlin.split("\n    steps:\n", 1)
        self.assertNotIn("needs.changes", head)
        steps = [step for step in re.split(r"(?m)^      - ", steps) if step.strip() and not step.startswith(" ")]
        for step in steps:
            if "Stop if the Plezy AAR" in step or "uses: actions/checkout@" in step:
                continue
            empty_result = "no-kotlin-change.sarif" in step
            condition = f"needs.changes.outputs.code {'==' if empty_result else '!='} 'false'"
            self.assertIn(condition, step, f"wrong condition on: {step.splitlines()[0]}")
        upload = [step for step in steps if "codeql-action/upload-sarif@" in step]
        self.assertEqual(1, len(upload))
        self.assertIn("category: /language:java-kotlin\n", upload[0])

    def test_codeql_and_ci_agree_on_what_docs_only_means(self):
        lists = []
        for name in ("ci.yml", "codeql.yml"):
            with open(os.path.join(ROOT, ".github/workflows", name), encoding="utf-8") as handle:
                lists.append(re.findall(r"grep -vE '([^']+)'", handle.read()))
        self.assertEqual(1, len(lists[0]))
        self.assertEqual(lists[0], lists[1])

    def test_only_a_job_without_repository_code_can_write(self):
        with open(os.path.join(ROOT, ".github/workflows/dependencies.yml"), encoding="utf-8") as handle:
            workflow = "".join(line for line in handle if not line.lstrip().startswith("#"))
        triggers = workflow.split("\non:\n", 1)[1].split("\npermissions:\n", 1)[0]
        self.assertEqual("  push:\n    branches: [main]\n", triggers, "no pull request may start this workflow")
        graph, submit = workflow.split("\n  submit:\n", 1)
        self.assertNotIn("write", graph)
        self.assertIn("contents: write", submit)
        self.assertNotIn("run:", submit)
        self.assertNotIn("actions/checkout", submit)
        self.assertNotIn("uses: ./", submit)
        self.assertIn("check_gradle_lockfile.py --resolved", graph)
        generate = graph.index("dependency-graph: generate-and-upload")
        self.assertLess(generate, graph.index("check_gradle_lockfile.py --graph dependency-graph-reports"))
        self.assertIn("    needs: graph\n", submit)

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
