/// The app's device-policy channel, answered by the invented phone.
library;

import 'package:focus_owner/device_policy.dart';
import 'package:focus_owner/site/sim_phone.dart';

/// Lets the unchanged status screen drive a [SimPhone].
class SimDevicePolicy extends DevicePolicy {
  const SimDevicePolicy(this.phone);

  final SimPhone phone;

  @override
  Future<DevicePolicyStatus> status() async => DevicePolicyStatus(
    packageName: 'com.kuhy.focus_owner',
    isDeviceOwner: true,
    isAdminActive: true,
    sdkInt: 36,
    restrictionsApplied: false,
  );

  @override
  Future<bool> runEnforcementNow({bool freshFix = false}) async {
    phone.pass(fresh: freshFix);
    return true;
  }

  @override
  Future<bool> cancelEnforcement() async => true;

  @override
  Future<List<String>> readEnforcementLog({int limit = 200}) async =>
      phone.log.take(limit).toList();

  @override
  Future<String?> setHomeToCurrentLocation() async {
    if (!phone.gps) return 'No location fix';
    phone
      ..home = phone.position
      ..save();
    return null;
  }

  @override
  Future<bool> hasHomeLocation() async => phone.home != null;

  @override
  Future<bool> setVpnConfigBlocked({required bool blocked}) async {
    phone
      ..vpnLocked = blocked
      ..save();
    return true;
  }
}
