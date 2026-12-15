// Reports State-owned controllers and focus nodes that are created but not
// disposed. Free replacement for DCM's `dispose_controllers` rule; DCM is
// commercial. Run from media-plezy/:
//
//   dart tool/check_controllers.dart lib
//
// Prints Checkstyle XML so .github/scripts/flutter_lint_report.py and
// reviewdog can consume it with the other Flutter lint output.
import 'dart:io';

import 'package:analyzer/dart/analysis/analysis_context_collection.dart';
import 'package:analyzer/dart/analysis/results.dart';
import 'package:analyzer/dart/ast/ast.dart';
import 'package:analyzer/dart/ast/visitor.dart';
import 'package:analyzer/source/line_info.dart';
import 'package:path/path.dart' as p;

const _disposableTypes = {
  'TextEditingController',
  'ScrollController',
  'PageController',
  'FixedExtentScrollController',
  'AnimationController',
  'TabController',
  'FocusNode',
  'TransformationController',
  'StreamController',
  'ValueNotifier',
  'ChangeNotifier',
  'Ticker',
};

Future<void> main(List<String> args) async {
  final roots = args.isEmpty ? ['lib'] : args;
  final collection = AnalysisContextCollection(
    includedPaths: [for (final root in roots) Directory(root).absolute.path],
  );
  final findings = <_Finding>[];
  for (final context in collection.contexts) {
    for (final path in context.contextRoot.analyzedFiles()) {
      if (!path.endsWith('.dart')) continue;
      final result = await context.currentSession.getResolvedUnit(path);
      if (result is! ResolvedUnitResult) continue;
      final visitor = _StateVisitor(path, result.lineInfo);
      result.unit.accept(visitor);
      findings.addAll(visitor.findings);
    }
  }
  findings.sort((a, b) => a.path == b.path ? a.line.compareTo(b.line) : a.path.compareTo(b.path));
  _writeCheckstyle(findings);
}

class _Finding {
  _Finding(this.path, this.line, this.column, this.message);
  final String path;
  final int line;
  final int column;
  final String message;
}

String? _createdType(String? source) {
  if (source == null) return null;
  for (final type in _disposableTypes) {
    if (RegExp(r'\b' + RegExp.escape(type) + r'\s*\(').hasMatch(source)) return type;
  }
  return null;
}

bool _disposed(String name, String disposeSource) {
  final field = RegExp.escape(name);
  return RegExp(r'\b' + field + r'\s*\??\s*\.\s*dispose\s*\(').hasMatch(disposeSource) ||
      RegExp(r'\b' + field + r'\b[\s\S]{0,200}?\.\.\s*dispose\s*\(').hasMatch(disposeSource) ||
      RegExp(r'for\s*\([^)]*\bin\s+' + field + r'\b[^)]*\)[\s\S]{0,500}?\.dispose\s*\(')
          .hasMatch(disposeSource);
}

class _StateVisitor extends RecursiveAstVisitor<void> {
  _StateVisitor(this.path, this.lineInfo);
  final String path;
  final LineInfo lineInfo;
  final List<_Finding> findings = [];

  @override
  void visitClassDeclaration(ClassDeclaration node) {
    super.visitClassDeclaration(node);
    final element = node.declaredFragment?.element;
    if (element == null) return;
    final supers = element.allSupertypes.map((type) => type.element.name).toSet();
    if (!supers.contains('State')) return;
    final body = node.body;
    if (body is! BlockClassBody) return;
    final dispose = body.members.whereType<MethodDeclaration>().where((m) => m.name.lexeme == 'dispose').firstOrNull;
    final disposeSource = dispose?.toSource() ?? '';
    final owned = <String, _Owned>{};

    for (final member in body.members.whereType<FieldDeclaration>()) {
      if (member.isStatic) continue;
      for (final variable in member.fields.variables) {
        final name = variable.name.lexeme;
        final init = variable.initializer?.toSource();
        // ControllerDisposerMixin owns these and disposes them in its own dispose.
        if (init != null && (init.contains('createTextEditingController(') || init.contains('createController('))) {
          continue;
        }
        final type = _createdType(init);
        if (type != null) owned[name] = _Owned(type, variable.name.offset);
      }
    }
    for (final member in body.members.whereType<MethodDeclaration>()) {
      if (member.name.lexeme != 'initState' && member.name.lexeme != 'didChangeDependencies') continue;
      member.accept(_InitAssignmentVisitor(owned));
    }

    for (final entry in owned.entries) {
      if (_disposed(entry.key, disposeSource)) continue;
      final location = lineInfo.getLocation(entry.value.offset);
      findings.add(
        _Finding(
          p.relative(path),
          location.lineNumber,
          location.columnNumber,
          '${entry.value.type} ${entry.key} is created but not disposed in dispose().',
        ),
      );
    }
  }
}

class _Owned {
  _Owned(this.type, this.offset);
  final String type;
  final int offset;
}

class _InitAssignmentVisitor extends RecursiveAstVisitor<void> {
  _InitAssignmentVisitor(this.owned);
  final Map<String, _Owned> owned;

  @override
  void visitAssignmentExpression(AssignmentExpression node) {
    super.visitAssignmentExpression(node);
    final lhs = node.leftHandSide;
    if (lhs is! SimpleIdentifier) return;
    final source = node.rightHandSide.toSource();
    if (source.contains('createTextEditingController(') || source.contains('createController(')) return;
    final type = _createdType(source);
    if (type != null) owned[lhs.name] = _Owned(type, lhs.offset);
  }
}

String _escape(String value) => value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&apos;');

void _writeCheckstyle(List<_Finding> findings) {
  final out = StringBuffer('<?xml version="1.0"?>\n<checkstyle version="10.0">\n');
  String? currentFile;
  for (final finding in findings) {
    if (finding.path != currentFile) {
      if (currentFile != null) out.writeln('  </file>');
      out.writeln('  <file name="${_escape(finding.path)}">');
      currentFile = finding.path;
    }
    out.writeln(
      '    <error line="${finding.line}" column="${finding.column}" severity="warning" '
      'message="${_escape(finding.message)}" source="check_controllers:dispose-controllers"/>',
    );
  }
  if (currentFile != null) out.writeln('  </file>');
  out.writeln('</checkstyle>');
  stdout.write(out);
}
