import 'ui_language.dart';
import 'dart:convert';
import 'dart:ui' show PlatformDispatcher;

import 'package:http/http.dart' as http;

import 'platform.dart';

class Backend {
  Backend(String address, this.token, String pin)
    : base = Uri.parse(address),
      client = makeClient(pin) {
    if (base.scheme != 'https' &&
        !(base.scheme == 'http' &&
            ['localhost', '127.0.0.1'].contains(base.host))) {
      throw FormatException(ui('HTTPS erforderlich'));
    }
    if (base.userInfo.isNotEmpty || base.hasQuery || base.hasFragment) {
      throw FormatException(ui('Ungültige Backend-Adresse'));
    }
  }
  final Uri base;
  String token;
  final http.Client client;
  Uri uri(String path) => base.resolve('/api/v1$path');
  Map<String, String> get headers => {
    'Authorization': 'Bearer $token',
    'Content-Type': 'application/json',
    'Accept-Language': PlatformDispatcher.instance.locale.toLanguageTag(),
  };
  Future<dynamic> api(
    String path, {
    String method = 'GET',
    Object? body,
  }) async {
    final req = http.Request(method, uri(path))..headers.addAll(headers);
    if (body != null) req.body = jsonEncode(body);
    final response = await http.Response.fromStream(await client.send(req));
    final value = response.body.isEmpty
        ? {}
        : jsonDecode(utf8.decode(response.bodyBytes));
    if (response.statusCode >= 400) {
      throw Exception(value is Map ? value['error'] : response.statusCode);
    }
    return value;
  }

  Stream<Map<String, dynamic>> stream(
    String path,
    Map<String, dynamic> body,
  ) async* {
    final req = http.Request('POST', uri(path))
      ..headers.addAll(headers)
      ..body = jsonEncode(body);
    final response = await client.send(req);
    if (response.statusCode != 200) {
      throw Exception(await response.stream.bytesToString());
    }
    await for (final line
        in response.stream
            .transform(utf8.decoder)
            .transform(const LineSplitter())) {
      if (line.trim().isNotEmpty) {
        yield Map<String, dynamic>.from(jsonDecode(line));
      }
    }
  }

  Future<List<int>> bytes(String path) async {
    final req = http.Request('GET', uri(path))..headers.addAll(headers);
    final response = await http.Response.fromStream(await client.send(req));
    if (response.statusCode != 200) throw Exception(ui('Download fehlgeschlagen'));
    return response.bodyBytes;
  }

  Future<void> upload(String name, int length, Stream<List<int>> data) async {
    if (length > 920 * 1024 * 1024) throw Exception(ui('Maximal 920 MiB je Datei'));
    final req =
        http.StreamedRequest(
            'POST',
            uri('/files/${Uri.encodeComponent(name)}/content'),
          )
          ..headers.addAll({
            'Authorization': 'Bearer $token',
            'Content-Type': 'application/octet-stream',
          })
          ..contentLength = length;
    final pending = client.send(req);
    await req.sink.addStream(data);
    await req.sink.close();
    final response = await http.Response.fromStream(await pending);
    if (response.statusCode >= 400) throw Exception(response.body);
  }

  void close() => client.close();
}
