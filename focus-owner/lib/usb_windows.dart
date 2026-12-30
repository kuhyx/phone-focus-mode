import 'package:flutter/services.dart';

/// The two exceptions to the tethering block; each opens once.
enum UsbKind { test, switchover }

/// The USB tethering windows, as the native side reports them.
///
/// The rules live there (UsbWindows.kt): this only shows them, and a call that
/// they do not allow answers false.
class UsbWindows {
  const UsbWindows({
    required this.from,
    required this.due,
    required this.open,
    required this.used,
    this.hours,
    this.running,
    this.left = Duration.zero,
  });

  factory UsbWindows.fromMap(Map<Object?, Object?> map) {
    final hoursFrom = map['hoursFrom'] as int?;
    final hoursTo = map['hoursTo'] as int?;
    return UsbWindows(
      from: DateTime.parse(map['from']! as String),
      due: map['due']! as bool,
      open: map['open']! as bool,
      used: {
        if (map['testUsed']! as bool) UsbKind.test,
        if (map['switchUsed']! as bool) UsbKind.switchover,
      },
      hours: hoursFrom == null || hoursTo == null ? null : (hoursFrom, hoursTo),
      running: switch (map['running']) {
        'TEST' => UsbKind.test,
        'SWITCH' => UsbKind.switchover,
        _ => null,
      },
      left: Duration(milliseconds: map['leftMs'] as int? ?? 0),
    );
  }

  /// The first day of the switch window.
  final DateTime from;

  /// Whether that day has come, by the time server's clock.
  final bool due;

  /// Whether USB is allowed now; false in a window outside its daily hours.
  final bool open;
  final Set<UsbKind> used;

  /// Daily hours of the switch window, in minutes of the day.
  final (int, int)? hours;
  final UsbKind? running;
  final Duration left;
}

/// The platform-channel calls about the windows.
class UsbTether {
  const UsbTether(this.channel);

  final MethodChannel channel;

  /// Null without a readable state: then everything stays blocked, and the
  /// screen offers nothing.
  Future<UsbWindows?> state() async {
    final map = await channel.invokeMethod<Map<Object?, Object?>>('usbState');
    return map == null ? null : UsbWindows.fromMap(map);
  }

  Future<bool> start(UsbKind kind) =>
      _ask('usbStart', {'kind': kind == UsbKind.test ? 'TEST' : 'SWITCH'});

  Future<bool> end() => _ask('usbEnd');

  /// Later only, and only before the window starts.
  Future<bool> move(DateTime to) =>
      _ask('usbMove', {'to': to.toIso8601String().substring(0, 10)});

  Future<bool> setHours((int, int)? hours) =>
      _ask('usbHours', {'from': hours?.$1, 'to': hours?.$2});

  Future<bool> _ask(String method, [Map<String, Object?>? args]) async =>
      await channel.invokeMethod<bool>(method, args) ?? false;
}
