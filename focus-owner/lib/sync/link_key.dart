/// The headless `linkKeyMain` engine (Kotlin `LinkKey`): reads the phone
/// link's own key, which the PC keeps in kuhy's private Firebase
/// (phone_link/key.py). It needs only the Google session: neither the sync
/// password nor All files access.
library;

import 'dart:ui' show DartPluginRegistrant;

import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:focus_owner/sync/backend.dart';

/// Must match `LinkKey.CHANNEL`.
const linkKeyChannelName = 'com.kuhy.focus_owner/link_key';

/// Must match `REMOTE` in phone_link/key.py.
const linkKeyPath = 'phone-link/key';

/// Fetches the key, or takes the one that [recall] kept while Firebase does
/// not answer. Always calls Kotlin, which waits for it: `key` with the key, or
/// `none` with the reason.
Future<void> sendLinkKey({
  Future<String?> Function() fetch = _fetch,
  Future<String?> Function() recall = _recall,
  Future<void> Function(String key) keep = _keep,
}) async {
  String? key;
  var reason = 'the PC has shared no link key';
  try {
    key = await fetch();
    if (key != null) await keep(key);
  } on Object catch (e) {
    reason = '$e';
    try {
      key ??= await recall();
    } on Object catch (e) {
      reason = '$reason; $e';
    }
  }
  await const MethodChannel(linkKeyChannelName).invokeMethod<void>(
    key == null ? 'none' : 'key',
    key ?? reason,
  );
}

// Firebase and the keystore: platform channels `flutter test` has no binding
// for.
// coverage:ignore-start
const _secure = FlutterSecureStorage();
const _kept = 'phone_link_key';

Future<String?> _fetch() async {
  final backend = await openBackend();
  if (backend == null) throw StateError('Focuser has no Google session');
  return backend.getFileText(linkKeyPath);
}

Future<String?> _recall() => _secure.read(key: _kept);

Future<void> _keep(String key) => _secure.write(key: _kept, value: key);

/// The engine's whole job.
Future<void> runLinkKey() async {
  WidgetsFlutterBinding.ensureInitialized();
  DartPluginRegistrant.ensureInitialized();
  await sendLinkKey();
}

// coverage:ignore-end
