// StatusPage widget behaviour.

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/device_policy.dart';
import 'package:focus_owner/main.dart';
import 'package:focus_owner/policy.dart';
import 'package:design_system/design_system.dart';
import 'package:kuhy_credit/kuhy_credit.dart';
import 'package:material_ui/material_ui.dart';

/// Builds a channel whose handler answers from [responses], recording calls.
({MethodChannel channel, List<MethodCall> calls}) _fakeChannel(
  Map<String, Object?> responses,
) {
  const channel = MethodChannel('test/device_policy');
  final calls = <MethodCall>[];
  // hasHomeLocation is read on every status refresh, so it is defaulted here
  // rather than restated in each widget test. An explicit stub still wins,
  // which is what the geofence-state tests rely on.
  final stubs = {'hasHomeLocation': false, ...responses};
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, (call) async {
        calls.add(call);
        if (!stubs.containsKey(call.method)) {
          throw PlatformException(code: 'unimplemented', message: 'no stub');
        }
        return stubs[call.method];
      });
  return (channel: channel, calls: calls);
}

Map<String, Object?> _statusMap({bool isDeviceOwner = false}) => {
  'packageName': 'com.kuhy.focus_owner',
  'isDeviceOwner': isDeviceOwner,
  'isAdminActive': isDeviceOwner,
  'sdkInt': 36,
  'restrictionsApplied': false,
  'blocks': isDeviceOwner ? 'HOLD' : 'OPEN',
};

/// Minimal policy so widget tests never touch the (empty) test rootBundle.
Future<FocusPolicy> _stubPolicy() async => FocusPolicy.fromJson({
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
  'workout_unblock_domains': ['youtube.com'],
  'browser_packages': <String>[],
});

/// An [Icon] whose spoken label contains [text].
Finder _spoken(String text) => find.byWidgetPredicate(
  (w) => w is Icon && (w.semanticLabel ?? '').contains(text),
);

/// The value glyph of the status row with [key] (its last icon).
Icon _rowIcon(WidgetTester tester, String key) => tester.widget<Icon>(
  find.descendant(of: find.byKey(Key(key)), matching: find.byType(Icon)).last,
);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('StatusPage', () {
    testWidgets('says so when not device owner', (tester) async {
      final fake = _fakeChannel({'status': _statusMap()});
      await tester.pumpWidget(
        MaterialApp(
          home: StatusPage(
            policy: DevicePolicy(fake.channel),
            loadFocusPolicy: _stubPolicy,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byType(KuhyCredit), findsOneWidget);
      // "Nothing is enforced" is the owner row's danger-coloured cross.
      final owner = _rowIcon(tester, 'row-owner');
      expect(owner.icon, Icons.cancel);
      expect(owner.color, AppPalette.danger);
    });

    testWidgets('has no way to release the device owner', (tester) async {
      final fake = _fakeChannel({'status': _statusMap(isDeviceOwner: true)});
      await tester.pumpWidget(
        MaterialApp(
          home: StatusPage(
            policy: DevicePolicy(fake.channel),
            loadFocusPolicy: _stubPolicy,
          ),
        ),
      );
      await tester.pumpAndSettle();

      // It had one until 2026-12-29: a tap on the lock and one confirmation
      // ended focus mode (kuhy: "no unlock method").
      expect(find.byKey(const Key('set-home')), findsOneWidget);
      expect(find.byKey(const Key('release-owner')), findsNothing);
      expect(find.byIcon(Icons.lock_open), findsNothing);
      expect(_spoken('elease'), findsNothing);
      // The old "none (inert build)" label was a leftover from before this app
      // enforced anything, and it stayed on screen for weeks while YouTube was
      // in fact being hidden. With no pass recorded the honest answer is that
      // nothing is known yet, not that nothing is applied.
      // That row now lives in the details sheet, one tap away.
      expect(_spoken('no pass recorded yet'), findsNothing);
      await tester.tap(find.byIcon(Icons.expand_less));
      await tester.pumpAndSettle();
      expect(_spoken('no pass recorded yet'), findsOneWidget);
      expect(find.byKey(const Key('detail-package')), findsOneWidget);
      expect(find.byKey(const Key('detail-allowed-apps')), findsOneWidget);
      expect(find.byKey(const Key('detail-workout-domains')), findsOneWidget);
    });

    testWidgets('reports when no home is set, since that means everywhere', (
      tester,
    ) async {
      // Without coordinates every pass decides LOCATION_UNKNOWN and fails
      // closed, so enforcement is permanent rather than geofenced. That is a
      // large behavioural difference and must be visible on screen.
      final fake = _fakeChannel({
        'status': _statusMap(isDeviceOwner: true),
        'hasHomeLocation': false,
      });
      await tester.pumpWidget(
        MaterialApp(
          home: StatusPage(
            policy: DevicePolicy(fake.channel),
            loadFocusPolicy: _stubPolicy,
          ),
        ),
      );
      await tester.pumpAndSettle();

      final fence = _rowIcon(tester, 'row-geofence');
      expect(fence.icon, Icons.cancel);
      expect(fence.color, AppPalette.danger);
      expect(fence.semanticLabel, contains('enforcing everywhere'));
      expect(_spoken('Set home to current location'), findsOneWidget);
      expect(find.byIcon(Icons.add_home), findsOneWidget);
    });

    testWidgets('a set home cannot be moved from the screen', (tester) async {
      final fake = _fakeChannel({
        'status': _statusMap(isDeviceOwner: true),
        'hasHomeLocation': true,
      });
      await tester.pumpWidget(
        MaterialApp(
          home: StatusPage(
            policy: DevicePolicy(fake.channel),
            loadFocusPolicy: _stubPolicy,
          ),
        ),
      );
      await tester.pumpAndSettle();

      final fence = _rowIcon(tester, 'row-geofence');
      expect(fence.icon, Icons.check_circle);
      expect(fence.color, AppPalette.accent);
      // A home set in the wrong place reads as AWAY for ever: an off switch.
      expect(find.byKey(const Key('set-home')), findsNothing);
      expect(find.byKey(const Key('open-accounts')), findsNothing);
    });

    testWidgets('without the role one button opens the accounts', (
      tester,
    ) async {
      final fake = _fakeChannel({
        'status': _statusMap(),
        'hasHomeLocation': true,
        'openAccounts': true,
      });
      await tester.pumpWidget(
        MaterialApp(
          home: StatusPage(
            policy: DevicePolicy(fake.channel),
            loadFocusPolicy: _stubPolicy,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('lock-vpn')), findsNothing);
      await tester.tap(find.byKey(const Key('open-accounts')));
      await tester.pumpAndSettle();
      expect(fake.calls.map((c) => c.method), contains('openAccounts'));
    });
  });
}

/// One JSON-lines record, as the platform channel returns them.
