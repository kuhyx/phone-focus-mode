/// Confirmation dialogs and the body-selection helper for the StatusPage.
///
/// Split out of status_page_state.dart to keep it under the 250-line cap. A
/// `part` because these builders are library-private, same as the rest of
/// the StatusPage split.

part of 'main.dart';

/// Picks the StatusPage's body widget for the current load state.
Widget _statusPageBody({
  required DevicePolicyStatus? status,
  required String? error,
  required FocusPolicy? focusPolicy,
  required String? policyError,
  required bool busy,
  required Future<void> Function() onRelease,
  required Future<void> Function() onRunNow,
  required Future<void> Function() onSetHome,
  required Future<void> Function() onLockVpn,
  required Future<void> Function() onRefreshLocation,
  required bool hasHome,
  required List<EnforcementRecord> log,
  required VoidCallback onOpenLog,
}) {
  if (error != null) {
    return const Center(
      child: Icon(
        Icons.error_outline,
        key: Key('state-error'),
        size: 48,
        color: AppPalette.danger,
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
      onRelease: onRelease,
      onRunNow: onRunNow,
      onSetHome: onSetHome,
      onLockVpn: onLockVpn,
      onRefreshLocation: onRefreshLocation,
      hasHome: hasHome,
      log: log,
      onOpenLog: onOpenLog,
    );
  }
  return const Center(child: CircularProgressIndicator());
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

Widget _releaseDialog(BuildContext context, {required bool hasAccounts}) {
  return AlertDialog(
    key: const Key('release-dialog'),
    title: const Icon(Icons.lock_open, size: 48),
    // The price of releasing, as a picture. With accounts on the device,
    // device owner only comes back after a factory reset (danger-coloured
    // phone-erase glyph); without, it can be set again straight away (replay
    // glyph). The full sentence is the spoken label.
    content: hasAccounts
        ? const Icon(
            Icons.phonelink_erase,
            key: Key('release-price-wipe'),
            size: 40,
            color: AppPalette.danger,
            semanticLabel:
                'Accounts exist, so device owner can never be set again '
                'without a factory reset',
          )
        : const Icon(
            Icons.replay,
            key: Key('release-price-free'),
            size: 40,
            color: AppPalette.accent,
            semanticLabel:
                'No account exists yet, so device owner can be set again '
                'without a wipe',
          ),
    actions: [
      Tooltip(
        message: 'Cancel',
        child: TextButton(
          key: const Key('release-cancel'),
          onPressed: () => Navigator.pop(context, false),
          child: const Icon(Icons.close, semanticLabel: 'Cancel'),
        ),
      ),
      Tooltip(
        message: 'Release',
        child: FilledButton(
          key: const Key('release-confirm'),
          style: AppButton.filled(AppButtonTone.danger),
          onPressed: () => Navigator.pop(context, true),
          child: const Icon(Icons.check, semanticLabel: 'Release'),
        ),
      ),
    ],
  );
}
