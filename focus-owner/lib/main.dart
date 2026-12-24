import 'dart:async';

import 'package:flutter/services.dart';
import 'package:focus_owner/debug_log_page.dart';
import 'package:focus_owner/device_policy.dart';
import 'package:focus_owner/enforcement_record.dart';
import 'package:focus_owner/enforcement_status_card.dart';
import 'package:focus_owner/policy.dart';
import 'package:focus_owner/record_values.dart';
import 'package:focus_owner/site_app.dart';
import 'package:focus_owner/state_glyphs.dart';
import 'package:focus_owner/sync/link_login.dart';
import 'package:focus_owner/sync/login_mirror_setup.dart';
import 'package:focus_owner/sync/publish.dart';
import 'package:focus_owner/sync/sync_actions.dart';
import 'package:focus_owner/theme.dart';
import 'package:kuhy_credit/kuhy_credit.dart';
import 'package:material_ui/material_ui.dart';

part 'status_app_bar.dart';
part 'status_body.dart';
part 'status_details.dart';
part 'status_page_dialogs.dart';
part 'status_page_state.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // Restore the login a previous install mirrored to /sdcard/kuhy-sync before
  // the first screen reads it; asks for All files access once if it cannot.
  await setUpLoginMirror();
  runApp(const FocusOwnerApp());
}

/// Headless entrypoint `HeadlessPublish.kt` starts: see lib/sync/publish.dart.
@pragma('vm:entry-point')
Future<void> publishNowMain() => runHeadlessPublish();

/// Headless entrypoint `KeystoreLogin.kt` starts: see lib/sync/link_login.dart.
@pragma('vm:entry-point')
Future<void> linkLoginMain() => runLinkLogin();

// The palette used to be duplicated here as `kField`…`kDanger`, byte for
// byte identical to theme.dart's copy. Both are gone: theme.dart now aliases
// the shared design_system palette, and this file reads those aliases.

/// How often to re-read the log while waiting for a pass to land.
const Duration _kRefreshInterval = Duration(seconds: 2);

/// Gives up after this many polls, ~30 s — a little longer than the pass's own
/// location timeout, so a slow fix is waited out rather than reported stale.
const int _kRefreshAttempts = 15;

/// The app's theme, shared with the browser demo around it.
ThemeData focusTheme() => ThemeData(
  useMaterial3: true,
  scaffoldBackgroundColor: kField,
  colorScheme: const ColorScheme.dark(
    primary: kAccent,
    surface: kSurface,
    error: kDanger,
  ),
);

class FocusOwnerApp extends StatelessWidget {
  const FocusOwnerApp({super.key, this.home = const StatusPage()});

  /// The first screen; the browser demo passes one with an invented phone.
  final Widget home;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Focus Owner',
      debugShowCheckedModeBanner: false,
      theme: focusTheme(),
      home: home,
    );
  }
}

/// Shows provisioning state and offers the one action this build supports:
/// giving up device ownership.
class StatusPage extends StatefulWidget {
  const StatusPage({
    super.key,
    this.policy = const DevicePolicy(),
    this.loadFocusPolicy = FocusPolicy.load,
  });

  final DevicePolicy policy;

  /// Injectable so tests can supply a policy without a rootBundle asset.
  final Future<FocusPolicy> Function() loadFocusPolicy;

  @override
  State<StatusPage> createState() => _StatusPageState();
}
