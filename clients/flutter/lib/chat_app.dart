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

class AdisApp extends StatelessWidget {
  const AdisApp({super.key, this.vault});
  final CredentialVault? vault;
  @override
  Widget build(BuildContext context) => MaterialApp(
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
    home: ChatHome(vault: vault),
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
    if (kIsWeb) {
      try {
        final saved = await storage.read(key: 'adis-connection');
        if (saved != null) {
          final c = jsonDecode(saved);
          await connect(c['url'], c['token'], c['pin']);
          clearBootstrap();
          return;
        }
      } catch (_) {
        /* An expired device token can be replaced by the private pairing link. */
      }
    }

    if (kIsWeb && Uri.base.fragment.startsWith('code=')) {
      final grant = Uri.splitQueryString(Uri.base.fragment)['code'];
      clearBootstrap();
      if (grant != null) {
        try {
          var installation = await storage.read(key: 'adis-installation');
          installation ??= const Uuid().v4();
          await storage.write(key: 'adis-installation', value: installation);
          final c = Backend(Uri.base.origin, '', '');
          final paired = await c.api(
            '/pair',
            method: 'POST',
            body: {
              'code': grant,
              'installationId': installation,
              'deviceName': 'ADIS KI Web',
            },
          );
          c.close();
          await connect(Uri.base.origin, paired['token'], '');
          return;
        } catch (e) {
          note('Automatische Kopplung fehlgeschlagen: $e');
        }
      }
    }
    try {
      final value = await storage.read(key: 'adis-connection');
      if (value != null) {
        final c = jsonDecode(value);
        await connect(c['url'], c['token'], c['pin']);
      }
    } catch (_) {
      /* No plaintext fallback when an OS keyring is unavailable. */
    }
  }

  Future<void> connect(String url, String token, String pin) async {
    final candidate = Backend(url, token, pin);
    final health = await candidate.api('/health');
    if (health['ollama'] != true) {
      note('Backend verbunden · Modellserver noch nicht bereit');
    }
    backend?.close();
    backend = candidate;
    final settings = await candidate.api('/settings');
    final hub = await candidate.api('/models');
    model = settings['model'] ?? '';
    effort = settings['reasoningLevel'] ?? 'medium';
    models = hub['models'] ?? [];
    await refresh();
    try {
      await storage.write(
        key: 'adis-connection',
        value: jsonEncode({'url': url, 'token': token, 'pin': pin}),
      );
    } catch (_) {
      note('Schlüsselbund nicht verfügbar. Verbindung gilt für diese Sitzung.');
    }
  }

