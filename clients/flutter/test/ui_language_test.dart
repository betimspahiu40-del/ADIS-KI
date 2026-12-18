import 'dart:ui';

import 'package:adis_ki/ui_language.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test(
    'on-device display catalogs support language changes and fallback',
    () async {
      expect(languageId(const Locale('zh', 'TW')), 'zh-hant');
      expect(languageId(const Locale('nb', 'NO')), 'no');
      await loadInterface(const Locale('en', 'GB'));
      expect(ui('Einstellungen'), 'Settings');
      expect(
        ui('Große Ideen.\nDein Workspace.'),
        'Big ideas.\nYour workspace.',
      );
      expect(ui('Mittel'), 'Medium');
      expect(ui('Geschätzt'), 'Estimated');
      expect(ui('  Senden '), '  Send ');
      expect(ui('file.write'), 'file.write');
      await loadInterface(const Locale('fr', 'FR'));
      expect(ui('Einstellungen'), 'Paramètres');
      await loadInterface(const Locale('ar'));
      expect(ui('Einstellungen'), 'الإعدادات');
      expect(rightToLeft, isTrue);
      await loadInterface(const Locale('de', 'DE'));
      expect(ui('Einstellungen'), 'Einstellungen');
      expect(rightToLeft, isFalse);
    },
  );
}
