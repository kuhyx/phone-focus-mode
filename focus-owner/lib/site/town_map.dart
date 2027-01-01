/// The invented town: tap or drag to carry the phone somewhere.
library;

import 'dart:math';

import 'package:design_system/design_system.dart';
import 'package:flutter/services.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:material_ui/material_ui.dart';

/// The drawn map with the home zone and the phone on it.
class TownMap extends StatefulWidget {
  const TownMap({required this.phone, super.key});

  final SimPhone phone;

  @override
  State<TownMap> createState() => _TownMapState();
}

class _TownMapState extends State<TownMap> {
  bool _focused = false;

  /// How far one arrow key carries the phone, in the town's metres.
  static const double _step = 40;

  void _carry(double x, double y) => widget.phone.change(
    () => widget.phone.position = Point(
      x.clamp(0, townSize.x),
      y.clamp(0, townSize.y),
    ),
  );

  Map<ShortcutActivator, VoidCallback> get _arrows {
    final at = widget.phone.position;
    return {
      const SingleActivator(LogicalKeyboardKey.arrowLeft): () =>
          _carry(at.x - _step, at.y),
      const SingleActivator(LogicalKeyboardKey.arrowRight): () =>
          _carry(at.x + _step, at.y),
      const SingleActivator(LogicalKeyboardKey.arrowUp): () =>
          _carry(at.x, at.y - _step),
      const SingleActivator(LogicalKeyboardKey.arrowDown): () =>
          _carry(at.x, at.y + _step),
    };
  }

  @override
  Widget build(BuildContext context) {
    return AspectRatio(
      aspectRatio: townSize.x / townSize.y,
      child: LayoutBuilder(
        builder: (context, box) {
          void move(Offset at) {
            final scale = townSize.x / box.maxWidth;
            _carry(at.dx * scale, at.dy * scale);
          }

          Offset? last;
          final map = GestureDetector(
            key: const Key('town-map'),
            onTapUp: (d) => move(d.localPosition),
            onPanUpdate: (d) => last = d.localPosition,
            onPanEnd: (_) {
              if (last != null) move(last!);
            },
            child: CustomPaint(
              size: Size.infinite,
              painter: _TownPainter(
                position: widget.phone.position,
                home: widget.phone.home,
                radius: widget.phone.config.radiusM.toDouble(),
                hysteresis: widget.phone.config.hysteresisM.toDouble(),
                ring: _focused ? Theme.of(context).colorScheme.primary : null,
              ),
            ),
          );
          return Semantics(
            label:
                'Map of an invented town. Tap or use the arrow keys to move '
                'the phone.',
            child: CallbackShortcuts(
              bindings: _arrows,
              child: Focus(
                onFocusChange: (on) => setState(() => _focused = on),
                child: map,
              ),
            ),
          );
        },
      ),
    );
  }
}

class _TownPainter extends CustomPainter {
  const _TownPainter({
    required this.position,
    required this.home,
    required this.radius,
    required this.hysteresis,
    required this.ring,
  });

  final Point<double> position;
  final Point<double>? home;
  final double radius;
  final double hysteresis;

  /// The focus ring, drawn while the keyboard is on the map.
  final Color? ring;

  @override
  void paint(Canvas canvas, Size size) {
    final scale = size.width / townSize.x;
    Offset at(num x, num y) => Offset(x * scale, y * scale);
    canvas
      ..clipRect(Offset.zero & size)
      ..drawRect(Offset.zero & size, Paint()..color = const Color(0xFF26282B))
      // The park.
      ..drawRRect(
        RRect.fromRectAndRadius(
          Rect.fromPoints(at(850, 660), at(1180, 900)),
          Radius.circular(40 * scale),
        ),
        Paint()..color = const Color(0xFF2F4A33),
      );
    final river = Path()
      ..moveTo(0, 130 * scale)
      ..cubicTo(
        500 * scale,
        40 * scale,
        900 * scale,
        260 * scale,
        1600 * scale,
        150 * scale,
      );
    canvas.drawPath(
      river,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 60 * scale
        ..color = const Color(0xFF274158),
    );
    final road = Paint()
      ..strokeWidth = 22 * scale
      ..color = const Color(0xFF45484D);
    for (final y in [300, 620, 920]) {
      canvas.drawLine(at(0, y), at(1600, y), road);
    }
    for (final x in [180, 640, 1120, 1450]) {
      canvas.drawLine(at(x, 200), at(x, 1000), road);
    }
    final anchor = home;
    if (anchor != null) {
      final centre = at(anchor.x, anchor.y);
      canvas
        ..drawCircle(
          centre,
          radius * scale,
          // wcag-ok: the map is dark in both themes, so the dark shade is right
          Paint()..color = AppPalette.accent.withValues(alpha: 0.28),
        )
        ..drawCircle(
          centre,
          radius * scale,
          Paint()
            ..style = PaintingStyle.stroke
            ..strokeWidth = 2
            // wcag-ok: the map is dark in both themes, so the dark shade is right
            ..color = AppPalette.accent,
        )
        ..drawCircle(
          centre,
          (radius + hysteresis) * scale,
          Paint()
            ..style = PaintingStyle.stroke
            ..strokeWidth = 1
            // wcag-ok: the map is dark in both themes, so the dark shade is right
            ..color = AppPalette.accent.withValues(alpha: 0.6),
        );
    }
    for (final MapEntry(key: name, value: spot) in places.entries) {
      canvas.drawCircle(
        at(spot.x, spot.y),
        4,
        // wcag-ok: the map is dark in both themes, so the dark shade is right
        Paint()..color = AppPalette.mutedOnDark,
      );
      _label(canvas, name, at(spot.x, spot.y) + const Offset(0, 6));
    }
    final here = at(position.x, position.y);
    canvas
      // wcag-ok: the map is dark in both themes, so the dark shade is right
      ..drawCircle(here, 10, Paint()..color = AppPalette.textOnDark)
      ..drawCircle(here, 7, Paint()..color = const Color(0xFF3E8EF7));
    if (ring case final colour?) {
      canvas.drawRect(
        (Offset.zero & size).deflate(1),
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 2
          ..color = colour,
      );
    }
  }

  void _label(Canvas canvas, String text, Offset centre) {
    final painter = TextPainter(
      text: TextSpan(
        text: text,
        style: const TextStyle(
          // wcag-ok: the map is dark in both themes, so the dark shade is right
          color: AppPalette.textOnDark,
          fontSize: 12,
          fontFamily: 'Roboto',
        ),
      ),
      textDirection: TextDirection.ltr,
    )..layout();
    painter
      ..paint(canvas, centre - Offset(painter.width / 2, 0))
      ..dispose();
  }

  @override
  bool shouldRepaint(_TownPainter old) =>
      old.position != position ||
      old.home != home ||
      old.radius != radius ||
      old.hysteresis != hysteresis ||
      old.ring != ring;
}
