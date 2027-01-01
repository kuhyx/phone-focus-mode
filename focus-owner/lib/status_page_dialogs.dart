/// Confirmation dialogs and the body-selection helper for the StatusPage.
///
/// Split out of status_page_state.dart to keep it under the 250-line cap. A
/// `part` because these builders are library-private, same as the rest of
/// the StatusPage split.

part of 'main.dart';

/// Picks the StatusPage's body widget for the current load state.
Widget _statusPageBody({
  required BuildContext context,
  required DevicePolicyStatus? status,
  required String? error,
  required FocusPolicy? focusPolicy,
  required String? policyError,
  required bool busy,
  required Future<void> Function() onRunNow,
  required Future<void> Function() onSetHome,
  required Future<void> Function() onLockVpn,
  required Future<void> Function() onOpenAccounts,
  required Future<void> Function() onRefreshLocation,
  required bool hasHome,
  required List<EnforcementRecord> log,
  required VoidCallback onOpenLog,
}) {
  if (error != null) {
    return Center(
      child: Icon(
        Icons.error_outline,
        key: const Key('state-error'),
        size: 48,
        color: context.statusColors.danger,
        semanticLabel: 'Could not read state',
      ),
    );
  }
  if (status != null) {
    return _StatusBody(
      status: status,
      focusPolicy: focusPolicy,
      policyError: policyError,
      busy: busy,
      onRunNow: onRunNow,
      onSetHome: onSetHome,
      onLockVpn: onLockVpn,
      onOpenAccounts: onOpenAccounts,
      onRefreshLocation: onRefreshLocation,
      hasHome: hasHome,
      log: log,
      onOpenLog: onOpenLog,
    );
  }
  return const Center(child: AppProgress());
}

Widget _lockVpnDialog(BuildContext context) {
  return AlertDialog(
    title: const Icon(Icons.vpn_lock, size: 48),
    actions: [
      Tooltip(
        message: 'Cancel',
        child: TextButton(
          key: const Key('vpn-cancel'),
          onPressed: () => Navigator.pop(context, false),
          child: const Icon(Icons.close, semanticLabel: 'Cancel'),
        ),
      ),
      Tooltip(
        message: 'Lock',
        child: FilledButton(
          key: const Key('vpn-confirm'),
          onPressed: () => Navigator.pop(context, true),
          child: const Icon(Icons.check, semanticLabel: 'Lock'),
        ),
      ),
    ],
  );
}
