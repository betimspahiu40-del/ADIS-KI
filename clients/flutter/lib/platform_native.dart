import 'package:flutter/services.dart';

import 'dart:io';
import 'dart:convert';

import 'package:crypto/crypto.dart';
import 'package:http/io_client.dart';
import 'package:http/http.dart' as http;
import 'package:uuid/uuid.dart';

bool get localDesktop =>
    Platform.isLinux || Platform.isMacOS || Platform.isWindows;
String get platformName => Platform.operatingSystem;
http.Client makeClient(String pin) {
  final expected = pin.replaceAll(RegExp(r'[^a-fA-F0-9]'), '').toLowerCase();
  final client = HttpClient();
  client.badCertificateCallback = (cert, host, port) =>
      expected.length == 64 && sha256.convert(cert.der).toString() == expected;
  return IOClient(client);
}

class Workspace {
  Workspace(this.root);
  final String root;
  Process? active;
  void stop() {
    active?.kill();
  }

  Future<String> path(String relative) async {
    if (relative.startsWith('/') ||
        relative.contains('\\') ||
        relative.split('/').contains('..')) {
      throw const FileSystemException('Pfad außerhalb des Projekts');
    }
    final base = await Directory(root).resolveSymbolicLinks();
    var current = base;
    for (final part
        in relative.split('/').where((s) => s.isNotEmpty && s != '.')) {
      current = '$current/$part';
      if (await FileSystemEntity.type(current, followLinks: false) ==
          FileSystemEntityType.link) {
        throw const FileSystemException(
          'Symbolische Links sind nicht freigegeben',
        );
      }
    }
    return current;
  }

  Future<Map<String, dynamic>> execute(
    String action,
    Map<String, dynamic> args,
  ) async {
    if (action == 'file.writeBatch') {
      final results = <Map<String, dynamic>>[];
      final entries = args['files'] as List;
      if (entries.isEmpty || entries.length > 8) {
        throw const FormatException('1 bis 8 Dateien pro Gruppe');
      }
      for (final entry in entries) {
        try {
          results.add(
            await execute('file.write', Map<String, dynamic>.from(entry)),
          );
        } catch (e) {
          results.add({'ok': false, 'error': e.toString()});
          break;
        }
      }
      return {
        'ok':
            results.length == entries.length &&
            results.every((r) => r['ok'] == true),
        'files': results,
        'atomic': false,
      };
    }
    if (action == 'directory.list') {
      final directory = Directory(await path(args['path']?.toString() ?? ''));
      final list = await directory.list(followLinks: false).take(200).toList();
      return {
        'ok': true,
        'entries': [
          for (final item in list)
            {
              'path': item.path.substring(directory.path.length),
              'directory': item is Directory,
            },
        ],
      };
    }
    if (action == 'directory.create') {
      await Directory(await path(args['path'] as String))
          .create(recursive: true);
      return {'ok': true};
    }
    if (action == 'file.read') {
      final file = File(await path(args['path'] as String));
      if (await file.length() > 16 * 1024 * 1024) {
        throw const FileSystemException('Datei für direkten Editor zu groß');
      }
      final bytes = await file.readAsBytes();
      final text = utf8.decode(bytes);
      final offset = (args['offset'] as num? ?? 0).toInt().clamp(
        0,
        text.length,
      );
      final end = (offset + (args['length'] as num? ?? 8192).toInt()).clamp(
        offset,
        text.length,
      );
      return {
        'ok': true,
        'content': text.substring(offset, end),
        'sha256': sha256.convert(bytes).toString(),
        'totalCharacters': text.length,
      };
    }
    if (action == 'file.write') {
      final file = File(await path(args['path'] as String));
      final bytes = utf8.encode(args['content'] as String);
      if (bytes.length > 1024 * 1024) {
        throw const FileSystemException('Schreibabschnitt maximal 1 MiB');
      }
      if (await file.exists()) {
        final previous = await file.readAsBytes();
        if (args['expectedHash'] != sha256.convert(previous).toString()) {
          throw const FileSystemException('Konflikt: Datei zuerst lesen');
        }
        final backup = File(
          '${await path('.adis-history')}/${const Uuid().v4()}',
        );
        await backup.parent.create(recursive: true);
        await backup.writeAsBytes(previous);
      } else if (args['expectedHash'] != null) {
        throw const FileSystemException('Neue Datei erwartet keinen Hash');
      }
      await file.parent.create(recursive: true);
      final temporary = File('${file.path}.adis-${const Uuid().v4()}');
      List<int> output = bytes;
      if (args['append'] == true && await file.exists()) {
        output = [...await file.readAsBytes(), ...bytes];
      }
      await temporary.writeAsBytes(output, flush: true);
      await temporary.rename(file.path);
      return {
        'ok': true,
        'path': args['path'],
        'sha256': sha256.convert(output).toString(),
        'bytes': output.length,
      };
    }
    if (action == 'shell.exec') {
      final shell = args['shell'] == 'cmd' && Platform.isWindows
          ? 'cmd.exe'
          : Platform.isWindows
          ? 'powershell.exe'
          : '/bin/bash';
      active = await Process.start(
        shell,
        Platform.isWindows
            ? ['-Command', args['script'] as String]
            : ['-lc', args['script'] as String],
        workingDirectory: await path(''),
      );
      final process = active!;
      final out = process.stdout
          .transform(utf8.decoder)
          .fold<String>(
            "",
            (a, b) => (a + b).substring(0, (a + b).length.clamp(0, 12000)),
          );
      final err = process.stderr
          .transform(utf8.decoder)
          .fold<String>(
            "",
            (a, b) => (a + b).substring(0, (a + b).length.clamp(0, 12000)),
          );
      try {
        final code = await process.exitCode.timeout(
          Duration(
            seconds: (args['timeoutSeconds'] as num? ?? 180).toInt().clamp(
              1,
              900,
            ),
          ),
          onTimeout: () {
            process.kill();
            return -1;
          },
        );
        return {
          'ok': code == 0,
          'exitCode': code,
          'output': ('${await out}\n${await err}').substring(
            0,
            ('${await out}\n${await err}').length.clamp(0, 24000),
          ),
        };
      } finally {
        active = null;
      }
    }
    if (action == 'doctor') {
      return {
        'ok': true,
        'platform': platformName,
        'workspace': root,
        'supported': [
          'directory.list',
          'directory.create',
          'file.read',
          'file.write',
          'file.writeBatch',
          'shell.exec',
        ],
        'note': 'Andere Windows-Computer-Use/MCP-Werkzeuge sind in diesem Client noch nicht implementiert.',
      };
    }
    throw UnsupportedError(
      'Werkzeug $action ist in diesem Desktop-Client nicht implementiert. Keine Aktion ausgeführt.',
    );
  }
}

