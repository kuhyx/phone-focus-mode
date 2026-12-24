/// The map and the switches that change what the phone can tell.
library;

import 'package:design_system/design_system.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:focus_owner/site/site_config.dart';
import 'package:focus_owner/site/town_map.dart';
import 'package:material_ui/material_ui.dart';

/// Where the phone is, what time it is, and the passes' inputs.
class MapPage extends StatelessWidget {
  const MapPage({required this.phone, super.key});

  final SimPhone phone;

  String get _verdict {
    if (!phone.deviceOwner) return 'Released: nothing is hidden.';
    final n = phone.hiddenApps.length;
    return '$n of ${installedApps.length} apps hidden.';
  }

  @override
  Widget build(BuildContext context) {
    return ListView(
      padding: const EdgeInsets.all(AppSpacing.md),
      children: [
        const Text(
          'An invented town. Tap it to carry the phone somewhere. The gold '
          'circle is the home zone; the outer ring is the slack before the '
          'phone counts as away.',
        ),
        const SizedBox(height: AppSpacing.md),
        TownMap(phone: phone),
        const SizedBox(height: AppSpacing.md),
        Text(_verdict, key: const Key('verdict')),
        Wrap(
          spacing: AppSpacing.sm,
          children: [
            for (final name in places.keys)
              OutlinedButton(
                key: Key('go-$name'),
                onPressed: () =>
                    phone.change(() => phone.position = places[name]!),
                child: Text(name),
              ),
          ],
        ),
        SwitchListTile(
          title: const Text('GPS has a fix'),
          value: phone.gps,
          onChanged: (v) => phone.change(() => phone.gps = v),
        ),
        SwitchListTile(
          title: const Text('Connected to the home Wi-Fi'),
          value: phone.homeWifi,
          onChanged: (v) => phone.change(() => phone.homeWifi = v),
        ),
        SwitchListTile(
          title: const Text('Workday lockdown (a missed morning alarm)'),
          value: phone.lockdownThrough != null,
          onChanged: (v) => phone.setLockdown(on: v),
        ),
        SwitchListTile(
          title: const Text('Follow the real clock'),
          value: phone.pickedMinutes == null,
          onChanged: (v) => phone.change(
            () => phone.pickedMinutes = v ? null : phone.minutes,
          ),
        ),
        Row(
          children: [
            const Icon(Icons.schedule),
            Expanded(
              child: Slider(
                key: const Key('clock'),
                max: 1439,
                divisions: 95 * 3,
                value: phone.minutes.toDouble(),
                label: formatTime(phone.minutes),
                onChanged: (v) =>
                    phone.change(() => phone.pickedMinutes = v.round()),
              ),
            ),
            Text(formatTime(phone.minutes)),
          ],
        ),
        const SizedBox(height: AppSpacing.md),
        OutlinedButton.icon(
          key: const Key('reset-demo'),
          onPressed: phone.reset,
          icon: const Icon(Icons.restart_alt),
          label: const Text('Start the demo over'),
        ),
      ],
    );
  }
}
