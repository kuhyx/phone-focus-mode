import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/debug_log_page.dart';
import 'package:focus_owner/enforcement_record.dart';
import 'package:focus_owner/enforcement_status_card.dart';
import 'package:design_system/design_system.dart';
import 'package:material_ui/material_ui.dart';

part 'card_fixtures.dart';

void main() {
  group('EnforcementStatusCard', () {
    testWidgets('shows an empty hourglass when no pass has run yet', (
      tester,
    ) async {
      await _pump(tester, null);
      expect(find.byKey(const Key('card-empty')), findsOneWidget);
    });

    testWidgets('shows the reason, distance and curfew state', (tester) async {
      await _pump(tester, _record());
      expect(_state(tester).icon, Icons.home);
      expect(_state(tester).color, AppPalette.accent);
      expect(_inRow('row-distance', '42 m'), findsOneWidget);
      expect(_inRow('row-distance', '180 m'), findsOneWidget);
      expect(
        _icon(Icons.toggle_off, color: AppPalette.mutedOnDark),
        findsOneWidget,
      );
      expect(_inRow('row-curfew', '23:00-05:00'), findsOneWidget);
      expect(_inRow('row-apps', '3'), findsOneWidget);
      expect(_inRow('row-apps', '58'), findsOneWidget);
    });

    testWidgets('LOCATION_UNKNOWN is distinguishable from AT_HOME', (
      tester,
    ) async {
      // The core of the bug being fixed: these two apply the identical sweep,
      // so without this the phone gives no way to tell them apart.
      await _pump(tester, _record(reason: 'LOCATION_UNKNOWN', distanceM: null));
      expect(_state(tester).icon, Icons.location_disabled);
      expect(_state(tester).color, AppPalette.danger);
      expect(_state(tester).semanticLabel, contains('as if you were at home'));
      expect(_spoken('unknown - no location fix'), findsOneWidget);
    });

    testWidgets('a missing home is called out rather than shown as AT_HOME', (
      tester,
    ) async {
      await _pump(tester, _record(homeConfigured: false));
      expect(_state(tester).icon, Icons.add_home);
      expect(_state(tester).color, AppPalette.danger);
      expect(_spoken('no home set'), findsOneWidget);
    });

    testWidgets('a failed pass reports the failure', (tester) async {
      await _pump(tester, _record(failure: 'policy unreadable'));
      expect(_state(tester).icon, Icons.error);
      expect(_state(tester).semanticLabel, contains('policy unreadable'));
      expect(find.textContaining('policy unreadable'), findsNothing);
    });

    testWidgets('an implausibly vague fix is flagged', (tester) async {
      await _pump(tester, _record(fixAccuracyM: 1400.0));
      expect(_icon(Icons.blur_on, color: AppPalette.warning), findsOneWidget);
      final accuracy = tester.widget<Text>(find.text('±1400 m'));
      expect(accuracy.style?.color, AppPalette.danger);
    });

    testWidgets('a precise fix is not flagged', (tester) async {
      await _pump(tester, _record());
      expect(_icon(Icons.blur_on), findsNothing);
      expect(_icon(Icons.satellite_alt), findsOneWidget);
      expect(find.text('45 s'), findsOneWidget);
    });

    testWidgets('curfew renders as active when it is', (tester) async {
      await _pump(tester, _record(reason: 'CURFEW', curfewActive: true));
      expect(_state(tester).icon, Icons.bedtime);
      expect(_icon(Icons.toggle_on, color: AppPalette.warning), findsOneWidget);
    });

    testWidgets('a stalled schedule is called out', (tester) async {
      await _pump(tester, _record(tsOffsetMinutes: 90));
      expect(find.byKey(const Key('age-stale')), findsOneWidget);
      expect(_icon(Icons.timer_off, color: AppPalette.danger), findsOneWidget);
    });

    testWidgets('a fresh pass shows its age, not a stall', (tester) async {
      await _pump(tester, _record(tsOffsetMinutes: 5));
      expect(find.byKey(const Key('age')), findsOneWidget);
      expect(find.text('5 min'), findsOneWidget);
    });

    testWidgets('changes made this pass are shown when non-zero', (
      tester,
    ) async {
      await _pump(tester, _record());
      expect(_icon(Icons.remove_circle_outline), findsNothing);
      await _pump(tester, _record(hidDelta: 2));
      expect(_icon(Icons.remove_circle_outline), findsOneWidget);
      expect(_inRow('row-apps', '2'), findsOneWidget);
    });

    testWidgets('each hidden app can be opened to show why', (tester) async {
      await _pump(tester, _record());
      await tester.tap(find.byKey(const Key('hidden-list')));
      await tester.pumpAndSettle();
      expect(find.text('com.google.android.youtube'), findsOneWidget);
      expect(_icon(Icons.block, color: AppPalette.danger), findsOneWidget);
      expect(_spoken('always blocked, everywhere'), findsOneWidget);
    });

    testWidgets('no hidden apps means no expander', (tester) async {
      await _pump(tester, _record(hidden: const []));
      expect(find.byKey(const Key('hidden-list')), findsNothing);
    });

    testWidgets('never renders anything that looks like a coordinate', (
      tester,
    ) async {
      // The record carries no latitude/longitude by design; this pins that the
      // screen cannot start showing one.
      await _pump(tester, _record());
      final texts = tester
          .widgetList<Text>(find.byType(Text))
          .map((t) => t.data ?? '')
          .join(' ');
      expect(RegExp(r'\d{1,3}\.\d{4,}').hasMatch(texts), isFalse);
    });

    testWidgets('the log button is reachable', (tester) async {
      var opened = false;
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: SingleChildScrollView(
              child: EnforcementStatusCard(
                record: _record(),
                onOpenLog: () => opened = true,
              ),
            ),
          ),
        ),
      );
      await tester.tap(find.byKey(const Key('row-debug')));
      expect(opened, isTrue);
    });

    testWidgets('the location rows re-acquire a fix only when wired', (
      tester,
    ) async {
      var tapped = 0;
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: EnforcementStatusCard(
              record: _record(),
              onOpenLog: () {},
              onRefreshLocation: () => tapped++,
            ),
          ),
        ),
      );
      await tester.tap(find.byKey(const Key('row-fix')));
      await tester.tap(find.byKey(const Key('row-distance')));
      expect(tapped, 2);

      // Without the callback the row takes no tap.
      await _pump(tester, _record());
      final row = find.descendant(
        of: find.byKey(const Key('row-fix')),
        matching: find.byType(ListTile),
      );
      expect(tester.widget<ListTile>(row).onTap, isNull);
    });
  });

  group('DebugLogPage', () {
    testWidgets('shows an empty hourglass when empty', (tester) async {
      await tester.pumpWidget(
        const MaterialApp(home: DebugLogPage(records: [])),
      );
      expect(find.byKey(const Key('log-empty')), findsOneWidget);
    });

    testWidgets('lists passes newest first and expands one', (tester) async {
      await tester.pumpWidget(
        MaterialApp(
          home: DebugLogPage(
            records: [
              _record(reason: 'AWAY', distanceM: 10400.0),
              _record(),
            ],
          ),
        ),
      );
      final tiles = find.byType(ExpansionTile);
      expect(
        find.descendant(
          of: tiles.first,
          matching: _icon(Icons.directions_walk),
        ),
        findsOneWidget,
      );
      expect(find.text('10.4 km'), findsOneWidget);

      await tester.tap(_icon(Icons.directions_walk));
      await tester.pumpAndSettle();
      expect(_icon(Icons.gps_fixed), findsOneWidget);
      expect(find.byKey(const Key('log-copy')), findsOneWidget);
    });

    testWidgets('a failed pass is marked in the list', (tester) async {
      await tester.pumpWidget(
        MaterialApp(
          home: DebugLogPage(records: [_record(failure: 'policy unreadable')]),
        ),
      );
      expect(_icon(Icons.error, color: AppPalette.danger), findsOneWidget);
      await tester.tap(_icon(Icons.error, color: AppPalette.danger));
      await tester.pumpAndSettle();
      expect(_spoken('Failure: policy unreadable'), findsOneWidget);
    });

    testWidgets('copying a record does not throw', (tester) async {
      await tester.pumpWidget(
        MaterialApp(home: DebugLogPage(records: [_record()])),
      );
      await tester.tap(_icon(Icons.home, color: AppPalette.accent));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('log-copy')));
      await tester.pumpAndSettle();
    });
  });
}
