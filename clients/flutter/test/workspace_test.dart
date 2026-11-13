import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:adis_ki/platform_native.dart';

void main() {
  test(
    'native desktop files keep hash conflicts and project boundaries',
    () async {
      final dir = await Directory.systemTemp.createTemp(
        'adis-flutter-workspace-',
      );
      try {
        final workspace = Workspace(dir.path);
        final first = await workspace.execute('file.write', {
          'path': 'app/main.dart',
          'content': 'first',
          'expectedHash': null,
        });
        expect(first['ok'], true);
        final read = await workspace.execute('file.read', {
          'path': 'app/main.dart',
        });
        expect(read['content'], 'first');
        await expectLater(
          workspace.execute('file.write', {
            'path': 'app/main.dart',
            'content': 'bad',
            'expectedHash': 'wrong',
          }),
          throwsA(isA<FileSystemException>()),
        );
        await expectLater(
          workspace.execute('file.write', {
            'path': '../outside.txt',
            'content': 'bad',
          }),
          throwsA(isA<FileSystemException>()),
        );
        await workspace.execute('file.write', {
          'path': 'app/main.dart',
          'content': 'second',
          'expectedHash': read['sha256'],
        });
        expect(
          await File('${dir.path}/app/main.dart').readAsString(),
          'second',
        );
        final backups = await Directory('${dir.path}/.adis-history')
            .list()
            .toList();
        expect(backups.length, 1);
        expect(await File(backups.single.path).readAsString(), 'first');
      } finally {
        await dir.delete(recursive: true);
      }
    },
  );
  test('native batch reports partial results honestly', () async {
    final dir = await Directory.systemTemp.createTemp('adis-flutter-batch-');
    try {
      final workspace = Workspace(dir.path);
      final result = await workspace.execute('file.writeBatch', {
        'files': [
          {'path': 'one.txt', 'content': 'ok', 'expectedHash': null},
          {'path': '../bad.txt', 'content': 'bad', 'expectedHash': null},
        ],
      });
      expect(result['ok'], false);
      expect(result['atomic'], false);
      expect(await File('${dir.path}/one.txt').readAsString(), 'ok');
    } finally {
      await dir.delete(recursive: true);
    }
  });
}
