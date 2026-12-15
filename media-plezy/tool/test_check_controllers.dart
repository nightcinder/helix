// Fixture test for tool/check_controllers.dart. Run from media-plezy/:
//
//   dart tool/test_check_controllers.dart
import 'dart:io';

Future<void> main() async {
  final root = File.fromUri(Platform.script).parent.parent;
  final checker = Platform.script.resolve('check_controllers.dart').toFilePath();
  final fixtures = Platform.script.resolve('test_fixtures').toFilePath();
  final result = await Process.run(
    Platform.resolvedExecutable,
    [checker, fixtures],
    workingDirectory: root.path,
  );
  if (result.exitCode != 0) {
    stderr.write(result.stderr);
    stderr.writeln('check_controllers exited ${result.exitCode}');
    exitCode = 1;
    return;
  }
  final actual = _parse(result.stdout as String);
  const expected = <String, List<String>>{
    'tool/test_fixtures/missing_generic.dart': [
      '4: ValueNotifier counter is created but not disposed in dispose().',
    ],
    'tool/test_fixtures/missing_mixin.dart': [
      '4: FocusNode focusNode is created but not disposed in dispose().',
    ],
    'tool/test_fixtures/missing_named.dart': [
      '4: TextEditingController controller is created but not disposed in dispose().',
    ],
    'tool/test_fixtures/missing_plain.dart': [
      '4: TextEditingController controller is created but not disposed in dispose().',
    ],
  };
  if (!_same(actual, expected)) {
    stderr.writeln('check_controllers fixtures failed');
    stderr.writeln('expected: $expected');
    stderr.writeln('actual:   $actual');
    exitCode = 1;
    return;
  }
  stdout.writeln('check_controllers fixtures: ${expected.length} files, all as expected');
}

Map<String, List<String>> _parse(String xml) {
  final files = <String, List<String>>{};
  final filePattern = RegExp(r'<file name="([^"]+)">([\s\S]*?)</file>');
  final errorPattern = RegExp(r'<error line="(\d+)"[^>]*message="([^"]*)"');
  for (final file in filePattern.allMatches(xml)) {
    final errors = [
      for (final error in errorPattern.allMatches(file.group(2)!))
        '${error.group(1)}: ${_unescape(error.group(2)!)}',
    ];
    files[_unescape(file.group(1)!)] = errors;
  }
  return files;
}

bool _same(Map<String, List<String>> actual, Map<String, List<String>> expected) {
  if (actual.length != expected.length) return false;
  for (final entry in expected.entries) {
    final other = actual[entry.key];
    if (other == null || other.length != entry.value.length) return false;
    for (var i = 0; i < entry.value.length; i++) {
      if (other[i] != entry.value[i]) return false;
    }
  }
  return true;
}

String _unescape(String value) => value
    .replaceAll('&lt;', '<')
    .replaceAll('&gt;', '>')
    .replaceAll('&quot;', '"')
    .replaceAll('&apos;', "'")
    .replaceAll('&amp;', '&');
