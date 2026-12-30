import 'package:focus_owner/enforcement_record.dart';

/// Plain-text export for the clipboard; never painted.
String enforcementAsText(EnforcementRecord r) => [
  'when: ${r.timestamp}',
  'reason: ${r.reason}',
  'distance: ${r.distanceLabel}',
  'fix: ${r.fixLabel}',
  'curfew active: ${r.curfewActive}',
  'home configured: ${r.homeConfigured}',
  'inside fence: ${r.insideFence}',
  'hidden: ${r.hideCount}, shown: ${r.showCount}',
  'hid now: ${r.hidNow}, restored now: ${r.restoredNow}',
  if (r.failure != null) 'failure: ${r.failure}',
  for (final h in r.hidden) '  ${h.package} (${h.reason.explanation})',
].join('\n');
