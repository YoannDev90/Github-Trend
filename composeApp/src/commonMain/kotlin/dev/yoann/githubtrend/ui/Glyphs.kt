package dev.yoann.githubtrend.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Tiny hand-drawn glyph set. Avoids pulling the ~10 MB icon artifact for the
 * four shapes this screen needs, and keeps them crisp at any size.
 */
@Composable
fun SearchGlyph(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.1f
        val radius = size.minDimension * 0.3f
        val center = Offset(size.width * 0.42f, size.height * 0.42f)
        drawCircle(tint, radius, center, style = Stroke(stroke))
        drawLine(
            tint,
            start = Offset(center.x + radius * 0.72f, center.y + radius * 0.72f),
            end = Offset(size.width * 0.9f, size.height * 0.9f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun RefreshGlyph(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.12f
        val inset = size.minDimension * 0.16f
        drawArc(
            color = tint,
            startAngle = -40f,
            sweepAngle = 280f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        val head = Path().apply {
            moveTo(size.width * 0.62f, size.height * 0.03f)
            lineTo(size.width * 0.98f, size.height * 0.22f)
            lineTo(size.width * 0.6f, size.height * 0.33f)
            close()
        }
        drawPath(head, tint)
    }
}

@Composable
fun StarGlyph(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outer = size.minDimension * 0.48f
        val inner = outer * 0.45f
        val path = Path()
        for (i in 0 until 10) {
            val radius = if (i % 2 == 0) outer else inner
            val angle = (-90.0 + i * 36.0) * (kotlin.math.PI / 180.0)
            val x = cx + (radius * kotlin.math.cos(angle)).toFloat()
            val y = cy + (radius * kotlin.math.sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, tint)
    }
}

@Composable
fun ForkGlyph(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.1f
        val left = size.width * 0.22f
        val right = size.width * 0.78f
        val top = size.height * 0.2f
        val bottom = size.height * 0.8f
        drawCircle(tint, size.minDimension * 0.11f, Offset(left, top), style = Stroke(stroke))
        drawCircle(tint, size.minDimension * 0.11f, Offset(right, top), style = Stroke(stroke))
        drawCircle(tint, size.minDimension * 0.11f, Offset(size.width / 2f, bottom), style = Stroke(stroke))
        drawLine(tint, Offset(left, top + size.minDimension * 0.11f), Offset(size.width / 2f, bottom), stroke, StrokeCap.Round)
        drawLine(tint, Offset(right, top + size.minDimension * 0.11f), Offset(size.width / 2f, bottom), stroke, StrokeCap.Round)
    }
}

@Composable
fun OpenGlyph(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.11f
        val boxSize = size.minDimension * 0.62f
        val topLeft = Offset(size.width * 0.06f, size.height * 0.32f)
        drawRect(tint, topLeft, Size(boxSize, boxSize), style = Stroke(stroke))
        drawLine(tint, Offset(size.width * 0.5f, size.height * 0.5f), Offset(size.width * 0.95f, size.height * 0.05f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.66f, size.height * 0.05f), Offset(size.width * 0.95f, size.height * 0.05f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.95f, size.height * 0.05f), Offset(size.width * 0.95f, size.height * 0.34f), stroke, StrokeCap.Round)
    }
}

@Composable
fun EyeGlyph(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.1f
        val eye = Path().apply {
            moveTo(size.width * 0.05f, size.height * 0.5f)
            cubicTo(
                size.width * 0.3f, size.height * 0.12f,
                size.width * 0.7f, size.height * 0.12f,
                size.width * 0.95f, size.height * 0.5f,
            )
            cubicTo(
                size.width * 0.7f, size.height * 0.88f,
                size.width * 0.3f, size.height * 0.88f,
                size.width * 0.05f, size.height * 0.5f,
            )
            close()
        }
        drawPath(eye, tint, style = Stroke(stroke))
        drawCircle(tint, size.minDimension * 0.14f, Offset(size.width * 0.5f, size.height * 0.5f))
    }
}

@Composable
fun GlyphUser(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.1f
        drawCircle(
            tint,
            size.minDimension * 0.19f,
            Offset(size.width * 0.5f, size.height * 0.3f),
            style = Stroke(stroke),
        )
        drawArc(
            color = tint,
            startAngle = 200f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(size.width * 0.14f, size.height * 0.42f),
            size = Size(size.width * 0.72f, size.height * 0.78f),
            style = Stroke(stroke),
        )
    }
}

@Composable
fun GlyphClose(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.1f
        val inset = size.minDimension * 0.24f
        drawLine(
            tint,
            start = Offset(inset, inset),
            end = Offset(size.width - inset, size.height - inset),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            tint,
            start = Offset(size.width - inset, inset),
            end = Offset(inset, size.height - inset),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun GlyphGear(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.1f
        val center = Offset(size.width / 2f, size.height / 2f)
        val inner = size.minDimension * 0.24f
        val outer = size.minDimension * 0.42f

        drawCircle(tint, inner, center, style = Stroke(stroke))
        repeat(8) { index ->
            val angle = (2.0 * 3.14159265 / 8.0) * index
            val dx = kotlin.math.cos(angle).toFloat()
            val dy = kotlin.math.sin(angle).toFloat()
            drawLine(
                tint,
                start = Offset(center.x + dx * inner * 0.9f, center.y + dy * inner * 0.9f),
                end = Offset(center.x + dx * outer, center.y + dy * outer),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** A left arrow, for leaving a page rather than closing a dialog. */
@Composable
fun GlyphBack(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.1f
        val inset = size.minDimension * 0.22f
        val middle = size.height / 2f
        drawLine(
            tint,
            start = Offset(inset, middle),
            end = Offset(size.width - inset, middle),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            tint,
            start = Offset(inset, middle),
            end = Offset(size.width * 0.42f, size.height * 0.22f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            tint,
            start = Offset(inset, middle),
            end = Offset(size.width * 0.42f, size.height * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
