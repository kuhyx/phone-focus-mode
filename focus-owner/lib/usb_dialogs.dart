/// The dialogs of the USB card: "sure?" and the daily hours.

part of 'main.dart';

/// What the button that ends a window says: kuhy's own wording.
const String kUsbEndLabel = 'nju works, block now';

String _day(DateTime d) =>
    '${d.day}.${d.month.toString().padLeft(2, '0')}.${d.year}';

/// Days and hours, or hours and minutes, or minutes.
String _timeLeft(Duration left) {
  // Rounded up, so that a running window never shows 0.
  final minutes = (left.inSeconds / 60).ceil();
  final hours = minutes ~/ 60;
  if (hours >= 24) return '${hours ~/ 24} d ${hours % 24} h';
  return hours > 0 ? '$hours h ${minutes % 60} min' : '$minutes min';
}

/// Asks before a step that has no way back: a window opens only once.
Future<bool> _confirmUsb(
  BuildContext context,
  IconData icon, [
  String? length,
]) async =>
    await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Icon(icon, size: 48),
        content: length == null
            ? null
            : Text(length, textAlign: TextAlign.center),
        actions: _usbActions(context, no: false, yes: () => true),
      ),
    ) ??
    false;

List<Widget> _usbActions<T>(
  BuildContext context, {
  required T Function() yes,
  T? no,
}) => [
  Tooltip(
    message: 'Cancel',
    child: TextButton(
      key: const Key('usb-cancel'),
      onPressed: () => Navigator.pop(context, no),
      child: const Icon(Icons.close, semanticLabel: 'Cancel'),
    ),
  ),
  Tooltip(
    message: 'Confirm',
    child: FilledButton(
      key: const Key('usb-confirm'),
      onPressed: () => Navigator.pop(context, yes()),
      child: const Icon(Icons.check, semanticLabel: 'Confirm'),
    ),
  ),
];

/// The answer of the hours dialog; [hours] is null for the whole day.
class _PickedHours {
  const _PickedHours(this.hours);

  final (int, int)? hours;
}

/// Whole hours are enough here, and a slider needs no keyboard and no words.
class _UsbHoursDialog extends StatefulWidget {
  const _UsbHoursDialog(this.hours);

  final (int, int)? hours;

  @override
  State<_UsbHoursDialog> createState() => _UsbHoursDialogState();
}

class _UsbHoursDialogState extends State<_UsbHoursDialog> {
  late RangeValues _range = switch (widget.hours) {
    (final from, 0) => RangeValues(from / 60, 24),
    (final from, final to) when from < to => RangeValues(from / 60, to / 60),
    _ => const RangeValues(0, 24),
  };

  (int, int)? get _hours {
    final from = _range.start.round();
    final to = _range.end.round();
    if (from == 0 && to == 24) return null;
    // Midnight is minute 0 of the next day.
    return (from * 60, to % 24 * 60);
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    title: const Icon(Icons.schedule, size: 48),
    content: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text('${_range.start.round()}:00-${_range.end.round()}:00'),
        RangeSlider(
          key: const Key('usb-range'),
          values: _range,
          max: 24,
          divisions: 24,
          onChanged: (to) {
            if (to.end - to.start >= 1) setState(() => _range = to);
          },
        ),
      ],
    ),
    actions: _usbActions(context, yes: () => _PickedHours(_hours)),
  );
}
