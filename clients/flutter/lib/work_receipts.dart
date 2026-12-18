import 'ui_language.dart';

import 'package:material_ui/material_ui.dart';
import 'package:flutter/services.dart';

/// Ignore malformed or legacy fields individually rather than losing a whole chat.
List<Map<String, dynamic>> recordList(Object? value) =>
    value is List ? value.whereType<Map<String, dynamic>>().toList() : const [];

bool hasActionId(Map item) =>
    item['id'] is String && (item['id'] as String).trim().isNotEmpty;

List<Map<String, dynamic>> chatRecords(Object? value) =>
    recordList(value).where(hasActionId).toList();

List<Map<String, dynamic>> readableSources(Object? value) =>
    recordList(value).where((entry) {
      final address = entry['url'];
      final url = address is String ? Uri.tryParse(address) : null;
      return url != null &&
          url.host.isNotEmpty &&
          (url.scheme == 'http' || url.scheme == 'https');
    }).toList();

/// Keep an orphaned execution visible when the final answer never arrived.
List<dynamic> visibleTranscript(List<dynamic> entries) {
  final summarized = entries
      .whereType<Map>()
      .where((m) => m['kind'] == 'sandbox-reply')
      .map((m) => m['executionId'])
      .whereType<String>()
      .where((id) => id.isNotEmpty)
      .toSet();
  return entries
      .whereType<Map>()
      .where(
        (m) => m['kind'] != 'sandbox-result' || !summarized.contains(m['id']),
      )
      .toList();
}

Map<String, dynamic> executionStep(Map execution, {String? started}) => {
  ...execution.cast<String, dynamic>(),
  'id': 'sandbox-execution',
  'label': execution['phase'] == 'running'
      ? ui('Befehl')
      : ui('Windows-Skript'),
  'phase': execution['phase'] == 'running' ? 'requested' : execution['phase'],
  'started': ?started,
};

