/// The lock, seen from the phone's home screen: pick a situation and watch
/// which of the invented apps are left. A full page with a close button; it
/// locks nothing and saves nothing.
library;

import 'package:design_system/design_system.dart';
import 'package:flutter/services.dart';
import 'package:focus_owner/policy.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:material_ui/material_ui.dart';

/// The moments the demo can show, in the order of its buttons.
enum Moment {
  /// Outside the home fence.
  away('Away', Icons.flight),

  /// At home, by day.
  home('Home', Icons.home),

  /// At home, at night.
  curfew('Curfew', Icons.bedtime),

  /// A workday lockdown.
  lockdown('Lockdown', Icons.lock);

  const Moment(this.label, this.icon);

  /// The word on its button.
  final String label;

  /// The picture beside the word.
  final IconData icon;
}

/// The full-page demo, drawn with the visitor's own rules.
class LockDemo extends StatefulWidget {
  const LockDemo({required this.phone, super.key});

  final SimPhone phone;

  @override
  State<LockDemo> createState() => _LockDemoState();
}

class _LockDemoState extends State<LockDemo> {
  Moment _moment = Moment.home;

  @override
  Widget build(BuildContext context) {
    final config = widget.phone.config;
    final policy = FocusPolicy.fromJson(config.toPolicy());
    final left = [
      for (final app in installedApps)
        if (hideReason(
              config,
              policy,
              app,
              away: _moment == Moment.away,
              lockdown: _moment == Moment.lockdown,
              curfew: _moment == Moment.curfew,
            ) ==
            null)
          app,
    ];
    // Esc closes it, as on any full-screen dialog.
    return CallbackShortcuts(
      bindings: {
        const SingleActivator(LogicalKeyboardKey.escape): () =>
            Navigator.of(context).pop(),
      },
      child: Focus(
        autofocus: true,
        child: Scaffold(
          appBar: AppBar(
            leading: Center(
              child: IconButton(
                key: const Key('lock-demo-close'),
                tooltip: 'Close',
                icon: const Icon(Icons.close),
                onPressed: () => Navigator.of(context).pop(),
              ),
            ),
            title: const Text('Demo'),
          ),
          body: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 420),
              child: ListView(
                padding: const EdgeInsets.all(AppSpacing.md),
                children: [
                  Wrap(
                    spacing: AppSpacing.sm,
                    runSpacing: AppSpacing.sm,
                    alignment: WrapAlignment.center,
                    children: [
                      for (final moment in Moment.values)
                        ChoiceChip(
                          avatar: Icon(moment.icon),
                          showCheckmark: false,
                          label: Text(moment.label),
                          selected: _moment == moment,
                          onSelected: (_) => setState(() => _moment = moment),
                        ),
                    ],
                  ),
                  const SizedBox(height: AppSpacing.md),
                  Row(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      const Icon(Icons.visibility_off),
                      const SizedBox(width: AppSpacing.sm),
                      Text(
                        '${installedApps.length - left.length}/'
                        '${installedApps.length}',
                        key: const Key('lock-demo-count'),
                        semanticsLabel:
                            '${installedApps.length - left.length} of '
                            '${installedApps.length} apps hidden',
                      ),
                    ],
                  ),
                  const SizedBox(height: AppSpacing.md),
                  Wrap(
                    alignment: WrapAlignment.center,
                    runSpacing: AppSpacing.md,
                    children: [for (final app in left) _Icon(app: app)],
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// One app left on the home screen.
class _Icon extends StatelessWidget {
  const _Icon({required this.app});

  final String app;

  static const Map<String, IconData> _icons = {
    'com.android.dialer': Icons.phone,
    'com.android.settings': Icons.settings,
    'com.example.bank': Icons.account_balance,
    'com.example.chat': Icons.chat,
    'com.example.games': Icons.sports_esports,
    'com.example.maps': Icons.map,
    'com.example.music': Icons.music_note,
    'com.example.notes': Icons.note,
    'com.example.reader': Icons.menu_book,
    'com.example.shortclips': Icons.movie_filter,
    'com.example.social': Icons.group,
    'com.example.video': Icons.play_circle,
  };

  @override
  Widget build(BuildContext context) => SizedBox(
    width: 90,
    child: Column(
      children: [
        CircleAvatar(
          radius: 28,
          backgroundColor: Theme.of(context).colorScheme.surfaceContainerHigh,
          child: Icon(_icons[app] ?? Icons.apps, color: AppPalette.accent),
        ),
        const SizedBox(height: 4),
        Text(app.split('.').last, overflow: TextOverflow.ellipsis),
      ],
    ),
  );
}
