import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:focus_owner/sync/link_key.dart';

void main() {
  final binding = TestWidgetsFlutterBinding.ensureInitialized();
  final sent = <Object?>[];
  final kept = <String>[];

  setUp(() {
    sent.clear();
    kept.clear();
    binding.defaultBinaryMessenger.setMockMethodCallHandler(
      const MethodChannel(linkKeyChannelName),
      (call) async {
        sent.add((call.method, call.arguments));
        return null;
      },
    );
  });

  Future<void> run(Future<String?> Function() fetch, {String? old}) =>
      sendLinkKey(
        fetch: fetch,
        recall: () async => old,
        keep: (key) async => kept.add(key),
      );

  test('hands over the key from Firebase and keeps it', () async {
    await run(() async => 'k1', old: 'k0');
    expect(sent, [('key', 'k1')]);
    expect(kept, ['k1']);
  });

  test('uses the kept key while Firebase does not answer', () async {
    await run(() => throw StateError('offline'), old: 'k0');
    expect(sent, [('key', 'k0')]);
  });

  test('says why there is no key', () async {
    await run(() => throw StateError('no session'));
    await run(() async => null);
    expect(sent, [
      ('none', 'Bad state: no session'),
      ('none', 'the PC has shared no link key'),
    ]);
  });
}
