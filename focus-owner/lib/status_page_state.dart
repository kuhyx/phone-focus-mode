/// The StatusPage state: polling, refresh and the device-status loads.
///
/// Split out of main.dart to keep it under the 250-line cap. A `part`
/// because the class and its fields are library-private.

part of 'main.dart';

class _StatusPageState extends State<StatusPage> {
  DevicePolicyStatus? _status;
  FocusPolicy? _focusPolicy;
  String? _policyError;
  String? _error;
  bool _busy = false;
  bool _hasHome = false;
  List<EnforcementRecord> _log = const [];

  /// The app stays in memory for days, so opening it again must look again.
  late final AppLifecycleListener _lifecycle;

  /// Set while the phone is still blocking apps: then the answer changes soon.
  Timer? _recheck;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: _reread);
    unawaited(_refresh());
  }

  @override
  void dispose() {
    _recheck?.cancel();
    _lifecycle.dispose();
    super.dispose();
  }

  /// Reads the state again without taking the buttons away.
  void _reread() => unawaited(Future.wait([_loadDeviceStatus(), _loadLog()]));

  Future<void> _refresh() async {
    setState(() => _busy = true);
    try {
      await Future.wait([_loadDeviceStatus(), _loadPolicy(), _loadLog()]);
    } finally {
      // In a finally because _busy gates every button. If any loader throws
      // -- a malformed log record used to be enough -- the flag would stay
      // true for the life of the process, and since _refresh runs from
      // initState the buttons would be dead on every launch.
      if (mounted) setState(() => _busy = false);
    }
  }

  /// Reads the durable record of past passes.
  ///
  /// Failing to read it must not blank the rest of the screen: the log is
  /// diagnostics, while the provisioning state above it says whether anything
  /// is enforced at all.
  Future<void> _loadLog() async {
    try {
      final lines = await widget.policy.readEnforcementLog();
      if (!mounted) return;
      setState(() => _log = EnforcementRecord.parseLines(lines));
    } on PlatformException {
      if (!mounted) return;
      setState(() => _log = const []);
    }
  }

  Future<void> _loadDeviceStatus() async {
    try {
      final status = await widget.policy.status();
      final hasHome = await widget.policy.hasHomeLocation();
      if (!mounted) return;
      setState(() {
        _status = status;
        _hasHome = hasHome;
        _error = null;
      });
      _recheck?.cancel();
      if (status.blocks == Blocks.pending) {
        _recheck = Timer(_kRefreshInterval * 5, _reread);
      }
    } on PlatformException catch (e) {
      if (!mounted) return;
      setState(() => _error = e.message ?? 'unreadable');
    }
  }

  Future<void> _loadPolicy() async {
    try {
      final policy = await widget.loadFocusPolicy();
      if (!mounted) return;
      setState(() {
        _focusPolicy = policy;
        _policyError = null;
      });
    } on PolicyFormatException catch (e) {
      // A policy that cannot be parsed must be reported, never silently
      // treated as an empty allowlist - that would block everything.
      if (!mounted) return;
      setState(() => _policyError = e.message);
    } on Exception catch (e) {
      if (!mounted) return;
      setState(() => _policyError = '$e');
    }
  }

  /// Runs a pass and waits for its record. Also what the refresh icon and
  /// the location rows do (with [freshFix]): re-reading the stored record
  /// never acquired a fix, so the old refresh looked like a no-op.
  Future<void> _runNow({bool freshFix = false}) async {
    setState(() => _busy = true);
    var started = false;
    try {
      started = await widget.policy.runEnforcementNow(freshFix: freshFix);
      if (started) await _awaitNewRecord();
    } on PlatformException {
      // Falls through to the "could not start" message.
    } finally {
      // Same reason as _refresh: a throwing channel must not wedge _busy.
      if (mounted) setState(() => _busy = false);
    }
    if (!mounted) return;
    _showSnack(
      context,
      action: freshFix ? Icons.gps_fixed : Icons.play_arrow,
      ok: started,
      spoken: !started
          ? 'Could not start enforcement'
          : freshFix
          ? 'Location refresh finished'
          : 'Enforcement run finished',
    );
  }

  /// Waits for the pass to append a record, then shows it.
  ///
  /// `runEnforcementNow` only *starts* the service, and a pass now waits up to
  /// [EnforcementRunner.ACQUIRE_TIMEOUT_MS] for a location fix, so re-reading
  /// immediately returns the record from the PREVIOUS pass. That is not a
  /// cosmetic lag: after re-anchoring home the screen kept showing the old
  /// distance, which reads as "the button did nothing" at exactly the moment
  /// the user is checking whether it worked.
  ///
  /// Polls rather than waits for a callback because the pass runs in a
  /// separate service process with no channel back to the UI.
  Future<void> _awaitNewRecord() async {
    final before = _log.isEmpty ? null : _log.first.timestamp;
    for (var attempt = 0; attempt < _kRefreshAttempts; attempt++) {
      await Future<void>.delayed(_kRefreshInterval);
      if (!mounted) return;
      await _loadLog();
      if (!mounted) return;
      final latest = _log.isEmpty ? null : _log.first.timestamp;
      if (latest != null && latest != before) break;
    }
    // Provisioning rows (home set / hidden counts) move with the pass too.
    await _loadDeviceStatus();
  }

  Future<void> _setHome() async {
    setState(() => _busy = true);
    final failure = await widget.policy.setHomeToCurrentLocation();
    if (!mounted) return;
    setState(() => _busy = false);
    _showSnack(
      context,
      action: Icons.add_home,
      ok: failure == null,
      spoken:
          failure ?? 'Home set. Enforcement now applies here, not everywhere.',
    );
    if (failure != null) {
      await _refresh();
      return;
    }
    // Re-evaluate rather than only re-reading. The stored record still
    // describes the OLD home, so refreshing alone leaves the previous
    // distance on screen -- measured: after re-anchoring home the card still
    // read "AWAY, 766 m" until a pass ran, which looks like the button
    // failed. A new home is exactly when the geofence answer changes.
    setState(() => _busy = true);
    if (await widget.policy.runEnforcementNow()) await _awaitNewRecord();
    if (!mounted) return;
    setState(() => _busy = false);
    await _refresh();
  }

  Future<void> _lockVpn() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: _lockVpnDialog,
    );
    if (confirmed != true) return;

    setState(() => _busy = true);
    final ok = await widget.policy.lockVpnConfig();
    if (!mounted) return;
    setState(() => _busy = false);
    _showSnack(
      context,
      action: Icons.vpn_lock,
      ok: ok,
      spoken: ok ? 'VPN configuration locked' : 'Could not lock - see logcat',
    );
    await _refresh();
  }

  @override
  Widget build(BuildContext context) {
    final body = _statusPageBody(
      context: context,
      status: _status,
      error: _error,
      focusPolicy: _focusPolicy,
      policyError: _policyError,
      busy: _busy,
      onRunNow: _runNow,
      onRefreshLocation: () => _runNow(freshFix: true),
      onSetHome: _setHome,
      onLockVpn: _lockVpn,
      onOpenAccounts: widget.policy.openAccounts,
      hasHome: _hasHome,
      log: _log,
      onOpenLog: () => _openLogPage(context, _log),
    );

    return AppPage(
      name: 'Focus Owner',
      actions: [
        ...widget.actions,
        ..._statusActions(
          busy: _busy,
          onRefresh: () => _runNow(freshFix: true),
        ),
      ],
      // Laid out to fit one screen; scrolling is the safety net so the
      // last button is never clipped on a small display or large font.
      // SafeArea keeps the last action clear of the gesture/nav bar.
      body: SafeArea(
        top: false,
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(AppSpacing.md).add(AppPage.room),
          child: Column(children: [body, const KuhyCredit()]),
        ),
      ),
    );
  }
}
