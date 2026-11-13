import 'package:flutter_test/flutter_test.dart';
import 'package:adis_ki/backend.dart';
import 'package:adis_ki/chat_app.dart';
import 'package:adis_ki/platform.dart';

class EmptyVault extends CredentialVault {
  @override
  Future<String?> read({required String key}) async => null;
  @override
  Future<void> write({required String key, required String value}) async {}
}

void main() {
  test('remote plaintext credentials are refused', () {
    expect(
      () => Backend('http://192.168.1.20:8443', 'secret', ''),
      throwsFormatException,
    );
  });
  test('credentials are not allowed inside URLs', () {
    expect(
      () => Backend('https://name:secret@example.com', 'secret', ''),
      throwsFormatException,
    );
  });
  testWidgets('modern client starts without exposing credentials', (
    tester,
  ) async {
    await tester.pumpWidget(AdisApp(vault: EmptyVault()));
    await tester.pump();
    expect(find.text('Große Ideen.\nDein Workspace.'), findsOneWidget);
    expect(find.text('Laptop verbinden'), findsWidgets);
  });
}
