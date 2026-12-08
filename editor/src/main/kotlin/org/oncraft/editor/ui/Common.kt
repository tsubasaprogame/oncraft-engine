package org.oncraft.editor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Glyph {
    PLAY, PAUSE, STOP, BUILD,
    CHEVRON_RIGHT, CHEVRON_DOWN,
    EYE, SEARCH, FOLDER, CUBE, TERRAIN, WATER, TREE, SUN, SKY, ENTITY,
    GRID, AXES, GAUGE, CAMERA, LAYERS, TRASH,
    SELECT, RAISE, SMOOTH, PAINT, FLATTEN,
}

/** Small line glyphs drawn with Canvas: no icon font dependency in the editor module. */
@Composable
fun GlyphIcon(
    glyph: Glyph,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 13.dp,
    strokeWidth: Float = 1.4f,
) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val s = minOf(w, h)
        val sw = strokeWidth.dp.toPx()
        val stroke = Stroke(width = sw)
        fun p(x: Float, y: Float) = Offset(x * w, y * h)
        val path = Path()
        when (glyph) {
            Glyph.PLAY -> {
                path.moveTo(w * 0.32f, h * 0.18f)
                path.lineTo(w * 0.82f, h * 0.5f)
                path.lineTo(w * 0.32f, h * 0.82f)
                path.close()
                drawPath(path, tint)
            }
            Glyph.PAUSE -> {
                drawRect(tint, p(0.28f, 0.2f), Size(w * 0.16f, h * 0.6f))
                drawRect(tint, p(0.56f, 0.2f), Size(w * 0.16f, h * 0.6f))
            }
            Glyph.STOP -> drawRect(tint, p(0.24f, 0.24f), Size(w * 0.52f, h * 0.52f))
            Glyph.BUILD -> {
                drawLine(tint, p(0.18f, 0.82f), p(0.5f, 0.5f), sw)
                drawLine(tint, p(0.52f, 0.18f), p(0.82f, 0.48f), sw)
                drawLine(tint, p(0.62f, 0.28f), p(0.44f, 0.46f), sw)
                drawLine(tint, p(0.3f, 0.7f), p(0.18f, 0.82f), sw)
            }
            Glyph.CHEVRON_RIGHT, Glyph.CHEVRON_DOWN -> {
                if (glyph == Glyph.CHEVRON_RIGHT) {
                    path.moveTo(w * 0.38f, h * 0.2f)
                    path.lineTo(w * 0.68f, h * 0.5f)
                    path.lineTo(w * 0.38f, h * 0.8f)
                } else {
                    path.moveTo(w * 0.2f, h * 0.38f)
                    path.lineTo(w * 0.5f, h * 0.68f)
                    path.lineTo(w * 0.8f, h * 0.38f)
                }
                drawPath(path, tint, style = stroke)
            }
            Glyph.EYE -> {
                drawOval(tint, p(0.1f, 0.3f), Size(w * 0.8f, h * 0.4f), style = stroke)
                drawCircle(tint, radius = s * 0.11f, center = p(0.5f, 0.5f), style = stroke)
            }
            Glyph.SEARCH -> {
                drawCircle(tint, radius = s * 0.24f, center = p(0.43f, 0.42f), style = stroke)
                drawLine(tint, p(0.62f, 0.62f), p(0.84f, 0.84f), sw)
            }
            Glyph.FOLDER -> {
                path.moveTo(w * 0.12f, h * 0.28f)
                path.lineTo(w * 0.4f, h * 0.28f)
                path.lineTo(w * 0.5f, h * 0.4f)
                path.lineTo(w * 0.88f, h * 0.4f)
                path.lineTo(w * 0.88f, h * 0.8f)
                path.lineTo(w * 0.12f, h * 0.8f)
                path.close()
                drawPath(path, tint, style = stroke)
            }
            Glyph.CUBE -> {
                val pts = listOf(
                    p(0.5f, 0.1f), p(0.88f, 0.3f), p(0.88f, 0.7f),
                    p(0.5f, 0.9f), p(0.12f, 0.7f), p(0.12f, 0.3f),
                )
                path.moveTo(pts[0].x, pts[0].y)
                pts.drop(1).forEach { path.lineTo(it.x, it.y) }
                path.close()
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(0.5f, 0.5f), p(0.88f, 0.3f), sw)
                drawLine(tint, p(0.5f, 0.5f), p(0.12f, 0.3f), sw)
                drawLine(tint, p(0.5f, 0.5f), p(0.5f, 0.9f), sw)
            }
            Glyph.TERRAIN -> {
                path.moveTo(w * 0.08f, h * 0.82f)
                path.lineTo(w * 0.3f, h * 0.35f)
                path.lineTo(w * 0.5f, h * 0.65f)
                path.lineTo(w * 0.65f, h * 0.45f)
                path.lineTo(w * 0.92f, h * 0.82f)
                path.close()
                drawPath(path, tint, style = stroke)
            }
            Glyph.WATER -> {
                for (i in 0 until 3) {
                    val y = h * (0.34f + i * 0.18f)
                    path.moveTo(w * 0.1f, y)
                    path.quadraticTo(w * 0.3f, y - h * 0.12f, w * 0.5f, y)
                    path.quadraticTo(w * 0.7f, y + h * 0.12f, w * 0.9f, y)
                    drawPath(path, tint, style = stroke)
                    path.reset()
                }
            }
            Glyph.TREE -> {
                path.moveTo(w * 0.5f, h * 0.15f)
                path.lineTo(w * 0.25f, h * 0.62f)
                path.lineTo(w * 0.75f, h * 0.62f)
                path.close()
                drawPath(path, tint, style = stroke)
                drawLine(tint, p(0.5f, 0.62f), p(0.5f, 0.86f), sw)
            }
            Glyph.SUN -> {
                drawCircle(tint, radius = s * 0.17f, center = p(0.5f, 0.5f), style = stroke)
                for (i in 0 until 8) {
                    val angle = Math.toRadians(i * 45.0)
                    val dx = kotlin.math.cos(angle).toFloat()
                    val dy = kotlin.math.sin(angle).toFloat()
                    drawLine(
                        tint,
                        Offset(w * 0.5f + dx * s * 0.28f, h * 0.5f + dy * s * 0.28f),
                        Offset(w * 0.5f + dx * s * 0.4f, h * 0.5f + dy * s * 0.4f),
                        sw,
                    )
                }
            }
            Glyph.SKY -> {
                drawCircle(tint, radius = s * 0.2f, center = p(0.4f, 0.55f), style = stroke)
                drawCircle(tint, radius = s * 0.16f, center = p(0.62f, 0.5f), style = stroke)
                drawLine(tint, p(0.25f, 0.7f), p(0.78f, 0.7f), sw)
            }
            Glyph.ENTITY -> {
                drawRect(tint, p(0.18f, 0.18f), Size(w * 0.64f, h * 0.64f), style = stroke)
                drawRect(tint, p(0.36f, 0.36f), Size(w * 0.28f, h * 0.28f), style = stroke)
            }
            Glyph.GRID -> {
                drawRect(tint, p(0.15f, 0.15f), Size(w * 0.7f, h * 0.7f), style = stroke)
                drawLine(tint, p(0.15f, 0.5f), p(0.85f, 0.5f), sw)
                drawLine(tint, p(0.5f, 0.15f), p(0.5f, 0.85f), sw)
            }
            Glyph.AXES -> {
                drawLine(tint, p(0.2f, 0.8f), p(0.2f, 0.2f), sw)
                drawLine(tint, p(0.2f, 0.8f), p(0.85f, 0.8f), sw)
                drawLine(tint, p(0.2f, 0.8f), p(0.66f, 0.38f), sw)
            }
            Glyph.GAUGE -> {
                drawArc(
                    tint, startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = p(0.12f, 0.2f), size = Size(w * 0.76f, h * 0.76f), style = stroke,
                )
                drawLine(tint, p(0.5f, 0.58f), p(0.72f, 0.34f), sw)
                drawCircle(tint, radius = s * 0.04f, center = p(0.5f, 0.58f))
            }
            Glyph.CAMERA -> {
                drawRect(tint, p(0.1f, 0.3f), Size(w * 0.8f, h * 0.5f), style = stroke)
                drawRect(tint, p(0.3f, 0.2f), Size(w * 0.22f, h * 0.12f), style = stroke)
                drawCircle(tint, radius = s * 0.15f, center = p(0.5f, 0.56f), style = stroke)
            }
            Glyph.LAYERS -> {
                for (i in 0 until 3) {
                    val y = h * (0.26f + i * 0.2f)
                    path.moveTo(w * 0.5f, y - h * 0.12f)
                    path.lineTo(w * 0.85f, y)
                    path.lineTo(w * 0.5f, y + h * 0.12f)
                    path.lineTo(w * 0.15f, y)
                    path.close()
                    drawPath(path, tint, style = stroke)
                    path.reset()
                }
            }
            Glyph.TRASH -> {
                drawRect(tint, p(0.22f, 0.3f), Size(w * 0.56f, h * 0.56f), style = stroke)
                drawLine(tint, p(0.15f, 0.28f), p(0.85f, 0.28f), sw)
                drawLine(tint, p(0.4f, 0.18f), p(0.6f, 0.18f), sw)
                drawLine(tint, p(0.42f, 0.44f), p(0.42f, 0.72f), sw)
                drawLine(tint, p(0.58f, 0.44f), p(0.58f, 0.72f), sw)
            }
            Glyph.SELECT -> {
                path.moveTo(w * 0.22f, h * 0.14f)
                path.lineTo(w * 0.78f, h * 0.55f)
                path.lineTo(w * 0.52f, h * 0.6f)
                path.lineTo(w * 0.42f, h * 0.86f)
                path.close()
                drawPath(path, tint, style = stroke)
            }
            Glyph.RAISE -> {
                drawLine(tint, p(0.5f, 0.8f), p(0.5f, 0.22f), sw)
                drawLine(tint, p(0.5f, 0.22f), p(0.3f, 0.42f), sw)
                drawLine(tint, p(0.5f, 0.22f), p(0.7f, 0.42f), sw)
                drawLine(tint, p(0.18f, 0.88f), p(0.82f, 0.88f), sw)
            }
            Glyph.SMOOTH -> {
                path.moveTo(w * 0.1f, h * 0.62f)
                path.quadraticTo(w * 0.32f, h * 0.18f, w * 0.52f, h * 0.55f)
                path.quadraticTo(w * 0.72f, h * 0.88f, w * 0.9f, h * 0.42f)
                drawPath(path, tint, style = stroke)
            }
            Glyph.PAINT -> {
                path.moveTo(w * 0.18f, h * 0.82f)
                path.quadraticTo(w * 0.22f, h * 0.55f, w * 0.48f, h * 0.52f)
                path.lineTo(w * 0.76f, h * 0.2f)
                path.lineTo(w * 0.82f, h * 0.34f)
                path.lineTo(w * 0.54f, h * 0.64f)
                path.quadraticTo(w * 0.46f, h * 0.86f, w * 0.18f, h * 0.82f)
                path.close()
                drawPath(path, tint, style = stroke)
            }
            Glyph.FLATTEN -> {
                drawLine(tint, p(0.12f, 0.62f), p(0.88f, 0.62f), sw)
                drawLine(tint, p(0.12f, 0.78f), p(0.88f, 0.78f), sw)
                path.moveTo(w * 0.28f, h * 0.5f)
                path.lineTo(w * 0.5f, h * 0.24f)
                path.lineTo(w * 0.72f, h * 0.5f)
                path.close()
                drawPath(path, tint, style = stroke)
            }
        }
    }
}

