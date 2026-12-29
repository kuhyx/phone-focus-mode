import 'package:flutter/services.dart';

/// Whether the apps that should be blocked really are, as Android says it.
enum Blocks {
  hold,

  /// The list has just changed, and the phone is still working through it.
  pending,

  /// At least one app that should be blocked opens.
  open,
}

/// Provisioning state reported by the native side.
class DevicePolicyStatus {
  const DevicePolicyStatus({
    required this.packageName,
    required this.isDeviceOwner,
    required this.isAdminActive,
    required this.sdkInt,
    required this.restrictionsApplied,
    required this.blocks,
  });

  /// Builds a status from the raw platform-channel map.
  factory DevicePolicyStatus.fromMap(Map<Object?, Object?> map) {
    return DevicePolicyStatus(
      packageName: map['packageName']! as String,
      isDeviceOwner: map['isDeviceOwner']! as bool,
      isAdminActive: map['isAdminActive']! as bool,
      sdkInt: map['sdkInt']! as int,
      restrictionsApplied: map['restrictionsApplied']! as bool,
      // Anything unknown is open: the screen must not claim a block.
      blocks: switch (map['blocks']) {
        'HOLD' => Blocks.hold,
        'PENDING' => Blocks.pending,
        _ => Blocks.open,
      },
    );
  }

  final String packageName;
  final bool isDeviceOwner;
  final bool isAdminActive;
  final int sdkInt;

  /// Read live: without the role, a script on the phone does the blocking, so
  /// a pass alone does not prove it.
  final Blocks blocks;

  /// Whether any user restriction is currently enforced.
  ///
  /// Hardcoded false by the native side and NOT a statement about enforcement
  /// — the app is live and hiding packages, and it does apply user
  /// restrictions (`DISALLOW_CONFIG_VPN`, `DISALLOW_CONFIG_PRIVATE_DNS`) once
  /// those layers are locked. Nothing reads this back from the system yet, so
  /// treat it as "not reported" rather than "nothing applied"; the honest
  /// enforcement state is the hidden-app count in the latest
  /// [EnforcementRecord], which is what the status screen shows.
  final bool restrictionsApplied;
}

/// Dart side of the device-policy platform channel.
///
/// It has no way to give up device ownership, on purpose: see the README.
class DevicePolicy {
  const DevicePolicy([this.channel = _defaultChannel]);

  static const MethodChannel _defaultChannel = MethodChannel(
    'com.kuhy.focus_owner/device_policy',
  );

  final MethodChannel channel;

  /// Reads the current provisioning state.
  Future<DevicePolicyStatus> status() async {
    final result = await channel.invokeMethod<Map<Object?, Object?>>('status');
    return DevicePolicyStatus.fromMap(result!);
  }

  /// Runs one enforcement pass now and arms the schedule.
  ///
  /// The service schedules the following run at the end of each pass, so this
  /// is also how the chain is started on a device that has not rebooted since
  /// the app was installed.
  ///
  /// [freshFix] makes the pass request a current location instead of
  /// trusting a cached one. The alarm and the "Run now" button keep the
  /// 30-minute cache window; the refresh UI sets this, because a refresh
  /// that handed back the same cached fix looked like it did nothing.
  Future<bool> runEnforcementNow({bool freshFix = false}) async =>
      await channel.invokeMethod<bool>('runEnforcementNow', {
        'freshFix': freshFix,
      }) ??
      false;

  /// Reads the durable enforcement log, newest first.
  ///
  /// This is the only way to see what the enforcer has been doing: logcat
  /// rotates (measured empty while 82 alarms had fired) and `run-as` is
  /// refused on the release build device owner requires, so neither adb route
  /// works. Returns raw JSON lines for [EnforcementRecord.parseLines].
  Future<List<String>> readEnforcementLog({int limit = 200}) async {
    final lines = await channel.invokeMethod<List<Object?>>(
      'readEnforcementLog',
      {'limit': limit},
    );
    return lines?.whereType<String>().toList() ?? const [];
  }

  /// Records the current location as home, enabling the geofence.
  ///
  /// Works once: a set home can be moved only from the PC, because a home set
  /// in the wrong place switches focus mode off for ever.
  ///
  /// Returns null on success, or a message explaining the failure. Lives in
  /// the app rather than a script because `run-as` does not work on the
  /// release build that device owner requires.
  Future<String?> setHomeToCurrentLocation() async =>
      channel.invokeMethod<String>('setHomeToCurrentLocation');

  /// Whether home coordinates are provisioned.
  ///
  /// Without them every pass decides LOCATION_UNKNOWN and fails closed, so
  /// enforcement applies everywhere rather than only at home.
  Future<bool> hasHomeLocation() async =>
      await channel.invokeMethod<bool>('hasHomeLocation') ?? false;

  /// Prevents the user from turning the always-on VPN off in Settings.
  ///
  /// Applied only after the VPN filter is confirmed working: pinning it over
  /// a broken configuration would lock the broken state in. One way only: the
  /// screen has no call that loosens anything.
  Future<bool> lockVpnConfig() async =>
      await channel.invokeMethod<bool>('lockVpnConfig') ?? false;

  /// Opens the phone's accounts screen.
  ///
  /// Android gives the device-owner role back only while no account is left;
  /// once they are gone the stand-in on the phone takes the role by itself.
  Future<bool> openAccounts() async =>
      await channel.invokeMethod<bool>('openAccounts') ?? false;
}
