/// Icon + colour for every enforcement state the app paints.
///
/// kuhy's textgate rule: nothing on screen carries a word. Each state that
/// used to be a sentence or an enum word is a [Glyph] here instead: a shape
/// and a colour, so no state relies on colour alone. The old wording stays
/// as the spoken label (see the `explanation` getters), never painted.
library;

import 'package:design_system/design_system.dart';
import 'package:focus_owner/device_policy.dart';
import 'package:focus_owner/enforcement_record.dart';
import 'package:material_ui/material_ui.dart';

/// A state's picture: what is drawn and in which colour.
@immutable
class Glyph {
  const Glyph(this.icon, this.color);

  final IconData icon;

  /// Null is the muted colour of the theme.
  final Color? color;

  @override
  bool operator ==(Object other) =>
      other is Glyph && other.icon == icon && other.color == color;

  @override
  int get hashCode => Object.hash(icon, color);
}

/// The headline state of a record.
///
/// Danger colours mark the states that need attention, as the old headline
/// colours did: a failed pass, no home, no location fix.
Glyph reasonGlyph(EnforcementRecord r) {
  if (r.failure != null) return const Glyph(Icons.error, AppPalette.danger);
  if (r.homeMissing) return const Glyph(Icons.add_home, AppPalette.danger);
  return switch (r.reason) {
    'AWAY' => const Glyph(Icons.directions_walk, null),
    'AT_HOME' => const Glyph(Icons.home, AppPalette.accent),
    'CURFEW' => const Glyph(Icons.bedtime, AppPalette.warning),
    'WORKOUT' => const Glyph(Icons.fitness_center, AppPalette.accent),
    'WORKDAY_LOCKDOWN' => const Glyph(Icons.lock_clock, AppPalette.accent),
    'LOCKDOWN_ACTIVATED' => const Glyph(Icons.lock_clock, AppPalette.warning),
    'LOCKDOWN_EXTENDED' => const Glyph(Icons.more_time, AppPalette.warning),
    'LOCKDOWN_UNCHANGED' => const Glyph(Icons.lock, null),
    'LOCKDOWN_LIFTED' => const Glyph(Icons.lock_open, AppPalette.accent),
    'LOCKDOWN_UNINSTALLED' => const Glyph(
      Icons.delete_forever,
      AppPalette.danger,
    ),
    'LOCATION_UNKNOWN' => const Glyph(
      Icons.location_disabled,
      AppPalette.danger,
    ),
    _ => const Glyph(Icons.help, AppPalette.warning),
  };
}

/// What the card shows instead of the pass while its blocks do not hold.
Glyph? blocksGlyph(Blocks blocks) => switch (blocks) {
  Blocks.hold => null,
  Blocks.pending => const Glyph(Icons.hourglass_top, AppPalette.warning),
  Blocks.open => const Glyph(Icons.gpp_bad, AppPalette.danger),
};

/// Why one package is hidden. Always-blocked stands out in danger colour.
Glyph hideReasonGlyph(HideReason reason) => switch (reason) {
  HideReason.alwaysBlocked => const Glyph(Icons.block, AppPalette.danger),
  HideReason.notInAllowlist => const Glyph(Icons.wb_sunny, null),
  HideReason.notInNightAllowlist => const Glyph(Icons.bedtime, null),
  HideReason.notInLockdownAllowlist => const Glyph(Icons.lock_clock, null),
  HideReason.unknown => const Glyph(Icons.help, AppPalette.warning),
};

/// Which location provider answered; null for an unrecognised one.
IconData? providerIcon(String? provider) => switch (provider) {
  'gps' => Icons.satellite_alt,
  'network' => Icons.cell_tower,
  'fused' => Icons.merge_type,
  'passive' => Icons.history,
  _ => null,
};

/// How the location request went (Kotlin's `FixOutcome`).
Glyph? fixOutcomeGlyph(String? outcome) => switch (outcome) {
  'CACHED_FRESH' => const Glyph(Icons.cached, null),
  'ACTIVE_OK' => const Glyph(Icons.check, AppPalette.accent),
  'TIMEOUT' => const Glyph(Icons.hourglass_bottom, AppPalette.warning),
  'NO_PERMISSION' => const Glyph(Icons.location_disabled, AppPalette.danger),
  'NO_PROVIDER' => const Glyph(Icons.gps_off, AppPalette.danger),
  null => null,
  _ => const Glyph(Icons.help, AppPalette.warning),
};

/// Yes / no / not known. [falseIsBad] paints "no" in danger colour, for the
/// flags where "no" means nothing is enforced.
Glyph boolGlyph(bool? value, {bool falseIsBad = false}) => switch (value) {
  true => const Glyph(Icons.check_circle, AppPalette.accent),
  false => Glyph(Icons.cancel, falseIsBad ? AppPalette.danger : null),
  null => const Glyph(Icons.help, AppPalette.warning),
};

/// Curfew on (warn), off (muted) or not known.
Glyph curfewGlyph(bool? active) => switch (active) {
  true => const Glyph(Icons.toggle_on, AppPalette.warning),
  false => const Glyph(Icons.toggle_off, null),
  null => const Glyph(Icons.help, AppPalette.warning),
};