class WorkReceipts extends StatelessWidget {
  const WorkReceipts({super.key, required this.steps});
  final List<Map<String, dynamic>> steps;
  @override
  Widget build(BuildContext context) {
    final children = <Widget>[];
    var first = 0;
    String? previous;
    for (var i = 0; i < steps.length; i++) {
      final step = steps[i];
      final note = step['note'];
      if (step['phase'] != 'finished' ||
          note is! String ||
          note.trim().isEmpty ||
          note == previous) {
        continue;
      }
      children.add(
        _ReceiptGroup(key: ValueKey(first), steps: steps.sublist(first, i + 1)),
      );
      children.add(
        Padding(
          padding: const EdgeInsets.symmetric(vertical: 10),
          child: SelectableText(
            note,
            style: const TextStyle(
              fontSize: 15,
              height: 1.6,
              color: Color(0xffe5e7eb),
            ),
          ),
        ),
      );
      previous = note;
      first = i + 1;
    }
    if (first < steps.length) {
      children.add(
        _ReceiptGroup(key: ValueKey(first), steps: steps.sublist(first)),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: children,
    );
  }
}

class _ReceiptGroup extends StatelessWidget {
  const _ReceiptGroup({super.key, required this.steps});
  final List<Map<String, dynamic>> steps;
  @override
  Widget build(BuildContext context) {
    final active = steps.where((s) => s['phase'] == 'requested').lastOrNull;
    final failed = steps.where((s) => s['phase'] == 'failed').length;
    final start = DateTime.tryParse(active?['started']?.toString() ?? '');
    final summary = active != null
        ? "${ui(active['label']?.toString() ?? '')} ${ui('läuft')}"
        : failed > 0
        ? "$failed ${ui('von')} ${steps.length} ${ui('fehlgeschlagen')}"
        : steps.length == 1
        ? "${ui(steps.single['label']?.toString() ?? '')} ${ui('· erledigt')}"
        : "${steps.length} ${ui('Arbeitsschritte')}";
    return ExpansionTile(
      leading: const Icon(Icons.terminal, size: 18),
      iconColor: Colors.white60,
      collapsedIconColor: Colors.white60,
      tilePadding: EdgeInsets.zero,
      childrenPadding: const EdgeInsets.only(left: 8, bottom: 8),
      shape: const Border(),
      collapsedShape: const Border(),
      title: start == null
          ? Text(summary)
          : StreamBuilder<int>(
              stream: Stream.periodic(const Duration(seconds: 1), (i) => i),
              builder: (_, snapshot) => Text(
                '$summary · ${DateTime.now().difference(start).inSeconds.clamp(0, 999999)} s',
              ),
            ),
      textColor: Colors.white70,
      collapsedTextColor: failed > 0 ? Colors.redAccent : Colors.white60,
      children: [
        for (final step in steps)
          Container(
            decoration: const BoxDecoration(
              border: Border(left: BorderSide(color: Colors.white12)),
            ),
            child: ListTile(
              dense: true,
              leading: const Icon(Icons.terminal, size: 16),
              title: Text(ui(step['label']?.toString() ?? '')),
              subtitle: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    [
                      switch (step['phase']) {
                        'finished' => ui('Erledigt'),
                        'failed' => ui('Fehler'),
                        _ => ui('Läuft'),
                      },
                      if (step['durationMs'] case final int ms when ms >= 1000)
                        '${ms ~/ 1000} s',
                    ].join(' · '),
                  ),
                  if (step['detail'] case final String detail
                      when detail.isNotEmpty)
                    SelectableText(detail),
                  if (step['script'] case final String script
                      when script.isNotEmpty)
                    SelectableText(
                      script,
                      style: const TextStyle(fontFamily: 'monospace'),
                    ),
                ],
              ),
              trailing:
                  step['phase'] == 'failed' && (step['detail'] ?? '').isNotEmpty
                  ? IconButton(
                      tooltip: ui('Fehler kopieren'),
                      icon: const Icon(Icons.copy, size: 16),
                      onPressed: () async {
                        await Clipboard.setData(
                          ClipboardData(text: step['detail']),
                        );
                        if (context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            SnackBar(content: Text(ui('Fehler kopiert'))),
                          );
                        }
                      },
                    )
                  : null,
            ),
          ),
      ],
    );
  }
}

class ResultFiles extends StatelessWidget {
  const ResultFiles({super.key, required this.files, required this.onSave});
  final List<Map<String, dynamic>> files;
  final ValueChanged<String> onSave;
  @override
  Widget build(BuildContext context) {
    final names = files
        .map((f) => f['name'])
        .whereType<String>()
        .where((s) => s.isNotEmpty)
        .toSet();
    if (names.isEmpty) return const SizedBox.shrink();
    return Container(
      margin: const EdgeInsets.only(top: 12),
      padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 10),
      decoration: BoxDecoration(
        color: const Color(0xff272c32),
        border: Border.all(color: Colors.white12),
        borderRadius: BorderRadius.circular(20),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final name in names) ...[
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 10),
              child: Row(
                children: [
                  Icon(
                    name.toLowerCase().endsWith('.apk')
                        ? Icons.android
                        : Icons.insert_drive_file_outlined,
                    color: const Color(0xff66e9d8),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      name,
                      style: const TextStyle(
                        fontWeight: FontWeight.w600,
                        fontSize: 16,
                      ),
                    ),
                  ),
                ],
              ),
            ),
            if (name.toLowerCase().endsWith('.apk'))
              FilledButton.icon(
                style: FilledButton.styleFrom(
                  backgroundColor: const Color(0xffe6eef4),
                  foregroundColor: const Color(0xff22262b),
                ),
                onPressed: () => onSave(name),
                icon: const Icon(Icons.download),
                label: Text(ui('APK herunterladen')),
              )
            else
              OutlinedButton.icon(
                onPressed: () => onSave(name),
                icon: const Icon(Icons.download),
                label: Text(
                  name.toLowerCase().endsWith('.zip')
                      ? ui('ZIP herunterladen')
                      : ui('Herunterladen'),
                ),
              ),
          ],
        ],
      ),
    );
  }
}
