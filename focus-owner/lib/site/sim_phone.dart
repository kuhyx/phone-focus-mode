/// An invented phone: where it is on the drawn map, what is installed, and
/// the enforcement passes it has made. The rules are those of the Kotlin
/// `EnforcementDecision.evaluate`; nothing here touches a real device.
library;

import 'dart:convert';
import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:focus_owner/policy.dart';
import 'package:focus_owner/site/site_config.dart';
import 'package:focus_owner/site/store.dart';

/// The apps on the invented phone.
const List<String> installedApps = [
  'com.android.dialer',
  'com.android.settings',
  'com.example.bank',
  'com.example.chat',
  'com.example.games',
  'com.example.maps',
  'com.example.music',
  'com.example.notes',
  'com.example.reader',
  'com.example.shortclips',
  'com.example.social',
  'com.example.video',
];

/// A named spot of the invented town, in metres from its top-left corner.
const Map<String, Point<double>> places = {
  'Home': Point(380, 620),
  'Library': Point(760, 300),
  'Office': Point(1280, 420),
  'Park': Point(980, 760),
};

/// The size of the drawn town in metres.
const Point<double> townSize = Point(1600, 1000);

/// Why a pass hides [app] in this situation, or null when it stays.
String? hideReason(
  SiteConfig config,
  FocusPolicy policy,
  String app, {
  required bool away,
  required bool lockdown,
  required bool curfew,
}) {
  final protected = policy.isProtected(app);
  if (!protected && config.alwaysBlocked.contains(app)) {
    return 'ALWAYS_BLOCKED';
  }
  if (away || protected) return null;
  if (lockdown) {
    return config.lockdownApps.contains(app)
        ? null
        : 'NOT_IN_LOCKDOWN_ALLOWLIST';
  }
  if (policy.isAllowed(app, duringCurfew: curfew)) return null;
  return curfew ? 'NOT_IN_NIGHT_ALLOWLIST' : 'NOT_IN_ALLOWLIST';
}

/// The simulated device and its saved state.
class SimPhone extends ChangeNotifier {
  SimPhone({DateTime Function()? clock}) : _now = clock ?? DateTime.now {
    final saved = readStore();
    if (saved == null || !_restore(saved)) _seed();
  }

  final DateTime Function() _now;

  SiteConfig config = const SiteConfig();
  Point<double> position = places['Home']!;
  Point<double>? home = places['Home'];
  bool gps = true;
  bool homeWifi = false;
  String? lockdownThrough;

  /// The hour the visitor picked, or null to follow the real clock.
  int? pickedMinutes;
  bool deviceOwner = true;
  bool vpnLocked = false;
  bool _wasInside = true;
  Set<String> _hidden = {};
  List<String> log = [];

  /// Bumped when something outside the app screen changes the phone, so the
  /// screen knows to read it again.
  int revision = 0;

  int get minutes {
    final now = _now();
    return pickedMinutes ?? now.hour * 60 + now.minute;
  }

  /// Apps the last pass left hidden.
  Set<String> get hiddenApps => Set.unmodifiable(_hidden);

  /// Changes the phone from outside (map, switches, rules) and runs a pass.
  void change(void Function() edit) {
    edit();
    pass();
    revision++;
    notifyListeners();
  }

  /// Starts or lifts a workday lockdown, logging the event as the app does.
  void setLockdown({required bool on}) => change(() {
    final end = _now().add(const Duration(days: 2));
    lockdownThrough = on ? end.toIso8601String().substring(0, 10) : null;
    _add({
      'ts': _now().millisecondsSinceEpoch,
      'reason': on ? 'LOCKDOWN_ACTIVATED' : 'LOCKDOWN_LIFTED',
      if (on) 'lockdown': {'through': lockdownThrough},
    });
  });

  /// Forgets everything the visitor did.
  void reset() {
    writeStore(null);
    config = const SiteConfig();
    position = places['Home']!;
    home = places['Home'];
    gps = true;
    homeWifi = false;
    lockdownThrough = null;
    pickedMinutes = null;
    deviceOwner = true;
    vpnLocked = false;
    _wasInside = true;
    _hidden = {};
    log = [];
    _seed();
    revision++;
    notifyListeners();
  }

  /// Gives up device ownership: every app comes back.
  void release() {
    deviceOwner = false;
    vpnLocked = false;
    _hidden = {};
    save();
    notifyListeners();
  }

