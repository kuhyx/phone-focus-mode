/// Write your own rules; try them on the invented phone; download the files.
library;

import 'package:focus_owner/site/download.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:focus_owner/site/site_config.dart';
import 'package:focus_owner/theme.dart';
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
      problems.add('$name must be a number from $min to $max.');
      return min;
    }

    int time(String key, String name) {
      final value = parseTime(text(key));
      if (value == null) problems.add('$name must look like 22:30.');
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
        problems.add('$name: cannot read ${result.bad.take(3).join(', ')}.');
      }
      return result.good;
    }

    final config = SiteConfig(
      radiusM: number('radius', 'Home radius', 20, 1000),
      hysteresisM: number('hysteresis', 'Slack', 0, 500),
      curfewOn: _curfewOn,
      curfewStart: time('start', 'Curfew start'),
      curfewEnd: time('end', 'Curfew end'),
      blockedSites: list('sites', 'Blocked sites', parseHosts),
      dayApps: list('day', 'Day apps'),
      nightApps: list('night', 'Night apps'),
      lockdownApps: list('lockdown', 'Lockdown apps'),
      alwaysBlocked: list('always', 'Always blocked'),
      neverHide: list('never', 'Never hidden'),
    );
    setState(() => _problems = problems);
    return problems.isEmpty ? config : null;
  }

  void _apply() {
    final config = _read();
    if (config == null) return;
    widget.phone.change(() => widget.phone.config = config);
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('The invented phone now uses these rules.')),
    );
  }

  void _download(String name, String Function(SiteConfig) file) {
    final config = _read();
    if (config == null) return;
    widget.phone.change(() => widget.phone.config = config);
    widget.save(name, file(config));
  }

  Widget _field(String key, String label, {bool many = false}) => Padding(
    padding: const EdgeInsets.only(bottom: kGap),
    child: TextField(
      key: Key('field-$key'),
      controller: _fields[key],
      minLines: many ? 3 : 1,
      maxLines: many ? 8 : 1,
      decoration: InputDecoration(
        labelText: label,
        border: const OutlineInputBorder(),
      ),
    ),
  );

  Widget _button(String key, String label, VoidCallback onPressed) =>
      FilledButton(
        key: Key(key),
        style: FilledButton.styleFrom(minimumSize: const Size(64, 48)),
        onPressed: onPressed,
        child: Text(label),
      );

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(kGap),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            'Write your own rules, try them on the invented phone, then '
            'download the files. One app or site per line. Nothing leaves '
            'your browser.',
          ),
          const SizedBox(height: kGap),
          _field('radius', 'Home radius (metres)'),
          _field('hysteresis', 'Slack before "away" (metres)'),
          SwitchListTile(
            title: const Text('Night curfew'),
            value: _curfewOn,
            onChanged: (v) => setState(() => _curfewOn = v),
          ),
          _field('start', 'Curfew starts (HH:MM)'),
          _field('end', 'Curfew ends (HH:MM)'),
          _field('sites', 'Blocked sites (hosts file)', many: true),
          _field('day', 'Apps allowed at home by day', many: true),
          _field('night', 'Apps allowed during curfew', many: true),
          _field('lockdown', 'Apps allowed in a lockdown', many: true),
          _field('always', 'Apps blocked everywhere', many: true),
          _field('never', 'Never hidden (name prefixes)', many: true),
          for (final problem in _problems)
            Text(problem, style: const TextStyle(color: kDanger)),
          Wrap(
            spacing: kGap / 2,
            runSpacing: kGap / 2,
            children: [
              _button('apply', 'Use on the phone', _apply),
              _button(
                'get-hosts',
                'Download hosts',
                () => _download('hosts', (c) => c.hostsFile),
              ),
              _button(
                'get-schedule',
                'Download schedule',
                () => _download('schedule.sh', (c) => c.scheduleFile),
              ),
              _button(
                'get-policy',
                'Download policy.json',
                () => _download('policy.json', (c) => c.policyFile),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
