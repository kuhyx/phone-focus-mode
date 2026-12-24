/// The invented town: tap or drag to carry the phone somewhere.
library;

import 'dart:math';

import 'package:design_system/design_system.dart';
import 'package:focus_owner/site/sim_phone.dart';
import 'package:material_ui/material_ui.dart';

/// The drawn map with the home zone and the phone on it.
class TownMap extends StatelessWidget {
  const TownMap({required this.phone, super.key});

  final SimPhone phone;

  @override
  Widget build(BuildContext context) {
    return AspectRatio(
      aspectRatio: townSize.x / townSize.y,
      child: LayoutBuilder(
        builder: (context, box) {
          void move(Offset at) {
            final scale = townSize.x / box.maxWidth;
            phone.change(
              () => phone.position = Point(
                (at.dx * scale).clamp(0, townSize.x),
                (at.dy * scale).clamp(0, townSize.y),
              ),
            );
          }

          Offset? last;
          return Semantics(
            label: 'Map of an invented town. Tap to move the phone.',
            child: GestureDetector(
              key: const Key('town-map'),
              onTapUp: (d) => move(d.localPosition),
              onPanUpdate: (d) => last = d.localPosition,
              onPanEnd: (_) {
                if (last != null) move(last!);
              },
              child: CustomPaint(
                size: Size.infinite,
                painter: _TownPainter(
                  position: phone.position,
                  home: phone.home,
                  radius: phone.config.radiusM.toDouble(),
                  hysteresis: phone.config.hysteresisM.toDouble(),
                ),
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
  });

  final Point<double> position;
  final Point<double>? home;
  final double radius;
  final double hysteresis;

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
          Paint()..color = AppPalette.accent.withValues(alpha: 0.28),
        )
        ..drawCircle(
          centre,
          radius * scale,
          Paint()
            ..style = PaintingStyle.stroke
            ..strokeWidth = 2
            ..color = AppPalette.accent,
        )
        ..drawCircle(
          centre,
          (radius + hysteresis) * scale,
          Paint()
            ..style = PaintingStyle.stroke
            ..strokeWidth = 1
            ..color = AppPalette.accent.withValues(alpha: 0.6),
        );
    }
    for (final MapEntry(key: name, value: spot) in places.entries) {
      canvas.drawCircle(
        at(spot.x, spot.y),
        4,
        Paint()..color = AppPalette.mutedOnDark,
      );
      _label(canvas, name, at(spot.x, spot.y) + const Offset(0, 6));
    }
    final here = at(position.x, position.y);
    canvas
      ..drawCircle(here, 10, Paint()..color = AppPalette.textOnDark)
      ..drawCircle(here, 7, Paint()..color = const Color(0xFF3E8EF7));
  }

  void _label(Canvas canvas, String text, Offset centre) {
    final painter = TextPainter(
      text: TextSpan(
        text: text,
        style: const TextStyle(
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
      old.hysteresis != hysteresis;
}
