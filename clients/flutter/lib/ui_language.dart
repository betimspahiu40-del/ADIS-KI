import 'dart:convert';
import 'dart:ui' show Locale;

import 'package:flutter/services.dart';

String languageId(Locale locale) {
  final lang = locale.languageCode.toLowerCase();
  if (lang == 'zh' &&
      (locale.scriptCode == 'Hant' ||
          const {'TW', 'HK', 'MO'}.contains(locale.countryCode))) {
    return 'zh-hant';
  }
  const aliases = {
    'iw': 'he',
    'in': 'id',
    'ji': 'yi',
    'nb': 'no',
    'nn': 'no',
    'fil': 'tl',
  };
  if (!RegExp(r'^[a-z]{2,3}$').hasMatch(lang)) return 'en';
  return aliases[lang] ?? lang;
}

typedef Catalog = Map<String, String>;
Catalog _english = const {};
Catalog _local = const {};
String _active = 'de';
int _request = 0;

Future<void> loadInterface(Locale locale, {AssetBundle? bundle}) async {
  final generation = ++_request;
  final code = languageId(locale);
  if (code == _active) return;
  Future<Catalog> load(String id) async {
    try {
      final text = await (bundle ?? rootBundle).loadString(
        'assets/i18n/$id.json',
      );
      return Map<String, String>.from(jsonDecode(text) as Map);
    } catch (_) {
      return const {};
    }
  }

  final en = code == 'de' ? const <String, String>{} : await load('en');
  final local = code == 'de' || code == 'en'
      ? const <String, String>{}
      : await load(code);
  if (generation == _request) {
    _english = en;
    _local = local;
    _active = code;
  }
}

bool get rightToLeft =>
    const {'ar', 'fa', 'he', 'ps', 'sd', 'ur', 'yi'}.contains(_active);
String ui(String label) {
  final key = label.trim();
  final fallback = _english[key];
  if (fallback == null) return label;
  final local = _local[fallback];
  return label.replaceFirst(
    key,
    local == null || local.trim().isEmpty ? fallback : local,
  );
}
