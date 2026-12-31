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
    final n = phone.hiddenApps.length;
    return '$n/${installedApps.length}';
  }

  @override
  Widget build(BuildContext context) {
    return ListView(
      padding: const EdgeInsets.all(AppSpacing.md).add(AppPage.room),
      children: [
        const Row(
          children: [
            Icon(Icons.touch_app),
            SizedBox(width: AppSpacing.sm),
            Text('Tap'),
          ],
        ),
        const SizedBox(height: AppSpacing.sm),
        TownMap(phone: phone),
        const SizedBox(height: AppSpacing.md),
        Row(
          children: [
            const Icon(Icons.visibility_off),
            const SizedBox(width: AppSpacing.sm),
            Text(
              _verdict,
              key: const Key('verdict'),
              semanticsLabel: '$_verdict apps hidden',
            ),
          ],
        ),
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
        CheckboxListTile(
          secondary: const Icon(Icons.gps_fixed),
          title: const Text('GPS'),
          value: phone.gps,
          onChanged: (v) => phone.change(() => phone.gps = v!),
        ),
        CheckboxListTile(
          secondary: const Icon(Icons.wifi),
          title: const Text('Wi-Fi'),
          value: phone.homeWifi,
          onChanged: (v) => phone.change(() => phone.homeWifi = v!),
        ),
        CheckboxListTile(
          secondary: const Icon(Icons.lock),
          title: const Text('Lockdown'),
          value: phone.lockdownThrough != null,
          onChanged: (v) => phone.setLockdown(on: v!),
        ),
        CheckboxListTile(
          secondary: const Icon(Icons.update),
          title: const Text('Live'),
          value: phone.pickedMinutes == null,
          onChanged: (v) => phone.change(
            () => phone.pickedMinutes = v! ? null : phone.minutes,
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
          label: const Text('Reset'),
        ),
      ],
    );
  }
}
