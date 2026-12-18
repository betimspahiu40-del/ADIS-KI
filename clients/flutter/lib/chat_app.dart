import 'ui_language.dart';

import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_markdown/flutter_markdown.dart';
import 'package:file_selector/file_selector.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:uuid/uuid.dart';

import 'backend.dart';
import 'work_receipts.dart';
import 'platform.dart';

class AdisApp extends StatefulWidget {
  const AdisApp({super.key, this.vault});
  final CredentialVault? vault;
  @override
  State<AdisApp> createState() => _AdisAppState();
}

class _AdisAppState extends State<AdisApp> with WidgetsBindingObserver {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  Future<void> didChangeLocales(List<Locale>? locales) async {
    if (locales == null || locales.isEmpty) return;
    await loadInterface(locales.first);
    if (mounted) setState(() {});
  }

  @override
  Widget build(BuildContext context) => MaterialApp(
    builder: (_, child) => Directionality(
      textDirection: rightToLeft ? TextDirection.rtl : TextDirection.ltr,
      child: child!,
    ),
    debugShowCheckedModeBanner: false,
    title: 'ADIS KI',
    theme: ThemeData(
      brightness: Brightness.dark,
      useMaterial3: true,
      fontFamilyFallback: const ["NotoSansSymbols", "NotoSansSymbols2"],
      scaffoldBackgroundColor: const Color(0xff101217),
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xff65ddbf),
        brightness: Brightness.dark,
      ),
    ),
    home: ChatHome(vault: widget.vault),
  );
}

class ChatHome extends StatefulWidget {
  const ChatHome({super.key, this.vault});
  final CredentialVault? vault;
  @override
  State<ChatHome> createState() => _ChatHomeState();
}

class _ChatHomeState extends State<ChatHome> {
  final input = TextEditingController();
  late final CredentialVault storage = widget.vault ?? CredentialVault();
  Backend? backend;
  List<dynamic> chats = [], messages = [], models = [], attachments = [];
  final transcript = ScrollController();
  final liveSteps = <String, Map<String, dynamic>>{};
  String? chat;
  String model = '',
      partial = '',
      activity = '',
      effort = 'medium',
      speed = 'normal',
      session = '',
      project = '';
  Map<String, dynamic>? usage;
  bool busy = false, polling = false;
  Timer? retry;
  int connectionAttempt = 0, selection = 0, missed = 0;
  bool restoring = false;
  bool unavailable = false;

  void scheduleCheck() {
    retry?.cancel();
    if (!mounted) return;
    final seconds = missed == 0 ? 25 : [0, 3, 6, 12, 20][missed.clamp(1, 4)];
    retry = Timer(Duration(seconds: seconds), () async {
      if (!mounted) return;
      final active = backend;
      if (busy || restoring) {
        scheduleCheck();
        return;
      }
      if (active == null) {
        await restore();
        return;
      }
      try {
        await active.api('/health').timeout(const Duration(seconds: 9));
        if (!mounted || active != backend) return;
        missed = 0;
        if (unavailable) {
          if (!busy) await refresh();
          if (mounted && active == backend) setState(() => unavailable = false);
        }
      } catch (_) {
        if (!mounted || active != backend) return;
        missed++;
        if (!unavailable) setState(() => unavailable = true);
      }
      scheduleCheck();
    });
  }

  Workspace? workspace;
  @override
  void initState() {
    super.initState();
    unawaited(restore());
  }