void clearBootstrap() {}

class CredentialVault {
  static const apple = MethodChannel(
    'plugins.it_nomads.com/flutter_secure_storage',
  );
  Future<bool> available() async {
    if (!Platform.isLinux) return Platform.isIOS || Platform.isMacOS;
    try {
      final probe = await Process.run('dbus-send', [
        '--session',
        '--dest=org.freedesktop.DBus',
        '--type=method_call',
        '--print-reply',
        '/org/freedesktop/DBus',
        'org.freedesktop.DBus.NameHasOwner',
        'string:org.freedesktop.secrets',
      ]).timeout(const Duration(seconds: 3));
      return probe.exitCode == 0 &&
          probe.stdout.toString().contains('boolean true');
    } catch (_) {
      return false;
    }
  }

  Future<String?> read({required String key}) async {
    if (!await available()) return null;
    if (!Platform.isLinux) {
      return apple.invokeMethod<String>('read', {
        'key': key,
        'options': <String, String>{},
      });
    }
    final result = await Process.run('secret-tool', [
      'lookup',
      'application',
      'de.adis.ai',
      'account',
      key,
    ]).timeout(const Duration(seconds: 3));
    return result.exitCode == 0 ? result.stdout.toString().trimRight() : null;
  }

  Future<void> write({required String key, required String value}) async {
    if (!await available()) {
      throw StateError('Betriebssystem-Schlüsselbund nicht aktiv');
    }
    if (!Platform.isLinux) {
      await apple.invokeMethod<void>('write', {
        'key': key,
        'value': value,
        'options': <String, String>{},
      });
      return;
    }
    final process = await Process.start('secret-tool', [
      'store',
      '--label=ADIS KI',
      'application',
      'de.adis.ai',
      'account',
      key,
    ]);
    process.stdin.write(value);
    await process.stdin.close();
    final status = await process.exitCode.timeout(
      const Duration(seconds: 3),
      onTimeout: () {
        process.kill();
        return -1;
      },
    );
    if (status != 0) throw StateError('Schlüsselbund konnte nicht speichern');
  }
}
