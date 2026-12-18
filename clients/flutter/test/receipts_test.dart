import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:adis_ki/work_receipts.dart';

void main() {
  test(
    'Incomplete historical chats retain readable rows and skip invalid actions',
    () {
      final messages = [
        null,
        true,
        {'role': 'user', 'content': 'hello'},
        {'role': 'assistant'},
      ];
      expect(visibleTranscript(messages), messages.skip(2).toList());
      expect(recordList('legacy'), isEmpty);
      expect(
        recordList([
          null,
          'text',
          {'name': 'file.apk'},
        ]),
        hasLength(1),
      );
      expect(
        chatRecords([
          null,
          {'title': 'old'},
          {'id': ' '},
          {'id': 'ok'},
        ]).single['id'],
        'ok',
      );
      expect(hasActionId({'status': 'pending'}), isFalse);
      expect(
        readableSources([
          null,
          {'url': 'file:///x'},
          {'url': 'https://example.test/'},
        ]),
        hasLength(1),
      );
    },
  );

  test(
    'An execution is folded only when its matching final message exists',
    () {
      final first = {'kind': 'sandbox-result', 'id': 'first'};
      final other = {'kind': 'sandbox-result', 'id': 'other'};
      final summary = {'kind': 'sandbox-reply', 'executionId': 'first'};
      expect(visibleTranscript([first, other]), [first, other]);
      expect(visibleTranscript([first, other, summary]), [other, summary]);
      expect(
        visibleTranscript([
          first,
          {'role': 'user', 'executionId': 'first'},
        ]).first,
        first,
      );
    },
  );
  test('An executing command keeps its script and duration', () {
    final command = executionStep({
      'phase': 'running',
      'script': 'Get-Date',
    }, started: '2026-01-02T00:00:00Z');
    expect(command['phase'], 'requested');
    expect(command['script'], 'Get-Date');
    expect(command['started'], '2026-01-02T00:00:00Z');
    expect(
      executionStep({'phase': 'finished', 'durationMs': 1234})['durationMs'],
      1234,
    );
  });
  testWidgets('Only unique confirmed progress appears between tool groups', (
    tester,
  ) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: WorkReceipts(
            steps: [
              {'phase': 'finished', 'label': 'Lesen'},
              {
                'phase': 'finished',
                'label': 'Schreiben',
                'note': 'App gespeichert',
              },
              {
                'phase': 'finished',
                'label': 'Schreiben',
                'note': 'App gespeichert',
              },
              {'phase': 'failed', 'label': 'Prüfen', 'note': 'Nicht bestätigt'},
            ],
          ),
        ),
      ),
    );
    expect(find.text('App gespeichert'), findsOneWidget);
    expect(find.text('Nicht bestätigt'), findsNothing);
    expect(find.byType(ExpansionTile), findsNWidgets(2));
  });
  testWidgets('Only existing files are downloadable under the supplied names', (
    tester,
  ) async {
    final saved = <String>[];
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: ResultFiles(
            files: const [
              {'name': 'Adiso.apk'},
              {'name': 'Adiso.zip'},
            ],
            onSave: saved.add,
          ),
        ),
      ),
    );
    await tester.tap(find.text('APK herunterladen'));
    await tester.tap(find.text('ZIP herunterladen'));
    expect(saved, ['Adiso.apk', 'Adiso.zip']);
  });
  testWidgets('Failure receipts expand and expose the detail', (tester) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: WorkReceipts(
            steps: [
              {'phase': 'failed', 'label': 'Test', 'detail': 'Keine Datei'},
            ],
          ),
        ),
      ),
    );
    await tester.tap(find.text('1 von 1 fehlgeschlagen'));
    await tester.pumpAndSettle();
    expect(find.text('Keine Datei'), findsOneWidget);
    expect(find.byTooltip('Fehler kopieren'), findsOneWidget);
  });
}