  /// Runs one enforcement pass and records it, as the phone does.
  void pass({DateTime? at, bool fresh = false}) {
    if (!deviceOwner) return save();
    final time = at ?? _now();
    final policy = FocusPolicy.fromJson(config.toPolicy());
    final clock = at == null ? minutes : at.hour * 60 + at.minute;
    final anchor = home;
    final hasFix = gps;
    final wifi = homeWifi && anchor != null;
    final threshold = (config.radiusM + (_wasInside ? config.hysteresisM : 0))
        .toDouble();

    double? metres;
    bool? inside;
    if (hasFix) {
      metres = anchor?.distanceTo(position);
      inside = metres == null || metres <= threshold;
    }
    if (wifi) inside = true;
    final atHome = inside ?? false;
    final curfew = policy.isCurfewActive(clock);
    final lockdown = lockdownThrough != null;
    final away = hasFix && !atHome && !lockdown;

    final reason = away
        ? 'AWAY'
        : lockdown
        ? 'WORKDAY_LOCKDOWN'
        : !hasFix && !wifi
        ? 'LOCATION_UNKNOWN'
        : curfew
        ? 'CURFEW'
        : 'AT_HOME';

    final hidden = <Map<String, String>>[];
    for (final app in installedApps) {
      final why = hideReason(
        config,
        policy,
        app,
        away: away,
        lockdown: lockdown,
        curfew: curfew,
      );
      if (why != null) hidden.add({'pkg': app, 'why': why});
    }
    final next = {for (final h in hidden) h['pkg']!};
    final hid = next.difference(_hidden).length;
    final restored = _hidden.difference(next).length;
    _hidden = next;
    if (inside != null) _wasInside = inside;

    _add({
      'ts': time.millisecondsSinceEpoch,
      'reason': reason,
      'distance_m': metres,
      'threshold_m': inside == null ? null : threshold,
      'inside_fence': inside,
      'home_configured': anchor != null,
      'fix': hasFix
          ? {
              'age_ms': fresh ? 0 : 42000,
              'provider': 'fused',
              'accuracy_m': 12,
              'outcome': fresh ? 'ACTIVE_OK' : 'CACHED_FRESH',
            }
          : {'outcome': 'TIMEOUT'},
      'curfew_active': curfew,
      'curfew_window': config.curfewOn
          ? '${formatTime(config.curfewStart)}-'
                '${formatTime(config.curfewEnd)}'
          : null,
      'counts': {
        'to_hide': next.length,
        'to_show': installedApps.length - next.length,
        'hid_delta': hid,
        'restored_delta': restored,
      },
      'hidden': hidden,
    });
    save();
  }

  void _add(Map<String, Object?> record) {
    log.insert(0, jsonEncode(record));
    if (log.length > 200) log.removeRange(200, log.length);
  }

  /// An invented day behind the visitor: home, library, office, home, night.
  void _seed() {
    final now = _now();
    const day = [
      (20, 'Home'),
      (17, 'Home'),
      (14, 'Library'),
      (11, 'Office'),
      (8, 'Office'),
      (5, 'Park'),
      (3, 'Home'),
      (1, 'Home'),
    ];
    for (final (hoursAgo, place) in day) {
      position = places[place]!;
      pass(at: now.subtract(Duration(hours: hoursAgo)));
    }
    pass();
  }

  List<Object?>? _point(Point<double>? p) => p == null ? null : [p.x, p.y];

  void save() => writeStore(
    jsonEncode({
      'config': config.toJson(),
      'position': _point(position),
      'home': _point(home),
      'gps': gps,
      'wifi': homeWifi,
      'lockdown': lockdownThrough,
      'minutes': pickedMinutes,
      'owner': deviceOwner,
      'vpn': vpnLocked,
      'inside': _wasInside,
      'hidden': _hidden.toList(),
      'log': log,
    }),
  );

  bool _restore(String saved) {
    try {
      final json = jsonDecode(saved) as Map<String, Object?>;
      Point<double>? point(Object? raw) => raw is List
          ? Point((raw[0] as num).toDouble(), (raw[1] as num).toDouble())
          : null;
      config = SiteConfig.fromJson(json['config']! as Map<String, Object?>);
      position = point(json['position'])!;
      home = point(json['home']);
      gps = json['gps']! as bool;
      homeWifi = json['wifi']! as bool;
      lockdownThrough = json['lockdown'] as String?;
      pickedMinutes = json['minutes'] as int?;
      deviceOwner = json['owner']! as bool;
      vpnLocked = json['vpn']! as bool;
      _wasInside = json['inside']! as bool;
      _hidden = (json['hidden']! as List<Object?>).cast<String>().toSet();
      log = (json['log']! as List<Object?>).cast<String>().toList();
      return true;
    } on Object {
      return false;
    }
  }
}
