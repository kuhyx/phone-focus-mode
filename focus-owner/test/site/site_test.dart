import 'dart:math';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/enforcement_record.dart';
import 'package:focus_owner/policy.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:focus_owner/site/site_config.dart';
import 'package:focus_owner/site/site_shell.dart';
import 'package:focus_owner/site/store.dart';
import 'package:material_ui/material_ui.dart';

SimPhone _phone() {
  writeStore(null);
  return SimPhone(clock: () => DateTime(2030, 5, 6, 12));
}

EnforcementRecord _last(SimPhone phone) =>
    EnforcementRecord.latestPass(EnforcementRecord.parseLines(phone.log))!;

void main() {
  test('home, away, hysteresis, curfew, no fix, lockdown', () {
    final phone = _phone();
    expect(_last(phone).reason, 'AT_HOME');
    expect(phone.hiddenApps, contains('com.example.video'));
    expect(phone.hiddenApps, isNot(contains('com.android.dialer')));

    final home = places['Home']!;
    phone.change(() => phone.position = Point(home.x + 170, home.y));
    expect(_last(phone).reason, 'AT_HOME', reason: 'inside the slack');
    phone.change(() => phone.position = Point(home.x + 400, home.y));
    expect(_last(phone).reason, 'AWAY');
    expect(phone.hiddenApps, {'com.example.shortclips'});
    phone.change(() => phone.position = Point(home.x + 170, home.y));
    expect(_last(phone).reason, 'AWAY', reason: 'slack only from inside');

    phone.change(() => phone.gps = false);
    expect(_last(phone).reason, 'LOCATION_UNKNOWN');
    phone.change(() {
      phone
        ..gps = true
        ..position = home
        ..pickedMinutes = 23 * 60;
    });
    expect(_last(phone).reason, 'CURFEW');
    expect(phone.hiddenApps, contains('com.example.chat'));

    phone.setLockdown(on: true);
    phone.change(() => phone.position = places['Office']!);
    expect(_last(phone).reason, 'WORKDAY_LOCKDOWN');
  });

  test('state survives a reload', () {
    final phone = _phone();
    phone.change(() => phone.position = places['Library']!);
    final again = SimPhone();
    expect(again.position, places['Library']);
    expect(again.log, phone.log);
  });

  test('parses hosts and builds files the app can read', () {
    final hosts = parseHosts(
      '0.0.0.0 a.example.com # x\nhttps://B.example.org/p\nnope',
    );
    expect(hosts.good, ['a.example.com', 'b.example.org']);
    expect(hosts.bad, ['nope']);
    expect(parseTime('24:00'), isNull);
    const config = SiteConfig();
    expect(FocusPolicy.fromJson(config.toPolicy()).home.radiusM, 150);
    expect(config.hostsFile, contains('0.0.0.0 video.example.com'));
    expect(config.scheduleFile, contains('NIGHT_CURFEW_START="2230"'));
  });

  for (final size in const [Size(390, 844), Size(1280, 800)]) {
    testWidgets('shows the app at $size', (tester) async {
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(SiteApp(phone: _phone()));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('card-state')), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('the map stays readable beside the phone', (tester) async {
    tester.view.physicalSize = const Size(1280, 800);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final semantics = tester.ensureSemantics();
    await tester.pumpWidget(SiteApp(phone: _phone()));
    await tester.pumpAndSettle();
    expect(find.semantics.byLabel('Office'), findsOne);
    semantics.dispose();
  });

  testWidgets('the lock demo opens, hides apps and closes', (tester) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final phone = _phone();
    final log = List.of(phone.log);
    await tester.pumpWidget(SiteApp(phone: phone));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('lock-demo-open')));
    await tester.pumpAndSettle();
    expect(find.text('video'), findsNothing);
    await tester.tap(find.text('Away'));
    await tester.pumpAndSettle();
    expect(find.text('video'), findsOneWidget);
    expect(find.text('shortclips'), findsNothing);
    await tester.tap(find.byKey(const Key('lock-demo-close')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('lock-demo-close')), findsNothing);
    await tester.tap(find.byKey(const Key('lock-demo-open')));
    await tester.pumpAndSettle();
    await tester.sendKeyEvent(LogicalKeyboardKey.escape);
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('lock-demo-close')), findsNothing);
    expect(phone.log, log);
  });
}
