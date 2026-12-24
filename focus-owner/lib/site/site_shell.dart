/// The public page: the real status screen on an invented phone, the map that
/// moves it, and the rule builder.
library;

import 'package:design_system/design_system.dart';
import 'package:focus_owner/main.dart';
import 'package:focus_owner/policy.dart';
import 'package:focus_owner/site/builder_page.dart';
import 'package:focus_owner/site/lock_demo.dart';
import 'package:focus_owner/site/map_page.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:focus_owner/site/sim_policy.dart';
import 'package:material_ui/material_ui.dart';

/// From this width the phone stands beside the map.
const double kWide = 860;

/// The root widget of the browser version.
class SiteApp extends StatelessWidget {
  const SiteApp({required this.phone, super.key});

  final SimPhone phone;

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'Phone focus mode',
    debugShowCheckedModeBanner: false,
    theme: buildLightTheme(),
    darkTheme: buildDarkTheme(),
    home: _Shell(phone: phone),
  );
}

class _Shell extends StatefulWidget {
  const _Shell({required this.phone});

  final SimPhone phone;

  @override
  State<_Shell> createState() => _ShellState();
}

class _ShellState extends State<_Shell> {
  int _tab = 0;
  final GlobalKey _phoneKey = GlobalKey();
  final GlobalKey _sidesKey = GlobalKey();

  /// The app as the phone shows it, with its own navigator so its sheets and
  /// dialogs stay on the phone.
  /// The semantics container keeps the phone's modal barrier from hiding the
  /// map and rules beside it from screen readers.
  Widget _phoneScreen() => Semantics(
    key: _phoneKey,
    container: true,
    explicitChildNodes: true,
    child: ListenableBuilder(
      listenable: widget.phone,
      builder: (context, _) => FocusOwnerApp(
        home: StatusPage(
          key: ValueKey(widget.phone.revision),
          policy: SimDevicePolicy(widget.phone),
          loadFocusPolicy: () async =>
              FocusPolicy.fromJson(widget.phone.config.toPolicy()),
        ),
      ),
    ),
  );

  Widget _map() => ListenableBuilder(
    listenable: widget.phone,
    builder: (context, _) => MapPage(phone: widget.phone),
  );

  Widget _builder() => ListenableBuilder(
    listenable: widget.phone,
    builder: (context, _) => BuilderPage(
      // A reset puts the default rules back into the fields.
      key: ValueKey(widget.phone.config),
      phone: widget.phone,
    ),
  );

  @override
  Widget build(BuildContext context) {
    final wide = MediaQuery.sizeOf(context).width >= kWide;
    const names = ['Phone', 'Map', 'Rules'];
    const icons = [Icons.smartphone, Icons.map, Icons.tune];
    final side = IndexedStack(
      key: _sidesKey,
      index: wide ? (_tab == 2 ? 1 : 0) : _tab,
      children: [if (!wide) _phoneScreen(), _map(), _builder()],
    );
    return Scaffold(
      appBar: AppBar(
        title: const Text('Phone focus mode: a demo'),
        actions: [
          IconButton(
            key: const Key('lock-demo-open'),
            tooltip: 'Try the lock',
            icon: const Icon(Icons.lock),
            onPressed: () => Navigator.of(context).push(
              MaterialPageRoute<void>(
                fullscreenDialog: true,
                builder: (_) => LockDemo(phone: widget.phone),
              ),
            ),
          ),
        ],
        bottom: wide
            ? PreferredSize(
                preferredSize: const Size.fromHeight(56),
                child: Padding(
                  padding: const EdgeInsets.only(bottom: AppSpacing.sm),
                  child: SegmentedButton<int>(
                    segments: [
                      for (var i = 1; i < 3; i++)
                        ButtonSegment(
                          value: i,
                          label: Text(names[i]),
                          icon: Icon(icons[i]),
                        ),
                    ],
                    selected: {_tab == 2 ? 2 : 1},
                    onSelectionChanged: (s) => setState(() => _tab = s.first),
                  ),
                ),
              )
            : null,
      ),
      body: wide
          ? Row(
              children: [
                Expanded(child: side),
                Padding(
                  padding: const EdgeInsets.all(AppSpacing.md),
                  child: Container(
                    width: 390,
                    clipBehavior: Clip.antiAlias,
                    decoration: BoxDecoration(
                      borderRadius: BorderRadius.circular(32),
                    ),
                    foregroundDecoration: BoxDecoration(
                      border: Border.all(
                        color: Theme.of(context).colorScheme.outline,
                        width: 3,
                      ),
                      borderRadius: BorderRadius.circular(32),
                    ),
                    child: _phoneScreen(),
                  ),
                ),
              ],
            )
          : side,
      bottomNavigationBar: wide
          ? null
          : NavigationBar(
              selectedIndex: _tab,
              onDestinationSelected: (i) => setState(() => _tab = i),
              destinations: [
                for (var i = 0; i < 3; i++)
                  NavigationDestination(icon: Icon(icons[i]), label: names[i]),
              ],
            ),
    );
  }
}
