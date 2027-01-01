/// Write your own rules; try them on the invented phone; download the files.
library;

import 'package:design_system/design_system.dart';
import 'package:focus_owner/site/download.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:focus_owner/site/site_config.dart';
import 'package:material_ui/material_ui.dart';

/// The hosts and schedule builder.
class BuilderPage extends StatefulWidget {
  const BuilderPage({required this.phone, this.save = downloadText, super.key});

  final SimPhone phone;

  /// Hands a built file to the visitor.
  final void Function(String name, String text) save;

  @override
  State<BuilderPage> createState() => _BuilderPageState();
}

class _BuilderPageState extends State<BuilderPage> {
  final Map<String, TextEditingController> _fields = {};
  bool _curfewOn = true;
  List<String> _problems = const [];

  @override
  void initState() {
    super.initState();
    _fill(widget.phone.config);
  }

  void _fill(SiteConfig c) {
    _curfewOn = c.curfewOn;
    final values = {
      'radius': '${c.radiusM}',
      'hysteresis': '${c.hysteresisM}',
      'start': formatTime(c.curfewStart),
      'end': formatTime(c.curfewEnd),
      'sites': c.blockedSites.join('\n'),
      'day': c.dayApps.join('\n'),
      'night': c.nightApps.join('\n'),
      'lockdown': c.lockdownApps.join('\n'),
      'always': c.alwaysBlocked.join('\n'),
      'never': c.neverHide.join('\n'),
    };
    for (final MapEntry(:key, :value) in values.entries) {
      (_fields[key] ??= TextEditingController()).text = value;
    }
  }

  @override
  void dispose() {
    for (final field in _fields.values) {
      field.dispose();
    }
    super.dispose();
  }

  /// Takes the typed rules, or lists what is wrong and takes none of them.
  SiteConfig? _read() {
    final problems = <String>[];
    String text(String key) => _fields[key]!.text;
    int number(String key, String name, int min, int max) {
      final value = int.tryParse(text(key).trim());
      if (value != null && value >= min && value <= max) return value;
      problems.add('$name: $min–$max');
      return min;
    }

    int time(String key, String name) {
      final value = parseTime(text(key));
      if (value == null) problems.add('$name: 22:30');
      return value ?? 0;
    }

    List<String> list(
      String key,
      String name, [
      ({List<String> good, List<String> bad}) Function(String) parse =
          parsePackages,
    ]) {
      final result = parse(text(key));
      if (result.bad.isNotEmpty) {
        problems.add('$name: ${result.bad.take(3).join(', ')}');
      }
      return result.good;
    }

    final config = SiteConfig(
      radiusM: number('radius', 'Radius', 20, 1000),
      hysteresisM: number('hysteresis', 'Slack', 0, 500),
      curfewOn: _curfewOn,
      curfewStart: time('start', 'Start'),
      curfewEnd: time('end', 'End'),
      blockedSites: list('sites', 'Sites', parseHosts),
      dayApps: list('day', 'Day'),
      nightApps: list('night', 'Night'),
      lockdownApps: list('lockdown', 'Lockdown'),
      alwaysBlocked: list('always', 'Apps'),
      neverHide: list('never', 'Prefixes'),
    );
    setState(() => _problems = problems);
    return problems.isEmpty ? config : null;
  }

  void _apply() {
    final config = _read();
    if (config == null) return;
    widget.phone.change(() => widget.phone.config = config);
    showToast(context, '✓ Applied');
  }

  void _download(String name, String Function(SiteConfig) file) {
    final config = _read();
    if (config == null) return;
    widget.phone.change(() => widget.phone.config = config);
    widget.save(name, file(config));
  }

  Widget _heading(IconData icon, String word) => Padding(
    padding: const EdgeInsets.only(bottom: AppSpacing.sm),
    child: Row(
      children: [
        Icon(icon),
        const SizedBox(width: AppSpacing.sm),
        Text(word, style: Theme.of(context).textTheme.titleMedium),
      ],
    ),
  );

  Widget _field(
    String key,
    String label,
    IconData icon, {
    bool many = false,
    String? suffix,
    String? hint,
  }) => Padding(
    padding: const EdgeInsets.only(bottom: AppSpacing.md),
    child: TextField(
      key: Key('field-$key'),
      controller: _fields[key],
      minLines: many ? 3 : 1,
      maxLines: many ? 8 : 1,
      decoration: InputDecoration(
        labelText: label,
        prefixIcon: Icon(icon),
        suffixText: suffix,
        hintText: hint,
      ),
    ),
  );

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(AppSpacing.md).add(AppPage.room),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _field('radius', 'Radius', Icons.home, suffix: 'm'),
          _field('hysteresis', 'Slack', Icons.social_distance, suffix: 'm'),
          CheckboxListTile(
            secondary: const Icon(Icons.bedtime),
            title: const Text('Curfew'),
            value: _curfewOn,
            onChanged: (v) => setState(() => _curfewOn = v!),
          ),
          _field('start', 'Start', Icons.bedtime, hint: '22:30'),
          _field('end', 'End', Icons.wb_sunny, hint: '06:00'),
          _heading(Icons.check_circle, 'Allowed'),
          _field('day', 'Day', Icons.wb_sunny, many: true),
          _field('night', 'Night', Icons.bedtime, many: true),
          _field('lockdown', 'Lockdown', Icons.lock, many: true),
          _heading(Icons.block, 'Blocked'),
          _field('sites', 'Sites', Icons.public, many: true, hint: 'a.com'),
          _field('always', 'Apps', Icons.apps, many: true),
          _heading(Icons.visibility, 'Kept'),
          _field('never', 'Prefixes', Icons.short_text, many: true),
          for (final problem in _problems)
            Row(
              children: [
                Icon(Icons.error, color: context.statusColors.danger),
                const SizedBox(width: AppSpacing.sm),
                Expanded(
                  child: Text(
                    problem,
                    style: TextStyle(color: context.statusColors.danger),
                  ),
                ),
              ],
            ),
          Wrap(
            spacing: AppSpacing.sm,
            runSpacing: AppSpacing.sm,
            children: [
              FilledButton.icon(
                key: const Key('apply'),
                onPressed: _apply,
                icon: const Icon(Icons.smartphone),
                label: const Text('Apply'),
              ),
              OutlinedButton.icon(
                key: const Key('get-hosts'),
                onPressed: () => _download('hosts', (c) => c.hostsFile),
                icon: const Icon(Icons.download),
                label: const Text('hosts'),
              ),
              OutlinedButton.icon(
                key: const Key('get-schedule'),
                onPressed: () =>
                    _download('schedule.sh', (c) => c.scheduleFile),
                icon: const Icon(Icons.download),
                label: const Text('schedule.sh'),
              ),
              OutlinedButton.icon(
                key: const Key('get-policy'),
                onPressed: () => _download('policy.json', (c) => c.policyFile),
                icon: const Icon(Icons.download),
                label: const Text('policy.json'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
