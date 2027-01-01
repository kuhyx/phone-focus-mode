/// The card's list, field and age sub-widgets.
///
/// Split out of enforcement_status_card.dart to keep it under the 250-line cap. A `part`
/// because Dart privates are library-scoped and these widgets are private.

part of 'enforcement_status_card.dart';

/// Opens the hidden apps, each with the glyph of the rule that hid it, in a
/// sheet. A sheet rather than an in-place expansion: dozens of apps would
/// push the page's actions off the screen.
class _HiddenList extends StatelessWidget {
  const _HiddenList({required this.hidden});

  final List<HiddenPackage> hidden;

  @override
  Widget build(BuildContext context) {
    return TextButton(
      key: const Key('hidden-list'),
      onPressed: () => unawaited(
        showModalBottomSheet<void>(
          context: context,
          isScrollControlled: true,
          builder: (context) => SafeArea(
            child: ListView(
              padding: const EdgeInsets.all(AppSpacing.md),
              children: [for (final entry in hidden) HiddenEntry(entry)],
            ),
          ),
        ),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(
            Icons.visibility_off,
            semanticLabel: 'Why these ${hidden.length} apps are hidden',
          ),
          const SizedBox(width: 4),
          ExcludeSemantics(child: Text('${hidden.length}')),
          const Icon(Icons.chevron_right),
        ],
      ),
    );
  }
}

/// One hidden package: its name (policy data) and the hiding rule's glyph.
class HiddenEntry extends StatelessWidget {
  const HiddenEntry(this.entry, {super.key});

  final HiddenPackage entry;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Row(
        children: [
          GlyphIcon(
            hideReasonGlyph(entry.reason),
            spoken: entry.reason.explanation,
          ),
          const SizedBox(width: AppSpacing.sm),
          Expanded(
            child: Text(entry.package, style: const TextStyle(fontSize: 12)),
          ),
        ],
      ),
    );
  }
}

/// Time since the pass. Turns into a danger-coloured timer-off glyph when
/// stale, which replaces the old "schedule may have stalled" note.
class _Age extends StatelessWidget {
  const _Age({required this.at, required this.stale});

  final DateTime at;
  final bool stale;

  @override
  Widget build(BuildContext context) {
    final colour = stale
        ? context.statusColors.danger
        : Theme.of(context).colorScheme.onSurfaceVariant;
    return Semantics(
      label: stale ? 'last pass over 30 minutes ago' : 'last pass',
      child: Row(
        key: Key(stale ? 'age-stale' : 'age'),
        children: [
          Icon(
            stale ? Icons.timer_off : Icons.schedule,
            size: 16,
            color: colour,
          ),
          const SizedBox(width: 4),
          Text(
            agoLabel(at, DateTime.now()),
            style: TextStyle(color: colour, fontSize: 12),
          ),
        ],
      ),
    );
  }
}

class _Card extends StatelessWidget {
  const _Card({required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context) => AppCard(
    child: SizedBox(width: double.infinity, child: child),
  );
}

/// One card row: a muted icon naming the field, then its value widget.
class _Field extends StatelessWidget {
  const _Field({
    required this.icon,
    required this.child,
    this.onTap,
    super.key,
  });

  final IconData icon;
  final Widget child;

  /// Makes the row tappable.
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) => ListTile(
    contentPadding: EdgeInsets.zero,
    leading: Icon(icon),
    // Aligned so a lone glyph sits by its row icon, not mid-card.
    title: Align(alignment: AlignmentDirectional.centerStart, child: child),
    onTap: onTap,
  );
}