  Future<void> refresh() async {
    chats = await backend!.api('/chats');
    if (mounted) setState(() {});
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
        title: const Text('Deinen Laptop verbinden'),
        content: SizedBox(
          width: 430,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                const Text(
                  'Tailscale einschalten. Einen eigenen Kopplungscode oder dein Gerätetoken verwenden.',
                ),
                TextField(
                  controller: url,
                  decoration: const InputDecoration(
                    labelText: 'HTTPS-Backend-Adresse',
                  ),
                ),
                TextField(
                  controller: pin,
                  decoration: const InputDecoration(
                    labelText: 'Zertifikat SHA-256',
                  ),
                ),
                TextField(
                  controller: code,
                  obscureText: true,
                  decoration: const InputDecoration(
                    labelText: 'Einmaliger Kopplungscode',
                  ),
                ),
                TextField(
                  controller: token,
                  obscureText: true,
                  decoration: const InputDecoration(
                    labelText: 'Oder vorhandenes Gerätetoken',
                  ),
                ),
              ],
            ),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Abbrechen'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Verbinden'),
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
    note('Verbunden');
  }

  Future<void> openChat(String id) async {
    if (busy) return;
    final c = await backend!.api('/chats/$id');
    if (mounted) {
      setState(() {
        chat = id;
        messages = visibleTranscript(c['messages'] as List);
        usage = c['contextUsage'];
        partial = '';
      });
    }
  }

  Future<void> chooseProject() async {
    final path = await getDirectoryPath(confirmButtonText: 'Projekt freigeben');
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
            if (!busy) throw StateError('Kein aktiver Auftrag');
            if (!['directory.list', 'file.read', 'doctor'].contains(action)) {
              if (!mounted) break;
              final yes = await showDialog<bool>(
                context: context,
                builder: (ctx) => AlertDialog(
                  title: Text('Lokale Aktion · $action'),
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
                      child: const Text('Ablehnen'),
                    ),
                    FilledButton(
                      onPressed: () => Navigator.pop(ctx, true),
                      child: const Text('Einmal ausführen'),
                    ),
                  ],
                ),
              );
              if (yes != true) throw StateError('Vom Nutzer abgelehnt');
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
      if (mounted) note('Desktop-Sitzung getrennt: $e');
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
      note('Standard angewendet');
      return;
    }
    for (final command in ['/fastdai', '/fast']) {
      if (text == command || text.startsWith('$command ')) {
        speed = command.substring(1);
        text = text.substring(command.length).trim();
        note('Angewendet · nur nächster Auftrag');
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
      activity = 'Auftrag wird vorbereitet …';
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
        'Antwort unterbrochen. Verlauf bleibt auf dem Backend erhalten.',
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
      throw const FormatException('Ungültiger Dateiname');
    }
    final location = kIsWeb ? null : await getSaveLocation(suggestedName: name);
    if (!kIsWeb && location == null) return;
    final bytes = await backend!.bytes('/files/${Uri.encodeComponent(name)}');
    await XFile.fromData(
      Uint8List.fromList(bytes),
      name: name,
    ).saveTo(location?.path ?? name);
    note(kIsWeb ? 'Download gestartet' : 'Datei gespeichert');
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
        title: const Text('Workspace-Dateien'),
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
            child: const Text('Schließen'),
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
        title: const Text('Skript prüfen'),
        content: SizedBox(
          width: 650,
          child: SingleChildScrollView(
            child: SelectableText(a['script'] ?? ''),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Abbrechen'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Ausführen'),
          ),
        ],
      ),
    );
    if (yes != true || !mounted || busy) return;
    setState(() {
      busy = true;
      partial = '';
      activity = 'Skript wird vorbereitet …';
      liveSteps.clear();
    });
    try {
      await consume('/chats/$chat/sandbox/stream', {'approvalId': a['id']});
    } finally {
      if (mounted)
        setState(() {
          busy = false;
          partial = '';
          activity = '';
          liveSteps.clear();
        });
      await openChat(chat!);
    }
  }

  @override
  void dispose() {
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
          label: const Text('Neue Aufgabe'),
        ),
        const SizedBox(height: 18),
        Expanded(
          child: ListView(
            children: [
              for (final c in chats)
                ListTile(
                  selected: c['id'] == chat,
                  title: Text(
                    c['title'] ?? 'Chat',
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
              project.isEmpty ? 'Projekt öffnen' : project.split('/').last,
            ),
            onTap: backend == null || busy
                ? null
                : () => guarded(chooseProject),
          ),
        ListTile(
          leading: const Icon(Icons.storage),
          title: const Text('Dateien'),
          onTap: () => guarded(files),
        ),
        ListTile(
          leading: const Icon(Icons.settings_outlined),
          title: Text(
            backend == null ? 'Laptop verbinden' : 'Verbunden · $platformName',
          ),
          onTap: busy ? null : () => guarded(setup),
        ),
        const SizedBox(height: 14),
      ],
    ),
  );
  Future<void> effortDialog() async {
    const levels = ['light', 'medium', 'high', 'ultra'];
    const labels = ['Leicht', 'Mittel', 'Hoch', 'Ultra'];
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
                  const Row(
                    mainAxisAlignment: MainAxisAlignment.spaceBetween,
                    children: [Text('Leicht'), Text('Ultra')],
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
          if ((m['workSteps'] as List? ?? []).isNotEmpty ||
              m['execution'] is Map)
            WorkReceipts(
              steps: [
                ...(m['workSteps'] as List? ?? []).cast<Map<String, dynamic>>(),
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
            data: m['content'] ?? '',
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
          if ((m['artifacts'] as List? ?? []).isNotEmpty)
            ResultFiles(
              files: (m['artifacts'] as List).cast<Map<String, dynamic>>(),
              onSave: (name) => guarded(() => download(name)),
            ),
          if (!localDesktop)
            for (final a in m['approvals'] ?? [])
              if (a['status'] == 'pending')
                OutlinedButton.icon(
                  onPressed: busy ? null : () => guarded(() => sandbox(a)),
                  icon: const Icon(Icons.terminal),
                  label: const Text('Sandbox-Skript prüfen'),
                )
              else if (a['status'] == 'failed' && a['error'] is String)
                SelectableText(
                  a['error'],
                  style: const TextStyle(color: Colors.redAccent),
                ),
          if ((m['sources'] as List? ?? []).isNotEmpty)
            ExpansionTile(
              title: const Text('Quellen'),
              children: [
                for (final source in m['sources'])
                  ListTile(
                    title: Text(source['title'] ?? source['url']),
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
                  const Text(
                    'Große Ideen.\nDein Workspace.',
                    style: TextStyle(
                      fontSize: 42,
                      fontWeight: FontWeight.w700,
                      height: 1.15,
                    ),
                  ),
                  const SizedBox(height: 18),
                  const Text(
                    'Denken, entwickeln und gemeinsam weiterbauen.',
                    style: TextStyle(color: Colors.white54),
                  ),
                  const SizedBox(height: 24),
                  if (backend == null)
                    FilledButton(
                      onPressed: () => guarded(setup),
                      child: const Text('Laptop verbinden'),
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
                decoration: const InputDecoration(
                  hintText: 'Beschreibe, was du bauen möchtest …',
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
                    tooltip: 'Datei anhängen',
                    onPressed: backend == null || busy
                        ? null
                        : () => guarded(upload),
                    icon: const Icon(Icons.add),
                  ),
                  TextButton(
                    onPressed: busy ? null : effortDialog,
                    child: Text(
                      '${{'light': 'Leicht', 'medium': 'Mittel', 'high': 'Hoch', 'ultra': 'Ultra'}[effort]} ⌄',
                    ),
                  ),
                  IconButton(
                    tooltip: 'Schnellprojektmodus · ein Auftrag',
                    isSelected: speed != 'normal',
                    onPressed: busy
                        ? null
                        : () {
                            setState(
                              () => speed = speed == 'normal'
                                  ? 'fastdai'
                                  : 'normal',
                            );
                            note('Angewendet · nur nächster Auftrag');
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
                          ? "Auftrag stoppen"
                          : "Nachricht senden",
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
              tooltip: 'Kontext anzeigen',
              onPressed: () => showDialog<void>(
                context: context,
                builder: (ctx) => AlertDialog(
                  title: const Text('Kontext'),
                  content: Text(
                    '${usage?['usedTokens'] ?? '—'} / ${usage?['capacityTokens'] ?? '—'} Tokens\n${usage?['estimated'] == false ? 'Vom Modell gemeldet' : 'Geschätzt'}\nAutomatische Komprimierung ab 90 %. Vollständiger Chat bleibt erhalten.',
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
            const Expanded(
              child: Text(
                'Lokale KI kann Fehler machen. Prüfe wichtige Ergebnisse.',
                style: TextStyle(color: Colors.white38, fontSize: 10),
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
          backgroundColor: const Color(0xff101217),
          title: Text(
            localDesktop ? 'Dein Coding Workspace' : 'Dein Raum für Ideen',
            style: const TextStyle(fontSize: 16),
          ),
          actions: [
            DropdownButton<String>(
              value: models.any((m) => m['name'] == model) ? model : null,
              hint: const Text('Modell'),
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
