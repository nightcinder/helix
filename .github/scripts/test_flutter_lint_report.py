#!/usr/bin/env python3
"""Fixture tests for flutter_lint_report.py."""
from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import defusedxml.ElementTree as ET

import flutter_lint_report as report

SCRIPT = Path(__file__).resolve().parent / "flutter_lint_report.py"


def run_cli(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [sys.executable, str(SCRIPT), *args],
        capture_output=True,
        text=True,
        check=False,
    )


def read_findings(path: Path) -> dict[str, list[dict[str, str]]]:
    root = ET.fromstring(path.read_text(encoding="utf-8"))
    findings: dict[str, list[dict[str, str]]] = {}
    for file_node in root.findall("file"):
        findings[file_node.attrib["name"]] = [dict(error.attrib) for error in file_node.findall("error")]
    return findings


class FlutterLintReportTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def write(self, name: str, text: str) -> Path:
        path = self.dir / name
        path.write_text(text, encoding="utf-8")
        return path

    def test_analyzer_text_converts_findings_and_prefixes_once(self) -> None:
        source = self.write(
            "analyze.txt",
            "Analyzing lib...\n"
            "  error • Undefined name x • lib/main.dart:3:5 • undefined_identifier\n"
            "  warning • Unused value • media-plezy/lib/sub/a.dart:12:1 • unused_local_variable\n"
            "2 issues found. (ran in 4.2s)\n",
        )
        output = self.dir / "analyze.xml"
        result = run_cli("analyzer", str(source), str(output))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            {
                "media-plezy/lib/main.dart": [
                    {
                        "line": "3",
                        "column": "5",
                        "severity": "error",
                        "message": "Undefined name x",
                        "source": "dart:undefined_identifier",
                    }
                ],
                "media-plezy/lib/sub/a.dart": [
                    {
                        "line": "12",
                        "column": "1",
                        "severity": "warning",
                        "message": "Unused value",
                        "source": "dart:unused_local_variable",
                    }
                ],
            },
            read_findings(output),
        )

    def test_analyzer_custom_prefix(self) -> None:
        source = self.write(
            "analyze.txt",
            "  info • Hint • lib/main.dart:1:1 • unnecessary_import\n"
            "1 issue found.\n",
        )
        output = self.dir / "analyze.xml"
        result = run_cli("analyzer", str(source), str(output), "--prefix", "app/")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["app/lib/main.dart"], list(read_findings(output)))

    def test_analyzer_no_issues_summary_succeeds(self) -> None:
        source = self.write("analyze.txt", "Analyzing lib...\nNo issues found! (ran in 1.2s)\n")
        output = self.dir / "analyze.xml"
        result = run_cli("analyzer", str(source), str(output))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual({}, read_findings(output))

    def test_analyzer_without_summary_or_findings_fails(self) -> None:
        source = self.write("analyze.txt", "Nothing to analyze.\n")
        output = self.dir / "analyze.xml"
        result = run_cli("analyzer", str(source), str(output))
        self.assertNotEqual(0, result.returncode)
        self.assertIn("no analyzer summary line and no parsed findings", result.stderr)
        self.assertFalse(output.exists())

    def test_dcl_checkstyle_converts_and_filters_rule(self) -> None:
        source = self.write(
            "dcl-checkstyle.xml",
            "warning: log line before xml\n"
            '<?xml version="1.0"?>\n'
            '<checkstyle version="10.0">\n'
            '  <file name="lib/foo.dart">\n'
            '    <error line="7" column="3" severity="warning" message="A &amp; B" source="always-remove-listener"/>\n'
            '    <error line="8" column="1" severity="info" message="Other rule" source="other-rule"/>\n'
            "  </file>\n"
            "</checkstyle>\n",
        )
        output = self.dir / "dcl.xml"
        result = run_cli("dcl-checkstyle", str(source), str(output))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            {
                "media-plezy/lib/foo.dart": [
                    {
                        "line": "7",
                        "column": "3",
                        "severity": "warning",
                        "message": "A & B",
                        "source": "dart_code_linter:always-remove-listener",
                    }
                ]
            },
            read_findings(output),
        )

    def test_unused_code_json_converts(self) -> None:
        source = self.write(
            "unused-code.json",
            "DCL log\n"
            '{"formatVersion": 1, "unusedCode": [{"path": "lib/foo.dart", "issues": ['
            '{"line": 4, "column": 2, "issueKind": "unused", "declarationType": "Method", "declarationName": "foo"},'
            '{"line": 6, "column": 1, "issueKind": "private", "declarationType": "Class", "declarationName": "Bar"}'
            "]}]}\n",
        )
        output = self.dir / "unused-code.xml"
        result = run_cli("unused-code", str(source), str(output))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            {
                "media-plezy/lib/foo.dart": [
                    {
                        "line": "4",
                        "column": "2",
                        "severity": "warning",
                        "message": "Method foo is unused.",
                        "source": "dart_code_linter:unused-code",
                    },
                    {
                        "line": "6",
                        "column": "1",
                        "severity": "warning",
                        "message": "Class Bar could be private.",
                        "source": "dart_code_linter:unused-code",
                    },
                ]
            },
            read_findings(output),
        )

    def test_unused_files_json_converts(self) -> None:
        source = self.write(
            "unused-files.json",
            'log\n{"formatVersion": 1, "unusedFiles": [{"path": "lib/dead.dart"}]}\n',
        )
        output = self.dir / "unused-files.xml"
        result = run_cli("unused-files", str(source), str(output))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            {
                "media-plezy/lib/dead.dart": [
                    {
                        "line": "1",
                        "column": "1",
                        "severity": "warning",
                        "message": "Dart file is not imported by any other file.",
                        "source": "dart_code_linter:unused-file",
                    }
                ]
            },
            read_findings(output),
        )

    def test_path_prefixing_does_not_double_prefix(self) -> None:
        source = self.write(
            "analyze.txt",
            "  error • Bad • lib/a.dart:1:1 • rule_one\n"
            "  error • Bad • media-plezy/lib/b.dart:2:2 • rule_two\n"
            "2 issues found.\n",
        )
        output = self.dir / "analyze.xml"
        result = run_cli("analyzer", str(source), str(output))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            ["media-plezy/lib/a.dart", "media-plezy/lib/b.dart"],
            sorted(read_findings(output)),
        )
        self.assertEqual("media-plezy/lib/a.dart", report.with_prefix("/lib/a.dart", "media-plezy/"))

    def test_merge_is_idempotent_and_deduplicates(self) -> None:
        first = self.write(
            "one.xml",
            '<?xml version="1.0"?><checkstyle version="10.0">'
            '<file name="lib/a.dart"><error line="2" column="1" severity="warning" message="A" source="rule-a"/></file>'
            "</checkstyle>",
        )
        second = self.write(
            "two.xml",
            '<?xml version="1.0"?><checkstyle version="10.0">'
            '<file name="media-plezy/lib/b.dart"><error line="3" column="4" severity="error" message="B" source="rule-b"/></file>'
            "</checkstyle>",
        )
        output = self.dir / "merged.xml"
        result = run_cli("merge", str(output), str(first), str(second))
        self.assertEqual(0, result.returncode, result.stderr)
        once = output.read_text(encoding="utf-8")
        result = run_cli("merge", str(output), str(output), str(first), str(second))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(once, output.read_text(encoding="utf-8"))
        self.assertEqual(
            {
                "media-plezy/lib/a.dart": [
                    {
                        "line": "2",
                        "column": "1",
                        "severity": "warning",
                        "message": "A",
                        "source": "rule-a",
                    }
                ],
                "media-plezy/lib/b.dart": [
                    {
                        "line": "3",
                        "column": "4",
                        "severity": "error",
                        "message": "B",
                        "source": "rule-b",
                    }
                ],
            },
            read_findings(output),
        )

    def test_parse_failure_xml_exits_nonzero(self) -> None:
        source = self.write("broken.xml", '<?xml version="1.0"?><checkstyle><file name="lib/a.dart">')
        output = self.dir / "out.xml"
        result = run_cli("dcl-checkstyle", str(source), str(output))
        self.assertNotEqual(0, result.returncode)
        self.assertIn("cannot parse XML input", result.stderr)

    def test_parse_failure_json_exits_nonzero(self) -> None:
        source = self.write("broken.json", '{"formatVersion": 1, "unusedCode": [')
        output = self.dir / "out.xml"
        result = run_cli("unused-code", str(source), str(output))
        self.assertNotEqual(0, result.returncode)
        self.assertIn("cannot parse JSON input", result.stderr)


if __name__ == "__main__":
    unittest.main()
