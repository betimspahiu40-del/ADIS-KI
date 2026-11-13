import 'package:web/web.dart' as web;
import 'package:http/http.dart' as http;

bool get localDesktop => false;
String get platformName => 'Web';
http.Client makeClient(String pin) => http.Client();

class Workspace {
  Workspace(this.root);
  final String root;
  Future<Map<String, dynamic>> execute(
    String action,
    Map<String, dynamic> args,
  ) async => throw UnsupportedError(
    'Lokale Desktop-Werkzeuge stehen im Browser nicht bereit.',
  );
  void stop() {}
}

void clearBootstrap() => web.window.history.replaceState(
  web.window.history.state,
  "",
  web.window.location.pathname,
);

class CredentialVault {
  Future<String?> read({required String key}) async =>
      web.window.localStorage.getItem(key);
  Future<void> write({required String key, required String value}) async {
    web.window.localStorage.setItem(key, value);
  }
}
