import 'package:material_ui/material_ui.dart';
import 'package:flutter/services.dart';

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
      .where(
        (m) =>
            m is! Map ||
            m['kind'] != 'sandbox-result' ||
            !summarized.contains(m['id']),
      )
      .toList();
}

Map<String, dynamic> executionStep(Map execution, {String? started}) => {
  ...execution.cast<String, dynamic>(),
  'id': 'sandbox-execution',
  'label': execution['phase'] == 'running' ? 'Befehl' : 'Windows-Skript',
  'phase': execution['phase'] == 'running' ? 'requested' : execution['phase'],
  if (started != null) 'started': started,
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
          note == previous)
        continue;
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
    if (first < steps.length)
      children.add(
        _ReceiptGroup(key: ValueKey(first), steps: steps.sublist(first)),
      );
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
        ? "${active['label']} läuft"
        : failed > 0
        ? '$failed von ${steps.length} fehlgeschlagen'
        : steps.length == 1
        ? "${steps.single['label']} · erledigt"
        : '${steps.length} Arbeitsschritte';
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
              title: Text(step['label'] ?? ''),
              subtitle: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    [
                      switch (step['phase']) {
                        'finished' => 'Erledigt',
                        'failed' => 'Fehler',
                        _ => 'Läuft',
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
                      tooltip: 'Fehler kopieren',
                      icon: const Icon(Icons.copy, size: 16),
                      onPressed: () async {
                        await Clipboard.setData(
                          ClipboardData(text: step['detail']),
                        );
                        if (context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            const SnackBar(content: Text('Fehler kopiert')),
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
                label: const Text('APK herunterladen'),
              )
            else
              OutlinedButton.icon(
                onPressed: () => onSave(name),
                icon: const Icon(Icons.download),
                label: Text(
                  name.toLowerCase().endsWith('.zip')
                      ? 'ZIP herunterladen'
                      : 'Herunterladen',
                ),
              ),
          ],
        ],
      ),
    );
  }
}
