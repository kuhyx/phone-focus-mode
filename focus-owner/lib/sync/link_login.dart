/// The headless `linkLoginMain` engine (Kotlin `KeystoreLogin`): hands the
/// sync password to the phone link when Android hides the login file, because
/// only flutter_secure_storage can read the app's own keystore login.
library;

import 'dart:developer' as developer;
import 'dart:ui' show DartPluginRegistrant;

import 'package:crdt_sync/crdt_sync.dart' show kE2ePassphraseStorageKey;
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// Must match `KeystoreLogin.CHANNEL`.
const linkLoginChannelName = 'com.kuhy.focus_owner/link_login';

/// Reads the password and always answers, with null when there is none:
/// Kotlin waits for this call.
Future<void> sendLinkLogin({
  Future<String?> Function(String key) read = _readKeystore,
}) async {
  String? login;
  try {
    login = await read(kE2ePassphraseStorageKey);
  } on Object catch (e) {
    developer.log('keystore login not read: $e', name: 'FocusOwnerSync');
  }
  await const MethodChannel(
    linkLoginChannelName,
  ).invokeMethod<void>('login', login);
}

// coverage:ignore-start
Future<String?> _readKeystore(String key) =>
    const FlutterSecureStorage().read(key: key);

/// The engine's whole job.
Future<void> runLinkLogin() async {
  WidgetsFlutterBinding.ensureInitialized();
  DartPluginRegistrant.ensureInitialized();
  await sendLinkLogin();
}

// coverage:ignore-end
