// The USB card: what it offers in each state, and what it asks the phone.

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/device_policy.dart';
import 'package:focus_owner/main.dart';
import 'package:focus_owner/policy.dart';
import 'package:focus_owner/usb_windows.dart';
import 'package:material_ui/material_ui.dart';

const _channel = MethodChannel('test/usb_card');

Map<String, Object?> _state({
  bool due = false,
  bool open = false,
  bool testUsed = false,
  bool switchUsed = false,
  String? running,
  Duration left = Duration.zero,
  (int, int)? hours,
}) => {
  'from': '2027-02-09',
  'due': due,
  'open': open,
  'testUsed': testUsed,
  'switchUsed': switchUsed,
  'hoursFrom': ?hours?.$1,
  'hoursTo': ?hours?.$2,
  'running': ?running,
  'leftMs': ?(running == null ? null : left.inMilliseconds),
};

/// Shows the page; returns the USB calls made. [states] answers one read after
/// the other, and its last one stays.
Future<List<MethodCall>> _pump(
  WidgetTester tester,
  List<Map<String, Object?>?> states, {
  bool allowed = true,
}) async {
  final calls = <MethodCall>[];
  final left = [...states];
  tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (
    call,
  ) async {
    switch (call.method) {
      case 'status':
        return {
          'packageName': 'com.kuhy.focus_owner',
          'isDeviceOwner': false,
          'sdkInt': 37,
          'restrictionsApplied': false,
          'blocks': 'HOLD',
        };
      case 'hasHomeLocation':
        return true;
      case 'readEnforcementLog':
        return <String>[];
      case 'usbState':
        return left.length > 1 ? left.removeAt(0) : left.first;
    }
    calls.add(call);
    return allowed;
  });
  await tester.pumpWidget(
    MaterialApp(
      home: StatusPage(
        policy: const DevicePolicy(_channel),
        loadFocusPolicy: () async => throw const PolicyFormatException('none'),
      ),
    ),
  );
  await tester.pumpAndSettle();
  addTearDown(() => tester.pumpWidget(const SizedBox()));
  return calls;
}

Finder _key(String key) => find.byKey(Key(key));

Future<void> _tap(WidgetTester tester, String key) async {
  await tester.tap(_key(key));
  await tester.pumpAndSettle();
}

bool _enabled(WidgetTester tester, String key) =>
    tester.widget<IconButton>(_key(key)).onPressed != null;

void main() {
  testWidgets('no readable state offers nothing', (tester) async {
    await _pump(tester, [null]);
    expect(_key('usb-card'), findsNothing);
  });

  testWidgets('both used up leaves nothing to press', (tester) async {
    await _pump(tester, [_state(testUsed: true, switchUsed: true, due: true)]);
    expect(_key('usb-card'), findsNothing);
  });

  testWidgets('before the date only the test can start', (tester) async {
    await _pump(tester, [_state()]);
    expect(find.text('9.02.2027'), findsOneWidget);
    expect(_enabled(tester, 'usb-test'), isTrue);
    expect(_enabled(tester, 'usb-switch'), isFalse);
  });

  testWidgets('a start asks first', (tester) async {
    final calls = await _pump(tester, [
      _state(),
      _state(
        testUsed: true,
        open: true,
        running: 'TEST',
        left: const Duration(minutes: 60),
      ),
    ]);
    await _tap(tester, 'usb-test');
    await _tap(tester, 'usb-cancel');
    expect(calls, isEmpty);

    await _tap(tester, 'usb-test');
    await _tap(tester, 'usb-confirm');
    expect(calls.single.method, 'usbStart');
    expect(calls.single.arguments, {'kind': 'TEST'});
    expect(find.text('1 h 0 min'), findsOneWidget);
    expect(_key('usb-test'), findsNothing);
  });

  testWidgets('from the date on the switch window can start', (tester) async {
    final calls = await _pump(tester, [_state(testUsed: true, due: true)]);
    expect(_key('usb-test'), findsNothing);
    await _tap(tester, 'usb-switch');
    await _tap(tester, 'usb-confirm');
    expect(calls.single.arguments, {'kind': 'SWITCH'});
  });

  testWidgets('a running window ends with his button', (tester) async {
    final calls = await _pump(tester, [
      _state(
        switchUsed: true,
        open: true,
        running: 'SWITCH',
        left: const Duration(days: 9, hours: 4, minutes: 10),
      ),
    ]);
    expect(find.text('9 d 4 h'), findsOneWidget);
    await tester.tap(find.text('nju works, block now'));
    await tester.pumpAndSettle();
    await _tap(tester, 'usb-confirm');
    expect(calls.single.method, 'usbEnd');
  });

  testWidgets('the time left counts down by itself', (tester) async {
    Map<String, Object?> at(int minutes) => _state(
      testUsed: true,
      open: true,
      running: 'TEST',
      left: Duration(minutes: minutes),
    );
    await _pump(tester, [at(3), at(2), _state(testUsed: true)]);
    expect(find.text('3 min'), findsOneWidget);
    await tester.pump(const Duration(minutes: 1));
    await tester.pumpAndSettle();
    expect(find.text('2 min'), findsOneWidget);
    await tester.pump(const Duration(minutes: 1));
    await tester.pumpAndSettle();
    expect(_key('usb-left'), findsNothing);
  });

  testWidgets('outside the daily hours it shows USB as off', (tester) async {
    await _pump(tester, [
      _state(
        switchUsed: true,
        running: 'SWITCH',
        left: const Duration(days: 2),
      ),
    ]);
    expect(find.byIcon(Icons.usb_off), findsOneWidget);
  });

  testWidgets('hours are whole hours, and 24 h is none', (tester) async {
    final calls = await _pump(tester, [_state(hours: (480, 0))]);
    expect(find.text('08:00-00:00'), findsOneWidget);
    await _tap(tester, 'usb-hours');
    expect(find.text('8:00-24:00'), findsOneWidget);
    await _tap(tester, 'usb-confirm');
    expect(calls.single.arguments, {'from': 480, 'to': 0});

    await _tap(tester, 'usb-hours');
    tester.widget<RangeSlider>(_key('usb-range')).onChanged!(
      const RangeValues(0, 24),
    );
    await tester.pumpAndSettle();
    await _tap(tester, 'usb-confirm');
    expect(calls.last.arguments, {'from': null, 'to': null});
  });

  testWidgets('the date moves only after a second look', (tester) async {
    final calls = await _pump(tester, [_state()]);
    await _tap(tester, 'usb-date');
    await tester.tap(find.text('20'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('OK'));
    await tester.pumpAndSettle();
    expect(find.text('20.02.2027'), findsOneWidget);
    expect(calls, isEmpty);
    await _tap(tester, 'usb-confirm');
    expect(calls.single.arguments, {'to': '2027-02-20'});
  });

  testWidgets('a refused change says so', (tester) async {
    await _pump(tester, [_state(due: true)], allowed: false);
    await _tap(tester, 'usb-switch');
    await _tap(tester, 'usb-confirm');
    expect(_key('snack-fail'), findsOneWidget);
    await tester.pump(const Duration(seconds: 10));
  });

  test('an unknown running kind is not a window', () {
    final windows = UsbWindows.fromMap({..._state(), 'running': 'OTHER'});
    expect(windows.running, isNull);
  });
}
