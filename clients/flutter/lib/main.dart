import 'ui_language.dart';

import 'package:material_ui/material_ui.dart';

import 'chat_app.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  await loadInterface(WidgetsBinding.instance.platformDispatcher.locale);
  runApp(const AdisApp());
}
