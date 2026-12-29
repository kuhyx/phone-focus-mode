// What the status page shows while the app has no device-owner role and the
// script on the phone does the blocking.
//
// Red means that something is open. On 2026-12-29 every pass without the role
// was logged as failed, so the page showed a big red error while all 24 apps
// were blocked.

import 'dart:convert';

import 'package:design_system/design_system.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/device_policy.dart';
import 'package:focus_owner/main.dart';
import 'package:focus_owner/policy.dart';
import 'package:material_ui/material_ui.dart';

/// What the phone answers; a test changes it while the page is open.
String _blocks = 'HOLD';
String _reason = 'AT_HOME';
String? _failure;

Future<void> _pumpPage(WidgetTester tester) async {
  const channel = MethodChannel('test/blocks');
  tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(
    channel,
    (call) async => switch (call.method) {
      'status' => {
        'packageName': 'com.kuhy.focus_owner',
        'isDeviceOwner': false,
        'sdkInt': 37,
        'restrictionsApplied': false,
        'blocks': _blocks,
      },
      'hasHomeLocation' => true,
      'readEnforcementLog' => [
        jsonEncode({
          'ts': DateTime.now().millisecondsSinceEpoch,
          'reason': _reason,
          'distance_m': 12.0,
          'threshold_m': 180.0,
          'home_configured': true,
          'fix': {'age_ms': 1000, 'provider': 'gps', 'outcome': 'ACTIVE_OK'},
          'curfew_active': false,
          'counts': {'to_hide': 24, 'to_show': 60},
          'failure': _failure,
        }),
      ],
      _ => throw PlatformException(code: 'unimplemented'),
    },
  );
  await tester.pumpWidget(
    MaterialApp(
      theme: buildDarkTheme(),
      home: const StatusPage(
        policy: DevicePolicy(channel),
        loadFocusPolicy: _policy,
      ),
    ),
  );
  await tester.pumpAndSettle();
}

Future<FocusPolicy> _policy() async => FocusPolicy.fromJson({
  'schema_version': kSupportedSchemaVersion,
  'home': {
    'latitude': null,
    'longitude': null,
    'radius_m': 150.0,
    'hysteresis_m': 30.0,
  },
  'curfew': {'start': '23:00', 'end': '05:00'},
  'launcher_package': 'com.launcher',
  'allowed_packages': ['com.good'],
  'night_allowed_packages': <String>[],
  'never_disable_prefixes': <String>[],
  'workout_unblock_domains': <String>[],
  'browser_packages': <String>[],
});

Icon _state(WidgetTester tester) => tester.widget<Icon>(
  find.descendant(
    of: find.byKey(const Key('card-state')),
    matching: find.byType(Icon),
  ),
);

Finder get _red =>
    find.byWidgetPredicate((w) => w is Icon && w.color == AppPalette.danger);

void main() {
  setUp(() {
    _blocks = 'HOLD';
    _reason = 'AT_HOME';
    _failure = null;
  });

  testWidgets('every app blocked: the place, and nothing red', (tester) async {
    await _pumpPage(tester);
    expect(_state(tester).icon, Icons.home);
    expect(find.text('24'), findsOneWidget);
    expect(_red, findsNothing);
    expect(find.byIcon(Icons.cancel), findsNothing);
    expect(find.byKey(const Key('open-accounts')), findsOneWidget);

    await tester.tap(find.byKey(const Key('details-toggle')));
    await tester.pumpAndSettle();
    expect(find.byIcon(Icons.terminal), findsNWidgets(2));
    expect(_red, findsNothing);
    expect(find.byIcon(Icons.cancel), findsNothing);
  });

  testWidgets('an open app is red, whatever the pass decided', (tester) async {
    _blocks = 'OPEN';
    await _pumpPage(tester);
    expect(_state(tester).icon, Icons.gpp_bad);
    expect(_state(tester).color, AppPalette.danger);
    expect(_state(tester).semanticLabel, contains('is open'));
    expect(find.byIcon(Icons.cancel), findsOneWidget);
  });

  testWidgets('a failed pass stays an error', (tester) async {
    _failure = 'policy unreadable';
    await _pumpPage(tester);
    expect(_state(tester).icon, Icons.error);
  });

  testWidgets('an answer that is not known is no block', (tester) async {
    _blocks = 'SOMETHING';
    await _pumpPage(tester);
    expect(_state(tester).icon, Icons.gpp_bad);
  });

  testWidgets('while the phone still blocks, the page looks again by itself', (
    tester,
  ) async {
    _blocks = 'PENDING';
    await _pumpPage(tester);
    expect(_state(tester).icon, Icons.hourglass_top);
    expect(find.byIcon(Icons.hourglass_top), findsNWidgets(2));
    expect(_red, findsNothing);

    _blocks = 'HOLD';
    await tester.pump(const Duration(seconds: 10));
    await tester.pumpAndSettle();
    expect(_state(tester).icon, Icons.home);
  });

  testWidgets('opening the app again shows the state of now', (tester) async {
    await _pumpPage(tester);
    expect(_state(tester).icon, Icons.home);

    _reason = 'AWAY';
    for (final state in [
      AppLifecycleState.inactive,
      AppLifecycleState.hidden,
      AppLifecycleState.paused,
      AppLifecycleState.hidden,
      AppLifecycleState.inactive,
      AppLifecycleState.resumed,
    ]) {
      tester.binding.handleAppLifecycleStateChanged(state);
    }
    await tester.pumpAndSettle();
    expect(_state(tester).icon, Icons.directions_walk);
  });
}
