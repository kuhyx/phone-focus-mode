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

/// What a state's colour means; the theme says which shade that is.
enum GlyphTone {
  /// Holds as it should.
  good,

  /// Needs a look.
  warn,

  /// Failed or open.
  bad;

  /// The shade that reads on the theme of [context].
  Color of(BuildContext context) => switch (this) {
    good => context.statusColors.info,
    warn => context.statusColors.warning,
    bad => context.statusColors.danger,
  };
}

/// A state's picture: what is drawn and in which colour.
@immutable
class Glyph {
  const Glyph(this.icon, this.tone);

  final IconData icon;

  /// Null is the muted colour of the theme.
  final GlyphTone? tone;

  @override
  bool operator ==(Object other) =>
      other is Glyph && other.icon == icon && other.tone == tone;

  @override
  int get hashCode => Object.hash(icon, tone);
}

/// The headline state of a record.
///
/// Danger colours mark the states that need attention, as the old headline
/// colours did: a failed pass, no home, no location fix.
Glyph reasonGlyph(EnforcementRecord r) {
  if (r.failure != null) return const Glyph(Icons.error, GlyphTone.bad);
  if (r.homeMissing) return const Glyph(Icons.add_home, GlyphTone.bad);
  return switch (r.reason) {
    'AWAY' => const Glyph(Icons.directions_walk, null),
    'AT_HOME' => const Glyph(Icons.home, GlyphTone.good),
    'CURFEW' => const Glyph(Icons.bedtime, GlyphTone.warn),
    'WORKOUT' => const Glyph(Icons.fitness_center, GlyphTone.good),
    'WORKDAY_LOCKDOWN' => const Glyph(Icons.lock_clock, GlyphTone.good),
    'LOCKDOWN_ACTIVATED' => const Glyph(Icons.lock_clock, GlyphTone.warn),
    'LOCKDOWN_EXTENDED' => const Glyph(Icons.more_time, GlyphTone.warn),
    'LOCKDOWN_UNCHANGED' => const Glyph(Icons.lock, null),
    'LOCKDOWN_LIFTED' => const Glyph(Icons.lock_open, GlyphTone.good),
    'LOCKDOWN_UNINSTALLED' => const Glyph(Icons.delete_forever, GlyphTone.bad),
    'LOCATION_UNKNOWN' => const Glyph(Icons.location_disabled, GlyphTone.bad),
    _ => const Glyph(Icons.help, GlyphTone.warn),
  };
}

/// What the card shows instead of the pass while its blocks do not hold.
Glyph? blocksGlyph(Blocks blocks) => switch (blocks) {
  Blocks.hold => null,
  Blocks.pending => const Glyph(Icons.hourglass_top, GlyphTone.warn),
  Blocks.open => const Glyph(Icons.gpp_bad, GlyphTone.bad),
};

/// Why one package is hidden. Always-blocked stands out in danger colour.
Glyph hideReasonGlyph(HideReason reason) => switch (reason) {
  HideReason.alwaysBlocked => const Glyph(Icons.block, GlyphTone.bad),
  HideReason.notInAllowlist => const Glyph(Icons.wb_sunny, null),
  HideReason.notInNightAllowlist => const Glyph(Icons.bedtime, null),
  HideReason.notInLockdownAllowlist => const Glyph(Icons.lock_clock, null),
  HideReason.unknown => const Glyph(Icons.help, GlyphTone.warn),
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
  'ACTIVE_OK' => const Glyph(Icons.check, GlyphTone.good),
  'TIMEOUT' => const Glyph(Icons.hourglass_bottom, GlyphTone.warn),
  'NO_PERMISSION' => const Glyph(Icons.location_disabled, GlyphTone.bad),
  'NO_PROVIDER' => const Glyph(Icons.gps_off, GlyphTone.bad),
  null => null,
  _ => const Glyph(Icons.help, GlyphTone.warn),
};

/// Yes / no / not known. [falseIsBad] paints "no" in danger colour, for the
/// flags where "no" means nothing is enforced.
Glyph boolGlyph(bool? value, {bool falseIsBad = false}) => switch (value) {
  true => const Glyph(Icons.check_circle, GlyphTone.good),
  false => Glyph(Icons.cancel, falseIsBad ? GlyphTone.bad : null),
  null => const Glyph(Icons.help, GlyphTone.warn),
};

/// Curfew on (warn), off (muted) or not known.
Glyph curfewGlyph(bool? active) => switch (active) {
  true => const Glyph(Icons.toggle_on, GlyphTone.warn),
  false => const Glyph(Icons.toggle_off, null),
  null => const Glyph(Icons.help, GlyphTone.warn),
};