  void note(String text) {
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
    }
  }

  Future<void> guarded(Future<void> Function() task) async {
    try {
      await task();
    } catch (e) {
      note(e.toString());
    }
  }

  Future<void> restore() async {
    if (restoring || !mounted || backend != null) return;
    restoring = true;
    final initial = connectionAttempt;
    try {
      final saved = await storage.read(key: 'adis-connection');
      if (!mounted || initial != connectionAttempt) return;
      if (saved != null) {
        try {
          final c = jsonDecode(saved);
          await connect(c['url'], c['token'], c['pin'], remember: false);
          if (kIsWeb && mounted) clearBootstrap();
          return;
        } catch (_) {
          if (!mounted || backend != null) return;
          missed++;
          setState(() => unavailable = true);
          scheduleCheck();
        }
      }
      // A one-time exchange is never repeated by the reconnect timer.
      if (kIsWeb && Uri.base.fragment.startsWith('code=')) {
        final grant = Uri.splitQueryString(Uri.base.fragment)['code'];
        clearBootstrap();
        if (grant != null) {
          var installation = await storage.read(key: 'adis-installation');
          installation ??= const Uuid().v4();
          await storage.write(key: 'adis-installation', value: installation);
          final c = Backend(Uri.base.origin, '', '');
          try {
            final paired = await c
                .api(
                  '/pair',
                  method: 'POST',
                  body: {
                    'code': grant,
                    'installationId': installation,
                    'deviceName': 'ADIS KI Web',
                  },
                )
                .timeout(const Duration(seconds: 15));
            if (mounted && backend == null) {
              await connect(Uri.base.origin, paired['token'], '');
            }
          } finally {
            c.close();
          }
        }
      }
    } catch (e) {
      note(ui('Verbindung fehlgeschlagen'));
    } finally {
      restoring = false;
    }
  }

  Future<void> connect(
    String url,
    String token,
    String pin, {
    bool remember = true,
  }) async {
    final attempt = ++connectionAttempt;
    final candidate = Backend(url, token, pin);
    try {
      final health = await candidate
          .api('/health')
          .timeout(const Duration(seconds: 9));
      final settings = await candidate
          .api('/settings')
          .timeout(const Duration(seconds: 10));
      final list = await candidate
          .api('/chats')
          .timeout(const Duration(seconds: 15));
      if (!mounted || attempt != connectionAttempt || busy) return;
      if (health is! Map || settings is! Map || list is! List) {
        throw FormatException(ui('Verbindung fehlgeschlagen'));
      }
      if (health['ollama'] != true) {
        note(ui('Backend verbunden · Modellserver noch nicht bereit'));
      }
      final previous = backend;
      setState(() {
        backend = candidate;
        model = settings['model']?.toString() ?? '';
        effort = settings['reasoningLevel']?.toString() ?? 'medium';
        chats = chatRecords(list);
        models = [];
        unavailable = false;
        missed = 0;
      });
      previous?.close();
      scheduleCheck();
      unawaited(loadModels(candidate));
      if (remember) {
        try {
          await storage.write(
            key: 'adis-connection',
            value: jsonEncode({'url': url, 'token': token, 'pin': pin}),
          );
        } catch (_) {
          note(
            ui(
              'Schlüsselbund nicht verfügbar. Verbindung gilt für diese Sitzung.',
            ),
          );
        }
      }
    } finally {
      if (backend != candidate) candidate.close();
    }
  }

  Future<void> loadModels(Backend source) async {
    try {
      final hub = await source
          .api('/models')
          .timeout(const Duration(seconds: 20));
      if (mounted && source == backend && hub is Map) {
        setState(
          () =>
              models = recordList(hub['models'])
                  .where((m) => m['name'] is String)
                  .toList(),
        );
      }
    } catch (_) {
      /* Optional model discovery cannot block a conversation. */
    }
  }

  Future<void> refresh() async {
    final active = backend;
    if (active == null) return;
    final list = await active
        .api('/chats')
        .timeout(const Duration(seconds: 15));
    if (list is List && mounted && active == backend) {
      setState(() => chats = chatRecords(list));
    }
  }

  Future<void> setup() async {
    final url = TextEditingController(
      text: kIsWeb ? Uri.base.origin : 'https://',
    );
    final pin = TextEditingController();
    final code = TextEditingController();
    final token = TextEditingController();
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(ui('Deinen Laptop verbinden')),
        content: SizedBox(
          width: 430,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  ui(
                    'Tailscale einschalten. Einen eigenen Kopplungscode oder dein Gerätetoken verwenden.',
                  ),
                ),
                TextField(
                  controller: url,
                  decoration: InputDecoration(
                    labelText: ui('HTTPS-Backend-Adresse'),
                  ),
                ),
                TextField(
                  controller: pin,
                  decoration: InputDecoration(
                    labelText: ui('Zertifikat SHA-256'),
                  ),
                ),
                TextField(
                  controller: code,
                  obscureText: true,
                  decoration: InputDecoration(
                    labelText: ui('Einmaliger Kopplungscode'),
                  ),
                ),
                TextField(
                  controller: token,
                  obscureText: true,
                  decoration: InputDecoration(
                    labelText: ui('Oder vorhandenes Gerätetoken'),
                  ),
                ),
              ],
            ),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text(ui('Abbrechen')),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text(ui('Verbinden')),
          ),
        ],
      ),
    );
    if (yes != true) return;
    var credential = token.text.trim();
    if (credential.isEmpty) {
      final c = Backend(url.text.trim(), '', pin.text);
      final paired = await c.api(
        '/pair',
        method: 'POST',
        body: {
          'code': code.text.trim(),
          'installationId': const Uuid().v4(),
          'deviceName': 'ADIS KI $platformName',
        },
      );
      credential = paired['token'];
      c.close();
    }
    await connect(url.text.trim(), credential, pin.text);
    note(ui('Verbunden'));
  }

  Future<void> openChat(String id) async {
    final source = backend;
    if (busy || !mounted || source == null) return;
    final requested = ++selection;
    final c = await source.api('/chats/$id');
    if (mounted &&
        source == backend &&
        !busy &&
        requested == selection &&
        c is Map &&
        (c['id'] == null || c['id'] == id) &&
        c['messages'] is List) {
      setState(() {
        chat = id;
        messages = visibleTranscript(c['messages'] as List);
        usage = c['contextUsage'] is Map<String, dynamic>
            ? c['contextUsage']
            : null;
        partial = '';
      });
    }
  }

  Future<void> chooseProject() async {
    final path = await getDirectoryPath(
      confirmButtonText: ui('Projekt freigeben'),
    );
    if (path == null) return;
    if (session.isNotEmpty) {
      await backend!.api('/desktop/session/$session', method: 'DELETE');
    }
    project = path;
    workspace = Workspace(path);
    session = const Uuid().v4();
    await backend!.api(
      '/desktop/session',
      method: 'POST',
      body: {'sessionId': session},
    );
    if (mounted) setState(() {});
    if (!polling) unawaited(poll());
  }

  Future<void> poll() async {
    polling = true;
    try {
      while (mounted && session.isNotEmpty) {
        final id = session;
        final response = await backend!.api('/desktop/session/$id/poll');
        final command = response['command'];
        if (command != null) {
          final r = command['arguments'];
          final action = r['action'] as String;
          final args = Map<String, dynamic>.from(r['arguments']);
          Map<String, dynamic> result;
          try {
            if (!busy) throw StateError(ui('Kein aktiver Auftrag'));
            if (!['directory.list', 'file.read', 'doctor'].contains(action)) {
              if (!mounted) break;
              final yes = await showDialog<bool>(
                context: context,
                builder: (ctx) => AlertDialog(
                  title: Text('${ui('Lokale Aktion')} · $action'),
                  content: SizedBox(
                    width: 600,
                    child: SingleChildScrollView(
                      child: SelectableText(
                        '$project\n\n${const JsonEncoder.withIndent('  ').convert(args)}',
                      ),
                    ),
                  ),
                  actions: [
                    TextButton(
                      onPressed: () => Navigator.pop(ctx, false),
                      child: Text(ui('Ablehnen')),
                    ),
                    FilledButton(
                      onPressed: () => Navigator.pop(ctx, true),
                      child: Text(ui('Einmal ausführen')),
                    ),
                  ],
                ),
              );
              if (yes != true) throw StateError(ui('Vom Nutzer abgelehnt'));
            }
            result = await workspace!.execute(action, args);
          } catch (e) {
            result = {'ok': false, 'error': e.toString()};
          }
          await backend!.api(
            '/desktop/session/$id/result',
            method: 'POST',
            body: {
              'commandId': command['id'],
              'ok': result['ok'] == true,
              'output': jsonEncode(result),
            },
          );
        }
        await Future<void>.delayed(const Duration(milliseconds: 650));
      }
    } catch (e) {
      if (mounted) note("${ui('Verbindung unterbrochen')} · $e");
      session = '';
    } finally {
      polling = false;
    }
  }

  Future<void> send() async {
    if (busy || input.text.trim().isEmpty) return;
    var text = input.text.trim();
    if (text == '/help') {
      note(
        '/fast · /fastdai · /normal · /new · /files · /plan <Aufgabe> · /review <Aufgabe>',
      );
      input.clear();
      return;
    }
    if (text == '/new') {
      newChat();
      input.clear();
      return;
    }
    if (text == '/files') {
      input.clear();
      await files();
      return;
    }
    if (text == '/normal') {
      setState(() => speed = 'normal');
      input.clear();
      note(ui('Standard angewendet'));
      return;
    }
    for (final command in ['/fastdai', '/fast']) {
      if (text == command || text.startsWith('$command ')) {
        speed = command.substring(1);
        text = text.substring(command.length).trim();
        note(ui('Angewendet · nur nächster Auftrag'));
        if (text.isEmpty) {
          setState(() {});
          input.clear();
          return;
        }
        break;
      }
    }
    if (text.startsWith('/plan ')) {
      text =
          'Erstelle einen vollständigen Projektplan, noch keine Dateien ändern. ${text.substring(6)}';
    }
    if (text.startsWith('/review ')) {
      text =
          'Prüfe echte Projektdateien und Tests, noch keine Dateien ändern. ${text.substring(8)}';
    }
    if (backend == null) {
      await setup();
      return;
    }
    if (localDesktop && session.isEmpty) {
      await chooseProject();
      if (session.isEmpty) return;
    }
    chat ??= (await backend!.api(
      '/chats',
      method: 'POST',
      body: {'title': text.substring(0, text.length.clamp(0, 70))},
    ))['id'];
    final selected = List<dynamic>.from(attachments);
    setState(() {
      busy = true;
      partial = '';
      activity = ui('Auftrag wird vorbereitet …');
      usage = null;
      liveSteps.clear();
      messages = [
        ...messages,
        {'role': 'user', 'content': text},
      ];
      attachments = [];
    });
    input.clear();
    try {
      await consume('/chats/$chat/message', {
        'content': text,
        'model': model,
        'reasoningLevel': effort,
        'speedMode': speed,
        'attachments': selected,
        if (localDesktop) 'desktopSession': session,
        if (localDesktop) 'desktopReasoning': effort,
        if (localDesktop)
          'projectContext': jsonEncode({
            'project': project,
            'platform': platformName,
            'availableTools': [
              'directory.list',
              'directory.create',
              'file.read',
              'file.write',
              'file.writeBatch',
              'shell.exec',
              'doctor',
            ],
            'context': 'Lokales Desktop-Projekt. Kein Container, keine Windows-Sandbox. Andere Werkzeuge nicht als verfügbar behaupten.',
          }),
      });
    } finally {
      if (mounted) {
        setState(() {
          busy = false;
          speed = 'normal';
          partial = '';
          activity = '';
        });
      }
      await openChat(chat!);
      await refresh();
    }
  }

  Future<void> consume(String path, Map<String, dynamic> body) async {
    var completed = false;
    String? error;
    String? executionStarted;
    body.putIfAbsent('requestId', () => const Uuid().v4());
    followTranscript(force: true);
    await for (final event in backend!.stream(path, body)) {
      if (!mounted) return;
      setState(() {
        partial += event['delta'] ?? '';
        activity = event['activity'] ?? activity;
        usage = event['contextUsage'] ?? usage;
        if (event['execution'] case final Map execution) {
          executionStarted ??= DateTime.now().toUtc().toIso8601String();
          liveSteps['sandbox-execution'] = executionStep(
            execution,
            started: executionStarted,
          );
          if (event['activity'] == null) activity = '';
        }
        final step = event['workStep'];
        if (step is Map<String, dynamic> && step['id'] is String) {
          liveSteps[step['id']] = step;
          if (liveSteps.length > 16) liveSteps.remove(liveSteps.keys.first);
        }
      });
      followTranscript();
      if (event['notice'] != null) note(event['notice']);
      if (event['error'] != null) error = event['error'];
      if (event['done'] == true) completed = true;
    }
    if (error != null) throw Exception(error);
    if (!completed) {
      throw Exception(
        ui('Antwort unterbrochen. Verlauf bleibt auf dem Backend erhalten.'),
      );
    }
  }

  Future<void> stop() async {
    workspace?.stop();
    if (chat != null) await backend!.api('/chats/$chat/cancel', method: 'POST');
  }

  void newChat() {
    if (busy) return;
    setState(() {
      selection++;
      chat = null;
      messages = [];
      usage = null;
      speed = 'normal';
    });
  }

  Future<void> download(String name) async {
    if (name.isEmpty ||
        name.contains('/') ||
        name.contains('\\') ||
        name == '..') {
      throw FormatException(ui('Ungültiger Dateiname'));
    }
    final location = kIsWeb ? null : await getSaveLocation(suggestedName: name);
    if (!kIsWeb && location == null) return;
    final bytes = await backend!.bytes('/files/${Uri.encodeComponent(name)}');
    await XFile.fromData(
      Uint8List.fromList(bytes),
      name: name,
    ).saveTo(location?.path ?? name);
    note(kIsWeb ? ui('Download gestartet') : ui('Datei gespeichert'));
  }

  Future<void> upload() async {
    final picked = await openFile();
    if (picked == null) return;
    final name =
        '${DateTime.now().millisecondsSinceEpoch}-${picked.name.replaceAll(RegExp('[^a-zA-Z0-9._-]'), '_')}';
    await backend!.upload(name, await picked.length(), picked.openRead());
    setState(() => attachments.add(name));
  }

  Future<void> files() async {
    if (backend == null) return;
    final items = await backend!.api('/files') as List;
    if (!mounted) return;
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(ui('Workspace-Dateien')),
        content: SizedBox(
          width: 620,
          height: 430,
          child: ListView(
            children: [
              for (final f in items)
                ListTile(
                  title: Text(f['name']),
                  subtitle: Text('${f['size']} Bytes'),
                  trailing: IconButton(
                    icon: const Icon(Icons.download),
                    onPressed: () => guarded(() => download(f['name'])),
                  ),
                ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: Text(ui('Schließen')),
          ),
        ],
      ),
    );
  }

  Future<void> sandbox(Map a) async {
    if (localDesktop || busy) return;
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(ui('Skript prüfen')),
        content: SizedBox(
          width: 650,
          child: SingleChildScrollView(
            child: SelectableText(a['script'] ?? ''),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: Text(ui('Abbrechen')),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text(ui('Ausführen')),
          ),
        ],
      ),
    );
    if (yes != true || !mounted || busy) return;
    setState(() {
      busy = true;
      partial = '';
      activity = ui('Skript wird vorbereitet …');
      liveSteps.clear();
    });
    try {
      await consume('/chats/$chat/sandbox/stream', {'approvalId': a['id']});
    } finally {
      if (mounted) {
        setState(() {
          busy = false;
          partial = '';
          activity = '';
          liveSteps.clear();
        });
        await openChat(chat!);
      }
    }
  }

  @override
  void dispose() {
    connectionAttempt++;
    retry?.cancel();
    polling = false;
    workspace?.stop();
    backend?.close();
    transcript.dispose();
    input.dispose();
    super.dispose();
  }

  Widget sidebar() => SafeArea(
    child: Column(
      children: [
        const Padding(
          padding: EdgeInsets.all(26),
          child: Row(
            children: [
              Icon(Icons.auto_awesome, color: Color(0xff65ddbf)),
              SizedBox(width: 12),
              Text(
                'ADIS KI',
                style: TextStyle(fontSize: 23, fontWeight: FontWeight.bold),
              ),
            ],
          ),
        ),
        FilledButton.tonalIcon(
          onPressed: busy ? null : newChat,
          icon: const Icon(Icons.add),
          label: Text(ui('Neue Aufgabe')),
        ),
        const SizedBox(height: 18),
        Expanded(
          child: ListView(
            children: [
              for (final c in chats)
                ListTile(
                  selected: c['id'] == chat,
                  title: Text(
                    c['title']?.toString() ?? ui('Chat'),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                  leading: const Icon(Icons.chat_bubble_outline, size: 17),
                  onTap: () => guarded(() => openChat(c['id'])),
                ),
            ],
          ),
        ),
        if (localDesktop)
          ListTile(
            leading: const Icon(Icons.folder_open),
            title: Text(
              project.isEmpty ? ui('Projekt öffnen') : project.split('/').last,
            ),
            onTap: backend == null || busy
                ? null
                : () => guarded(chooseProject),
          ),
        ListTile(
          leading: const Icon(Icons.storage),
          title: Text(ui('Dateien')),
          onTap: () => guarded(files),
        ),
        ListTile(
          leading: const Icon(Icons.settings_outlined),
          title: Text(
            unavailable
                ? ui('Verbindung wird wiederhergestellt')
                : backend == null
                ? ui('Laptop verbinden')
                : "${ui('Verbunden')} · $platformName",
          ),
          onTap: busy ? null : () => guarded(setup),
        ),
        const SizedBox(height: 14),
      ],
    ),
  );
  Future<void> effortDialog() async {
    const levels = ['light', 'medium', 'high', 'ultra'];
    final labels = [ui('Leicht'), ui('Mittel'), ui('Hoch'), ui('Ultra')];
    await showDialog<void>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, update) {
          final index = levels.indexOf(effort).clamp(0, 3);
          return AlertDialog(
            backgroundColor: const Color(0xff292a2d),
            content: SizedBox(
              width: 280,
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Row(
                    children: [
                      const Icon(Icons.bolt),
                      Expanded(
                        child: Column(
                          children: [
                            Text(
                              labels[index],
                              style: const TextStyle(
                                color: Color(0xff62a8ff),
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                            Text(model, style: const TextStyle(fontSize: 12)),
                          ],
                        ),
                      ),
                      IconButton(
                        onPressed: () {
                          setState(() => effort = 'medium');
                          update(() {});
                        },
                        icon: const Icon(Icons.restart_alt),
                      ),
                    ],
                  ),
                  Slider(
                    value: index.toDouble(),
                    min: 0,
                    max: 3,
                    divisions: 3,
                    activeColor: const Color(0xff3986fa),
                    thumbColor: Colors.white,
                    onChanged: (v) {
                      setState(() => effort = levels[v.round()]);
                      update(() {});
                    },
                  ),
                  Row(
                    mainAxisAlignment: MainAxisAlignment.spaceBetween,
                    children: [Text(ui('Leicht')), Text(ui('Ultra'))],
                  ),
                ],
              ),
            ),
          );
        },
      ),
    );
  }

  Widget bubble(Map m) => Align(
    alignment: m['role'] == 'user'
        ? Alignment.centerRight
        : Alignment.centerLeft,
    child: Container(
      constraints: const BoxConstraints(maxWidth: 840),
      margin: const EdgeInsets.only(bottom: 26),
      padding: const EdgeInsets.all(22),
      decoration: BoxDecoration(
        color: m['role'] == 'user'
            ? const Color(0xff0c203c)
            : Colors.transparent,
        borderRadius: BorderRadius.circular(24),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (m['role'] != 'user')
            const Padding(
              padding: EdgeInsets.only(bottom: 12),
              child: Text(
                '✦ ADIS KI',
                style: TextStyle(
                  color: Color(0xff65ddbf),
                  fontWeight: FontWeight.bold,
                ),
              ),
            ),
          if (recordList(m['workSteps']).isNotEmpty || m['execution'] is Map)
            WorkReceipts(
              steps: [
                ...recordList(m['workSteps']),
                if (m['execution'] case final Map execution)
                  executionStep(execution),
              ],
            ),
          MarkdownBody(
            styleSheet: MarkdownStyleSheet(
              p: const TextStyle(
                color: Color(0xffe5e7eb),
                fontSize: 15,
                height: 1.6,
              ),
              h1: const TextStyle(
                color: Colors.white,
                fontSize: 28,
                fontWeight: FontWeight.bold,
              ),
              h2: const TextStyle(
                color: Colors.white,
                fontSize: 24,
                fontWeight: FontWeight.bold,
              ),
              h3: const TextStyle(
                color: Colors.white,
                fontSize: 20,
                fontWeight: FontWeight.bold,
              ),
              h4: const TextStyle(
                color: Colors.white,
                fontSize: 18,
                fontWeight: FontWeight.bold,
              ),
              h5: const TextStyle(
                color: Colors.white,
                fontSize: 16,
                fontWeight: FontWeight.bold,
              ),
              h6: const TextStyle(
                color: Colors.white,
                fontSize: 15,
                fontWeight: FontWeight.bold,
              ),
              code: const TextStyle(
                color: Color(0xff9de3cf),
                fontFamily: 'monospace',
                fontSize: 13,
              ),
              blockquote: const TextStyle(color: Color(0xffc3cbd7)),
              listBullet: const TextStyle(color: Color(0xffe5e7eb)),
              tableBody: const TextStyle(color: Color(0xffe5e7eb)),
              a: const TextStyle(color: Color(0xff7db4ff)),
              codeblockDecoration: BoxDecoration(
                color: const Color(0xff101217),
                borderRadius: BorderRadius.circular(12),
              ),
            ),
            data: m['content']?.toString() ?? '',
            selectable: true,
            onTapLink: (text, url, title) {
              if (url != null &&
                  ['http', 'https'].contains(Uri.tryParse(url)?.scheme)) {
                launchUrl(Uri.parse(url));
              }
            },
          ),
          if (m['activity'] case final String text when text.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 14),
              child: Text(text, style: const TextStyle(color: Colors.white70)),
            ),
          if (m['artifacts'] is List)
            ResultFiles(
              files: recordList(m['artifacts']),
              onSave: (name) => guarded(() => download(name)),
            ),
          if (!localDesktop)
            for (final a in recordList(m['approvals']))
              if (a['status'] == 'pending' && hasActionId(a))
                OutlinedButton.icon(
                  onPressed: busy ? null : () => guarded(() => sandbox(a)),
                  icon: const Icon(Icons.terminal),
                  label: Text(ui('Sandbox-Skript prüfen')),
                )
              else if (a['status'] == 'failed' && a['error'] is String)
                SelectableText(
                  a['error'],
                  style: const TextStyle(color: Colors.redAccent),
                ),
          if (readableSources(m['sources']).isNotEmpty)
            ExpansionTile(
              title: Text(ui('Quellen')),
              children: [
                for (final source in readableSources(m['sources']))
                  ListTile(
                    title: Text(source['title']?.toString() ?? source['url']),
                    onTap: () => launchUrl(Uri.parse(source['url'])),
                  ),
              ],
            ),
        ],
      ),
    ),
  );
  void followTranscript({bool force = false}) {
    if (!force &&
        transcript.hasClients &&
        transcript.position.extentAfter > 96) {
      return;
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted &&
          transcript.hasClients &&
          !transcript.position.isScrollingNotifier.value) {
        transcript.jumpTo(transcript.position.maxScrollExtent);
      }
    });
  }

  Widget conversation() => Expanded(
    child: messages.isEmpty && !busy
        ? Center(
            child: Padding(
              padding: const EdgeInsets.all(30),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(
                    Icons.auto_awesome,
                    size: 44,
                    color: Color(0xff65ddbf),
                  ),
                  const SizedBox(height: 26),
                  Text(
                    ui('Große Ideen.\nDein Workspace.'),
                    style: const TextStyle(
                      fontSize: 42,
                      fontWeight: FontWeight.w700,
                      height: 1.15,
                    ),
                  ),
                  const SizedBox(height: 18),
                  Text(
                    ui('Denken, entwickeln und gemeinsam weiterbauen.'),
                    style: TextStyle(color: Colors.white54),
                  ),
                  const SizedBox(height: 24),
                  if (backend == null)
                    FilledButton(
                      onPressed: () => guarded(setup),
                      child: Text(ui('Laptop verbinden')),
                    ),
                ],
              ),
            ),
          )
        : ListView(
            controller: transcript,
            padding: const EdgeInsets.all(24),
            children: [
              for (final m in messages) bubble(Map.from(m)),
              if (busy)
                bubble({
                  'role': 'assistant',
                  'content': partial,
                  'activity': activity,
                  'workSteps': liveSteps.values.toList(),
                }),
            ],
          ),
  );
  Widget composer() => Padding(
    padding: const EdgeInsets.fromLTRB(18, 6, 18, 16),
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Container(
          decoration: BoxDecoration(
            color: const Color(0xff1c2028),
            borderRadius: BorderRadius.circular(26),
            border: Border.all(color: const Color(0xff343b47)),
          ),
          padding: const EdgeInsets.all(12),
          child: Column(
            children: [
              TextField(
                controller: input,
                minLines: 1,
                maxLines: 7,
                decoration: InputDecoration(
                  hintText: ui('Beschreibe, was du bauen möchtest …'),
                  border: InputBorder.none,
                  contentPadding: EdgeInsets.all(10),
                ),
                onSubmitted: (_) => guarded(send),
              ),
              if (attachments.isNotEmpty)
                Wrap(
                  children: [
                    for (final name in attachments)
                      InputChip(
                        label: Text(name),
                        onDeleted: () =>
                            setState(() => attachments.remove(name)),
                      ),
                  ],
                ),
              Row(
                children: [
                  IconButton(
                    tooltip: ui('Datei anhängen'),
                    onPressed: backend == null || busy
                        ? null
                        : () => guarded(upload),
                    icon: const Icon(Icons.add),
                  ),
                  TextButton(
                    onPressed: busy ? null : effortDialog,
                    child: Text(
                      '${ui({'light': 'Leicht', 'medium': 'Mittel', 'high': 'Hoch', 'ultra': 'Ultra'}[effort] ?? 'Mittel')} ⌄',
                    ),
                  ),
                  IconButton(
                    tooltip: ui('Schnellprojektmodus · ein Auftrag'),
                    isSelected: speed != 'normal',
                    onPressed: busy
                        ? null
                        : () {
                            setState(
                              () => speed = speed == 'normal'
                                  ? 'fastdai'
                                  : 'normal',
                            );
                            note(ui('Angewendet · nur nächster Auftrag'));
                          },
                    icon: const Icon(Icons.bolt),
                    selectedIcon: const Icon(
                      Icons.bolt,
                      color: Color(0xff62a8ff),
                    ),
                  ),
                  const Spacer(),
                  FilledButton(
                    onPressed: () => guarded(busy ? stop : send),
                    child: Icon(
                      busy ? Icons.stop : Icons.arrow_upward,
                      semanticLabel: busy
                          ? ui("Auftrag stoppen")
                          : ui("Nachricht senden"),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
        Row(
          children: [
            IconButton(
              tooltip: ui('Kontext anzeigen'),
              onPressed: () => showDialog<void>(
                context: context,
                builder: (ctx) => AlertDialog(
                  title: Text(ui('Kontext')),
                  content: Text(
                    '${usage?['usedTokens'] ?? '—'} / ${usage?['capacityTokens'] ?? '—'} Tokens\n${ui(usage?['estimated'] == false ? 'Vom Modell gemeldet' : 'Geschätzt')}\n${ui('Automatische Komprimierung ab 90 %. Vollständiger Chat bleibt erhalten.')}',
                  ),
                ),
              ),
              icon: SizedBox(
                width: 27,
                height: 27,
                child: Stack(
                  alignment: Alignment.center,
                  children: [
                    CircularProgressIndicator(
                      value: ((usage?['percent'] ?? 0) as num) / 100,
                      strokeWidth: 2,
                    ),
                    Text(
                      '${((usage?['percent'] ?? 0) as num).round()}%',
                      style: const TextStyle(fontSize: 8),
                    ),
                  ],
                ),
              ),
            ),
            Expanded(
              child: Text(
                ui('Lokale KI kann Fehler machen. Prüfe wichtige Ergebnisse.'),
                style: const TextStyle(color: Colors.white38, fontSize: 10),
              ),
            ),
          ],
        ),
      ],
    ),
  );
  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (ctx, box) {
      final wide = box.maxWidth > 900;
      return Scaffold(
        drawer: wide ? null : Drawer(child: sidebar()),
        appBar: AppBar(
          leading: wide
              ? Center(
                  child: ClipRRect(
                    borderRadius: BorderRadius.circular(9),
                    child: Image.asset(
                      'assets/adis.png',
                      width: 32,
                      height: 32,
                      semanticLabel: 'ADIS KI',
                    ),
                  ),
                )
              : null,
          backgroundColor: const Color(0xff101217),
          title: Text(
            localDesktop
                ? ui('Dein Coding Workspace')
                : ui('Dein Raum für Ideen'),
            style: const TextStyle(fontSize: 16),
          ),
          actions: [
            DropdownButton<String>(
              value: models.any((m) => m['name'] == model) ? model : null,
              hint: Text(ui('Modell')),
              items: [
                for (final m in models)
                  DropdownMenuItem(
                    value: m['name'] as String,
                    child: Text(
                      m['name'],
                      style: const TextStyle(fontSize: 12),
                    ),
                  ),
              ],
              onChanged: busy ? null : (v) => setState(() => model = v!),
            ),
            const SizedBox(width: 20),
          ],
        ),
        body: Row(
          children: [
            if (wide)
              SizedBox(
                width: 265,
                child: ColoredBox(
                  color: const Color(0xff14171c),
                  child: sidebar(),
                ),
              ),
            Expanded(child: Column(children: [conversation(), composer()])),
          ],
        ),
      );
    },
  );
}
