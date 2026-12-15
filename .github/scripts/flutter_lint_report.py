#!/usr/bin/env python3
"""Convert Flutter/Flutter-module lint tool output to Checkstyle XML.

The CI job runs one reviewdog reporter over the merged report, so every tool
uses the same path and line numbers as the review diff. All paths are relative
to the repository root; the tools run inside media-plezy/, hence the prefix.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
import defusedxml.ElementTree as ET
from collections import defaultdict
from pathlib import Path

ANALYZER_LINE = re.compile(r"^\s*(error|warning|info)\s+•\s+(.*?)\s+•\s+(.+?):(\d+):(\d+)\s+•\s+(\S+)\s*$")
ANALYZER_SUMMARY = re.compile(r"(?:\bNo issues found!|\b\d+\s+issues?\s+found\.)")
SEVERITY = {"error": "error", "warning": "warning", "info": "info"}


def empty() -> dict[str, list[dict[str, str]]]:
    return defaultdict(list)


def add(files: dict[str, list[dict[str, str]]], path: str, line: str | int, column: str | int,
        severity: str, message: str, source: str) -> None:
    files[str(path)].append(
        {
            "line": str(max(1, int(line))),
            "column": str(max(1, int(column))),
            "severity": severity,
            "message": message,
            "source": source,
        }
    )


def with_prefix(path: str, prefix: str) -> str:
    path = path.replace("\\", "/")
    if prefix and not path.startswith(prefix):
        return prefix + path.lstrip("/")
    return path


def read_text(path: str) -> str:
    return Path(path).read_text(encoding="utf-8", errors="replace")


def strip_to(text: str, marker: str) -> str:
    index = text.find(marker)
    return text[index:] if index >= 0 else ""


def parse_analyzer_text(text: str, prefix: str) -> dict[str, list[dict[str, str]]]:
    files = empty()
    for line in text.splitlines():
        match = ANALYZER_LINE.match(line)
        if not match:
            continue
        severity, message, file_name, line_no, column, rule = match.groups()
        add(files, with_prefix(file_name, prefix), line_no, column, SEVERITY[severity], message, f"dart:{rule}")
    return files


def parse_analyzer(path: str, prefix: str) -> dict[str, list[dict[str, str]]]:
    return parse_analyzer_text(read_text(path), prefix)


def analyzer_proved(text: str, files: dict[str, list[dict[str, str]]]) -> bool:
    """True when flutter analyze printed its summary or at least one parsed finding.

    Flutter exits 1 for ToolExit crashes and exits 0 when there is nothing to
    analyze, so an exit code alone does not prove the analyzer ran.
    """
    return bool(ANALYZER_SUMMARY.search(text)) or any(files.values())


def parse_checkstyle(path: str, prefix: str, only: str | None) -> dict[str, list[dict[str, str]]]:
    files = empty()
    text = strip_to(read_text(path), "<?xml")
    if not text:
        return files
    root = ET.fromstring(text)
    for file_node in root.findall("file"):
        name = with_prefix(file_node.attrib.get("name", ""), prefix)
        for error in file_node.findall("error"):
            source = error.attrib.get("source", "")
            if only and source != only:
                continue
            add(
                files,
                name,
                error.attrib.get("line", "1"),
                error.attrib.get("column", "1"),
                error.attrib.get("severity", "warning"),
                error.attrib.get("message", ""),
                f"dart_code_linter:{source}" if not source.startswith("dart_code_linter:") else source,
            )
    return files


def load_json_report(path: str) -> dict:
    text = read_text(path)
    start = text.rfind('{"formatVersion"')
    if start < 0:
        return {}
    return json.loads(text[start:])


def parse_unused_code(path: str, prefix: str) -> dict[str, list[dict[str, str]]]:
    files = empty()
    for report in load_json_report(path).get("unusedCode", []):
        file_name = with_prefix(report.get("path", ""), prefix)
        for issue in report.get("issues", []):
            kind = issue.get("issueKind", "unused")
            declaration = issue.get("declarationType", "declaration")
            name = issue.get("declarationName", "")
            message = (
                f"{declaration.capitalize()} {name} is unused."
                if kind == "unused"
                else f"{declaration.capitalize()} {name} could be private."
            )
            add(
                files,
                file_name,
                issue.get("line", 1),
                issue.get("column", 1),
                "warning",
                message.replace("  ", " "),
                "dart_code_linter:unused-code",
            )
    return files


def parse_unused_files(path: str, prefix: str) -> dict[str, list[dict[str, str]]]:
    files = empty()
    for report in load_json_report(path).get("unusedFiles", []):
        add(
            files,
            with_prefix(report.get("path", ""), prefix),
            1,
            1,
            "warning",
            "Dart file is not imported by any other file.",
            "dart_code_linter:unused-file",
        )
    return files


def load_checkstyle(path: str) -> dict[str, list[dict[str, str]]]:
    files = empty()
    text = strip_to(read_text(path), "<?xml")
    if not text:
        return files
    root = ET.fromstring(text)
    for file_node in root.findall("file"):
        for error in file_node.findall("error"):
            add(
                files,
                file_node.attrib.get("name", ""),
                error.attrib.get("line", "1"),
                error.attrib.get("column", "1"),
                error.attrib.get("severity", "warning"),
                error.attrib.get("message", ""),
                error.attrib.get("source", ""),
            )
    return files


def write_checkstyle(path: str, files: dict[str, list[dict[str, str]]]) -> None:
    out = ['<?xml version="1.0"?>', '<checkstyle version="10.0">']
    for file_name in sorted(files):
        out.append(f'  <file name="{escape(file_name)}">')
        for error in files[file_name]:
            out.append(
                '    <error line="{line}" column="{column}" severity="{severity}" '
                'message="{message}" source="{source}"/>'.format(
                    line=error["line"],
                    column=error["column"],
                    severity=error["severity"],
                    message=escape(error["message"]),
                    source=escape(error["source"]),
                )
            )
        out.append("  </file>")
    out.append("</checkstyle>")
    Path(path).write_text("\n".join(out) + "\n", encoding="utf-8")


def escape(value: str) -> str:
    return (
        value.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace('"', "&quot;")
        .replace("'", "&apos;")
    )


def main() -> int:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)

    analyzer = sub.add_parser("analyzer")
    analyzer.add_argument("input")
    analyzer.add_argument("output")
    analyzer.add_argument("--prefix", default="media-plezy/")

    dcl = sub.add_parser("dcl-checkstyle")
    dcl.add_argument("input")
    dcl.add_argument("output")
    dcl.add_argument("--prefix", default="media-plezy/")
    dcl.add_argument("--rule", default="always-remove-listener")

    unused = sub.add_parser("unused-code")
    unused.add_argument("input")
    unused.add_argument("output")
    unused.add_argument("--prefix", default="media-plezy/")

    unused_files = sub.add_parser("unused-files")
    unused_files.add_argument("input")
    unused_files.add_argument("output")
    unused_files.add_argument("--prefix", default="media-plezy/")

    merge = sub.add_parser("merge")
    merge.add_argument("output")
    merge.add_argument("inputs", nargs="+")
    merge.add_argument("--prefix", default="media-plezy/")

    args = parser.parse_args()
    current_input = getattr(args, "input", "")
    try:
        if args.command == "analyzer":
            text = read_text(args.input)
            files = parse_analyzer_text(text, args.prefix)
            if not analyzer_proved(text, files):
                print(
                    f"error: {args.input}: no analyzer summary line and no parsed findings; "
                    "flutter analyze crashed or analyzed no files",
                    file=sys.stderr,
                )
                return 1
        elif args.command == "dcl-checkstyle":
            files = parse_checkstyle(args.input, args.prefix, args.rule)
        elif args.command == "unused-code":
            files = parse_unused_code(args.input, args.prefix)
        elif args.command == "unused-files":
            files = parse_unused_files(args.input, args.prefix)
        else:
            files = empty()
            seen: dict[str, set[tuple[str, str, str, str, str]]] = defaultdict(set)
            for input_path in args.inputs:
                current_input = input_path
                for file_name, errors in load_checkstyle(input_path).items():
                    name = with_prefix(file_name, args.prefix)
                    for error in errors:
                        key = (
                            error["line"],
                            error["column"],
                            error["severity"],
                            error["message"],
                            error["source"],
                        )
                        if key in seen[name]:
                            continue
                        seen[name].add(key)
                        add(
                            files,
                            name,
                            error["line"],
                            error["column"],
                            error["severity"],
                            error["message"],
                            error["source"],
                        )
    except OSError as exc:
        print(f"error: cannot read input: {exc}", file=sys.stderr)
        return 1
    except ET.ParseError as exc:
        print(f"error: cannot parse XML input {current_input}: {exc}", file=sys.stderr)
        return 1
    except json.JSONDecodeError as exc:
        print(f"error: cannot parse JSON input {current_input}: {exc}", file=sys.stderr)
        return 1
    write_checkstyle(args.output, files)
    return 0


if __name__ == "__main__":
    sys.exit(main())
