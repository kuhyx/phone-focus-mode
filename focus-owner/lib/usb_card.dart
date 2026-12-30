/// The card of the USB tethering windows, the exception to the block at home.
///
/// It keeps its own state, so the status page only has to place it. A `part`
/// because it uses the page's private helpers.

part of 'main.dart';

class _UsbCard extends StatefulWidget {
  const _UsbCard(this.tether);

  final UsbTether tether;

  @override
  State<_UsbCard> createState() => _UsbCardState();
}

class _UsbCardState extends State<_UsbCard> {
  UsbWindows? _windows;
  late final AppLifecycleListener _lifecycle;

  /// Keeps the time left right while a window runs.
  Timer? _tick;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: () => unawaited(_load()));
    unawaited(_load());
  }

  @override
  void dispose() {
    _tick?.cancel();
    _lifecycle.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    UsbWindows? windows;
    try {
      windows = await widget.tether.state();
    } on PlatformException {
      // No answer is no state: the card offers nothing.
    } on MissingPluginException {
      // The browser demo has no phone behind it.
    }
    if (!mounted) return;
    setState(() => _windows = windows);
    _tick?.cancel();
    if (windows?.running == null) return;
    const minute = Duration(minutes: 1);
    final left = windows!.left + const Duration(seconds: 1);
    _tick = Timer(left < minute ? left : minute, _load);
  }

  Future<void> _do(
    IconData icon,
    Future<bool> Function() change, {
    required String spoken,
  }) async {
    var ok = false;
    try {
      ok = await change();
    } on PlatformException {
      // Shown as a failed change below.
    }
    if (!mounted) return;
    _showSnack(context, action: icon, ok: ok, spoken: spoken);
    await _load();
  }

  Future<void> _start(UsbKind kind) async {
    final length = kind == UsbKind.test ? '60 min' : '10 d';
    if (!await _confirmUsb(context, Icons.usb, length)) return;
    await _do(
      Icons.usb,
      () => widget.tether.start(kind),
      spoken: 'USB window start',
    );
  }

  Future<void> _end() async {
    if (!await _confirmUsb(context, Icons.usb_off)) return;
    await _do(Icons.usb_off, widget.tether.end, spoken: 'USB window end');
  }

  Future<void> _move(UsbWindows windows) async {
    // Only later: the native side refuses anything else.
    final first = windows.from.add(const Duration(days: 1));
    final to = await showDatePicker(
      context: context,
      firstDate: DateTime(first.year, first.month, first.day),
      lastDate: DateTime(first.year + 1, first.month, first.day),
    );
    if (to == null || !mounted) return;
    // It can't be moved back.
    if (!await _confirmUsb(context, Icons.event, _day(to))) return;
    await _do(Icons.event, () => widget.tether.move(to), spoken: 'Later start');
  }

  Future<void> _hours(UsbWindows windows) async {
    final picked = await showDialog<_PickedHours>(
      context: context,
      builder: (_) => _UsbHoursDialog(windows.hours),
    );
    if (picked == null) return;
    await _do(
      Icons.schedule,
      () => widget.tether.setHours(picked.hours),
      spoken: 'Daily hours',
    );
  }

  @override
  Widget build(BuildContext context) {
    final windows = _windows;
    if (windows == null) return const SizedBox.shrink();
    final rows = windows.running != null
        ? [_running(windows)]
        : [
            if (!windows.used.contains(UsbKind.test)) _test(),
            if (!windows.used.contains(UsbKind.switchover))
              _switchover(windows),
          ];
    if (rows.isEmpty) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(top: AppSpacing.sm),
      child: AppCard(
        key: const Key('usb-card'),
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.md),
        child: Column(children: rows),
      ),
    );
  }

  Widget _running(UsbWindows windows) => Row(
    children: [
      Icon(
        windows.open ? Icons.usb : Icons.usb_off,
        color: windows.open ? AppPalette.accent : AppPalette.warning,
        semanticLabel: windows.open ? 'USB on' : 'USB off at this hour',
      ),
      const SizedBox(width: AppSpacing.sm),
      Text(_timeLeft(windows.left), key: const Key('usb-left')),
      const SizedBox(width: AppSpacing.sm),
      Expanded(
        child: Align(
          alignment: AlignmentDirectional.centerEnd,
          // His own words for this button.
          child: FilledButton(
            key: const Key('usb-end'),
            onPressed: _end,
            child: const Text(kUsbEndLabel, textAlign: TextAlign.center),
          ),
        ),
      ),
    ],
  );

  Widget _test() => Row(
    children: [
      const Icon(Icons.usb, semanticLabel: 'USB test'),
      const SizedBox(width: AppSpacing.sm),
      const Expanded(child: Text('60 min')),
      _play(const Key('usb-test'), () => _start(UsbKind.test)),
    ],
  );

  Widget _switchover(UsbWindows windows) {
    final hours = windows.hours;
    return Row(
      children: [
        Tooltip(
          message: 'Later',
          child: TextButton.icon(
            key: const Key('usb-date'),
            onPressed: () => _move(windows),
            icon: const Icon(Icons.event, semanticLabel: 'First day'),
            label: Text(_day(windows.from)),
          ),
        ),
        Expanded(
          child: Align(
            alignment: AlignmentDirectional.centerStart,
            child: Tooltip(
              message: 'Hours',
              child: TextButton.icon(
                key: const Key('usb-hours'),
                onPressed: () => _hours(windows),
                icon: const Icon(Icons.schedule, semanticLabel: 'Hours'),
                label: Text(
                  hours == null
                      ? '24 h'
                      : '${_hhmm(hours.$1)}-${_hhmm(hours.$2)}',
                ),
              ),
            ),
          ),
        ),
        _play(
          const Key('usb-switch'),
          windows.due ? () => _start(UsbKind.switchover) : null,
        ),
      ],
    );
  }

  Widget _play(Key key, VoidCallback? onPressed) => IconButton(
    key: key,
    tooltip: 'Start',
    onPressed: onPressed,
    icon: const Icon(Icons.play_arrow),
  );
}