@Composable
fun PanelHead(title: String, meta: String? = null, modifier: Modifier = Modifier) {
    val colors = editorColors
    Row(
        modifier.fillMaxWidth().height(36.dp).padding(start = 12.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(),
            color = colors.muted,
            fontSize = 8.sp,
            letterSpacing = 1.2.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.weight(1f))
        if (meta != null) {
            Text(meta, color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 8.sp)
        }
    }
}

@Composable
fun SectionHeader(title: String, meta: String? = null, modifier: Modifier = Modifier) {
    val colors = editorColors
    Row(
        modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = colors.muted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
        )
        Spacer(Modifier.weight(1f))
        if (meta != null) {
            Text(meta, color = colors.faint, fontFamily = FontFamily.Monospace, fontSize = 7.5.sp)
        }
    }
}

@Composable
fun ThinDivider(color: Color = editorColors.lineSoft) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(5.dp)) {
        drawCircle(color)
    }
}

@Composable
fun RowScope.LabelValue(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = editorColors
    Column(modifier) {
        Text(label.uppercase(), color = colors.faint, fontSize = 6.5.sp, letterSpacing = 0.9.sp)
        Text(value, color = valueColor, fontFamily = FontFamily.Monospace, fontSize = 9.5.sp)
    }
}

internal val DashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
