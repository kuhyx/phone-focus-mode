/// The rules a visitor edits, and the three files built from them.
library;

import 'dart:convert';

final RegExp _domain = RegExp(
  r'^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$',
);
final RegExp _package = RegExp(r'^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$');
final RegExp _time = RegExp(r'^([01]?\d|2[0-3]):([0-5]\d)$');

/// Minutes since midnight for "HH:MM", or null when it is not a time.
int? parseTime(String text) {
  final match = _time.firstMatch(text.trim());
  if (match == null) return null;
  return int.parse(match[1]!) * 60 + int.parse(match[2]!);
}

/// "HH:MM" for minutes since midnight.
String formatTime(int minutes) =>
    '${(minutes ~/ 60).toString().padLeft(2, '0')}:'
    '${(minutes % 60).toString().padLeft(2, '0')}';

List<String> _words(String text) =>
    text.split(RegExp(r'[\s,]+')).where((word) => word.isNotEmpty).toList();

/// The package names in [text], and the words that are not one.
({List<String> good, List<String> bad}) parsePackages(String text) {
  final words = _words(text);
  return (
    good: {...words.where(_package.hasMatch)}.toList(),
    bad: words.where((w) => !_package.hasMatch(w)).toList(),
  );
}

/// The host names in [text] (a pasted address is cut to its host), and the
/// words that are not one. Comment lines and `0.0.0.0` are skipped, so a
/// whole hosts file can be pasted in.
({List<String> good, List<String> bad}) parseHosts(String text) {
  final good = <String>{};
  final bad = <String>[];
  for (final line in text.split('\n')) {
    for (final word in _words(line.split('#').first)) {
      if (word == '0.0.0.0' || word == '127.0.0.1') continue;
      final host = word
          .toLowerCase()
          .replaceFirst(RegExp('^[a-z]+://'), '')
          .split(RegExp('[/:?]'))
          .first;
      _domain.hasMatch(host) ? good.add(host) : bad.add(word);
    }
  }
  return (good: good.toList(), bad: bad);
}

/// One visitor's focus rules. All sample values are invented.
class SiteConfig {
  const SiteConfig({
    this.radiusM = 150,
    this.hysteresisM = 30,
    this.curfewOn = true,
    this.curfewStart = 22 * 60 + 30,
    this.curfewEnd = 6 * 60,
    this.dayApps = const [
      'com.example.maps',
      'com.example.bank',
      'com.example.reader',
      'com.example.music',
      'com.example.notes',
      'com.example.chat',
    ],
    this.nightApps = const ['com.example.reader', 'com.example.notes'],
    this.lockdownApps = const ['com.example.maps', 'com.example.bank'],
    this.alwaysBlocked = const ['com.example.shortclips'],
    this.neverHide = const [
      'com.android.dialer',
      'com.android.settings',
      'com.android.systemui',
    ],
    this.blockedSites = const [
      'video.example.com',
      'feed.example.net',
      'games.example.org',
    ],
  });

  factory SiteConfig.fromJson(Map<String, Object?> json) {
    const base = SiteConfig();
    List<String> list(String key, List<String> fallback) =>
        (json[key] as List<Object?>?)?.cast<String>() ?? fallback;
    return SiteConfig(
      radiusM: (json['radius'] as num?)?.toInt() ?? base.radiusM,
      hysteresisM: (json['hysteresis'] as num?)?.toInt() ?? base.hysteresisM,
      curfewOn: json['curfewOn'] as bool? ?? base.curfewOn,
      curfewStart: (json['start'] as num?)?.toInt() ?? base.curfewStart,
      curfewEnd: (json['end'] as num?)?.toInt() ?? base.curfewEnd,
      dayApps: list('day', base.dayApps),
      nightApps: list('night', base.nightApps),
      lockdownApps: list('lockdown', base.lockdownApps),
      alwaysBlocked: list('always', base.alwaysBlocked),
      neverHide: list('never', base.neverHide),
      blockedSites: list('sites', base.blockedSites),
    );
  }

  final int radiusM;
  final int hysteresisM;
  final bool curfewOn;
  final int curfewStart;
  final int curfewEnd;
  final List<String> dayApps;
  final List<String> nightApps;
  final List<String> lockdownApps;
  final List<String> alwaysBlocked;
  final List<String> neverHide;
  final List<String> blockedSites;

  Map<String, Object?> toJson() => {
    'radius': radiusM,
    'hysteresis': hysteresisM,
    'curfewOn': curfewOn,
    'start': curfewStart,
    'end': curfewEnd,
    'day': dayApps,
    'night': nightApps,
    'lockdown': lockdownApps,
    'always': alwaysBlocked,
    'never': neverHide,
    'sites': blockedSites,
  };

  /// The `policy.json` the Android app reads. Home coordinates stay empty:
  /// the app stores them itself when you press "set home".
  Map<String, Object?> toPolicy() => {
    'schema_version': 1,
    'home': {
      'latitude': null,
      'longitude': null,
      'radius_m': radiusM,
      'hysteresis_m': hysteresisM,
    },
    'allowed_packages': dayApps,
    'night_allowed_packages': nightApps,
    'lockdown_allowed_packages': lockdownApps,
    'always_blocked_packages': alwaysBlocked,
    'never_disable_prefixes': neverHide,
    'workout_unblock_domains': <String>[],
    'curfew': curfewOn
        ? {'start': formatTime(curfewStart), 'end': formatTime(curfewEnd)}
        : null,
    'launcher_package': null,
    'dns_blocked_exact_hosts': blockedSites,
  };

  String get policyFile =>
      '${const JsonEncoder.withIndent('  ').convert(toPolicy())}\n';

  /// The schedule in the form the shell side's `config.sh` uses.
  String get scheduleFile {
    String hhmm(int minutes) => formatTime(minutes).replaceAll(':', '');
    return '# Schedule for phone-focus-mode (the values config.sh reads).\n'
        'export RADIUS=$radiusM\n'
        'export HYSTERESIS=$hysteresisM\n'
        'export NIGHT_CURFEW_ENABLED=${curfewOn ? 1 : 0}\n'
        'export NIGHT_CURFEW_START="${hhmm(curfewStart)}"\n'
        'export NIGHT_CURFEW_END="${hhmm(curfewEnd)}"\n';
  }

  /// A hosts file that sends each blocked site nowhere.
  String get hostsFile =>
      '# Blocked sites, built with phone-focus-mode.\n'
      '127.0.0.1 localhost\n'
      '::1 localhost\n'
      '${blockedSites.map((h) => '0.0.0.0 $h\n').join()}';
}
