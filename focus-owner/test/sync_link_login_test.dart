import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/sync/link_login.dart';

void main() {
  final binding = TestWidgetsFlutterBinding.ensureInitialized();
  final sent = <Object?>[];

  setUp(() {
    sent.clear();
    binding.defaultBinaryMessenger.setMockMethodCallHandler(
      const MethodChannel(linkLoginChannelName),
      (call) async {
        sent.add((call.method, call.arguments));
        return null;
      },
    );
  });

  test('hands over the password that the keystore holds', () async {
    await sendLinkLogin(read: (key) async => '$key!');
    expect(sent, [('login', 'crdt_sync_e2e_passphrase!')]);
  });

  test('answers also when there is none or the keystore fails', () async {
    await sendLinkLogin(read: (_) async => null);
    await sendLinkLogin(read: (_) => throw StateError('keystore'));
    expect(sent, [('login', null), ('login', null)]);
  });
}
