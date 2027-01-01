// Every screen, sheet and dialog of the app and of its browser version, held
// to WCAG 2.2 AAA. The channel is a fake and the phone an invented one.
import 'package:design_system/testing.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/debug_log_page.dart';
import 'package:focus_owner/device_policy.dart';
import 'package:focus_owner/main.dart';
import 'package:focus_owner/policy.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:focus_owner/site/site_shell.dart';
import 'package:focus_owner/site/store.dart';
import 'package:material_ui/material_ui.dart';

const _channel = MethodChannel('test/device_policy_wcag');

/// A phone that answers from [status]; null status makes the read fail.
void _fake(Map<String, Object?>? status, {bool home = false}) {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, (call) async {
        return switch (call.method) {
          'status' when status != null => status,
          'hasHomeLocation' => home,
          'readEnforcementLog' => <Object?>[],
          _ => throw PlatformException(code: 'no', message: 'no stub'),
        };
      });
}

Map<String, Object?> _status({required bool owner}) => {
  'packageName': 'com.kuhy.focus_owner',
  'isDeviceOwner': owner,
  'sdkInt': 36,
  'restrictionsApplied': false,
  'blocks': owner ? 'HOLD' : 'OPEN',
};

Widget _page({FocusPolicy? policy}) => FocusOwnerApp(
  home: StatusPage(
    policy: const DevicePolicy(_channel),
    loadFocusPolicy: () async =>
        policy ?? (throw const FormatException('bad asset')),
  ),
);

/// A phone-sized window: 411 x 914 dp.
void _phoneView(WidgetTester tester) {
  tester.view
    ..physicalSize = const Size(1080, 2400)
    ..devicePixelRatio = 2.625;
  addTearDown(tester.view.reset);
}

Future<void> _show(WidgetTester tester, Widget widget) async {
  _phoneView(tester);
  await tester.pumpWidget(widget);
  await tester.pumpAndSettle();
}

SimPhone _phone() {
  writeStore(null);
  return SimPhone(clock: () => DateTime(2030, 5, 6, 12));
}

Future<void> _tap(WidgetTester tester, Finder finder) async {
  await tester.ensureVisible(finder);
  await tester.pumpAndSettle();
  await tester.tap(finder);
  await tester.pumpAndSettle();
}

void main() {
  // A tap that misses would leave a view unaudited.
  WidgetController.hitTestWarningShouldBeFatal = true;

  testWidgets('a phone that cannot be read holds WCAG AAA', (tester) async {
    _fake(null);
    await _show(tester, _page());
    await expectWcagAaa(tester);
  });

  for (final owner in [true, false]) {
    testWidgets('status (owner: $owner), no policy, holds WCAG AAA', (
      tester,
    ) async {
      _fake(_status(owner: owner));
      await _show(tester, _page());
      await expectWcagAaa(tester);
    });
  }

  testWidgets('the VPN lock question holds WCAG AAA', (tester) async {
    _fake(_status(owner: true), home: true);
    await _show(tester, _page());
    await _tap(tester, find.byKey(const Key('lock-vpn')));
    await expectWcagAaa(tester);
  });

  testWidgets('the demo phone, its sheets and log hold WCAG AAA', (
    tester,
  ) async {
    final phone = _phone();
    await _show(tester, SiteApp(phone: phone));
    await expectWcagAaa(tester);

    await _tap(tester, find.byKey(const Key('hidden-list')));
    await expectWcagAaa(tester);
    tester.state<NavigatorState>(find.byType(Navigator).last).pop();
    await tester.pumpAndSettle();
    expect(find.byType(BottomSheet), findsNothing);

    await _tap(tester, find.byKey(const Key('row-debug')));
    expect(find.byType(DebugLogPage), findsOneWidget);
    await expectWcagAaa(tester);

    await _tap(tester, find.byType(ExpansionTile).first);
    await expectWcagAaa(tester);
  });

  testWidgets('the empty log holds WCAG AAA', (tester) async {
    await _show(tester, const FocusOwnerApp(home: DebugLogPage(records: [])));
    expect(find.byKey(const Key('log-empty')), findsOneWidget);
    await expectWcagAaa(tester);
  });

  testWidgets('the demo map and rules hold WCAG AAA', (tester) async {
    await _show(tester, SiteApp(phone: _phone()));
    await _tap(tester, find.byIcon(Icons.map));
    await expectWcagAaa(tester);
    await _tap(tester, find.byIcon(Icons.tune));
    await expectWcagAaa(tester);
  });

  testWidgets('the lock demo holds WCAG AAA', (tester) async {
    await _show(tester, SiteApp(phone: _phone()));
    await _tap(tester, find.byKey(const Key('lock-demo-open')));
    await expectWcagAaa(tester);
  });
}
