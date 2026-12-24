// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The materials of the PS2 theme: ribbed black plastic, moulded keys, a recessed glass display and
 * a blue LED. Everything is drawn from gradients, so there is no artwork to load, and nothing here
 * animates by itself: a screen at rest costs the GPU nothing.
 *
 * The parts shared with the other themes ([skeuoKey], [skeuoPanel]) do nothing unless the PS2
 * theme is the one chosen.
 */
object Skeuo {
    val on: Boolean get() = ThemePreferences.mode.value == ThemeMode.Ps2

    val Body = Color(0xFF0B0C10)
    val PlasticLight = Color(0xFF33363F)
    val Plastic = Color(0xFF212329)
    val PlasticDark = Color(0xFF121317)
    val Led = Color(0xFF3E8BFF)
    val LedBright = Color(0xFFA9CCFF)
    val PowerGreen = Color(0xFF3BE383)
    val StandbyAmber = Color(0xFFFFB02E)
    val DisplayInk = Color(0xFFCFE2FF)
    val DisplayInkDim = Color(0xFF8EA9D6)
    val PlasticInk = Color(0xFFB9BEC9)
}

/** Fine horizontal ribs, as on the console's case. One repeating gradient, so one draw call. */
fun Modifier.ribbedPlastic(pitch: Dp = 5.dp): Modifier = drawWithCache {
    val body = Brush.verticalGradient(listOf(Skeuo.PlasticLight, Skeuo.Plastic, Skeuo.PlasticDark))
    val ribs = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.075f),
        0.28f to Color.Transparent,
        0.62f to Color.Black.copy(alpha = 0.10f),
        1f to Color.Black.copy(alpha = 0.42f),
        startY = 0f,
        endY = pitch.toPx(),
        tileMode = TileMode.Repeated,
    )
    onDrawBehind {
        drawRect(body)
        drawRect(ribs)
    }
}

/** The edge where a raised part meets the one below it: a lit line over a soft shadow. */
fun DrawScope.seam(y: Float, down: Boolean) {
    val shadow = 10.dp.toPx() * if (down) 1f else -1f
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent), startY = y, endY = y + shadow,
        ),
        topLeft = Offset(0f, if (down) y else y + shadow),
        size = Size(size.width, kotlin.math.abs(shadow)),
    )
    drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
}

/** A moulded key: lit from above, darker at the foot, and lit blue from inside when [lit]. */
fun Modifier.plasticKey(shape: Shape, lit: Boolean = false, pressed: Boolean = false): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val face = when {
        lit && pressed -> listOf(Color(0xFF0E3C94), Color(0xFF1B62DE))
        lit -> listOf(Color(0xFF4F97FF), Color(0xFF1C5FD9), Color(0xFF0C3A93))
        pressed -> listOf(Skeuo.PlasticDark, Skeuo.Plastic)
        else -> listOf(Color(0xFF42454F), Color(0xFF292B32), Color(0xFF191A1F))
    }
    val fill = Brush.verticalGradient(face)
    val edge = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = if (pressed) 0.08f else if (lit) 0.55f else 0.30f), Color.Black.copy(alpha = 0.65f)),
    )
    onDrawBehind {
        drawOutline(outline, fill)
        drawOutline(outline, edge, style = Stroke(1.2.dp.toPx()))
    }
}

/** A glass display set into the case: dark, its top edge in shadow and its foot catching light. */
fun Modifier.recessedDisplay(corner: Dp = 10.dp): Modifier = drawWithCache {
    val r = CornerRadius(corner.toPx())
    val glass = Brush.verticalGradient(listOf(Color(0xFF050B1A), Color(0xFF0A1836)))
    val inner = Brush.verticalGradient(
        listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent), endY = 9.dp.toPx(),
    )
    val lip = Brush.verticalGradient(listOf(Color.Black, Color.White.copy(alpha = 0.22f)))
    onDrawBehind {
        drawRoundRect(glass, cornerRadius = r)
        drawRoundRect(inner, cornerRadius = r)
        drawRoundRect(lip, cornerRadius = r, style = Stroke(1.3.dp.toPx()))
    }
}

/** A round LED with its glow. */
@Composable
fun LedDot(color: Color, modifier: Modifier = Modifier, dot: Dp = 7.dp) {
    Box(
        modifier.size(dot * 2.6f).drawWithCache {
            val glow = Brush.radialGradient(listOf(color.copy(alpha = 0.55f), Color.Transparent))
            val core = Brush.radialGradient(listOf(Color.White, color), radius = dot.toPx() * 0.62f)
            onDrawBehind {
                drawCircle(glow)
                drawCircle(core, radius = dot.toPx() / 2f)
            }
        },
    )
}

/**
 * The bevel that turns a flat control into a moulded one: a sheen from the top, a shaded foot and a
 * lit edge, laid over whatever colour the control has. Only under the PS2 theme.
 */
fun Modifier.skeuoKey(shape: Shape): Modifier = if (!Skeuo.on) this else drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.085f),
        0.5f to Color.Transparent,
        1f to Color.Black.copy(alpha = 0.20f),
    )
    val edge = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.26f), Color.Black.copy(alpha = 0.60f)))
    onDrawWithContent {
        drawContent()
        drawOutline(outline, sheen)
        drawOutline(outline, edge, style = Stroke(1.dp.toPx()))
    }
}

/** The lit edge alone, for a panel too large for the sheen of a key. Only under the PS2 theme. */
fun Modifier.skeuoEdge(shape: Shape): Modifier = if (!Skeuo.on) this else drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val edge = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.Black.copy(alpha = 0.65f)))
    onDrawWithContent {
        drawContent()
        drawOutline(outline, edge, style = Stroke(1.2.dp.toPx()))
    }
}

/** A mixing-desk fader: a lit slot, and a metal cap with a line across it. */
fun DrawScope.drawFader(edge: Float, usable: Float, at: Float, lamp: Color, tick: Color, steps: Int) {
    val middle = size.height / 2f
    val slot = 6.dp.toPx()
    val top = middle - slot / 2f
    val r = CornerRadius(slot / 2f)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.Black, Color(0xFF24262D)), startY = top, endY = top + slot),
        Offset(edge, top), Size(usable, slot), r,
    )
    drawRoundRect(lamp, Offset(edge, top + 1.dp.toPx()), Size(usable * at, slot - 2.dp.toPx()), r)
    if (steps in 2..12) for (i in 0..steps) {
        val x = edge + usable * i / steps
        drawLine(tick, Offset(x, middle + slot), Offset(x, middle + slot + 3.dp.toPx()), 1.dp.toPx())
    }
    val cap = Size(15.dp.toPx(), 24.dp.toPx())
    val corner = Offset((edge + usable * at - cap.width / 2f).coerceIn(0f, size.width - cap.width), middle - cap.height / 2f)
    val capR = CornerRadius(4.dp.toPx())
    drawRoundRect(
        Brush.verticalGradient(
            0f to Color(0xFFB4BAC8), 0.46f to Color(0xFF6A6F7D), 0.54f to Color(0xFF4A4E5A), 1f to Color(0xFF30333B),
            startY = corner.y, endY = corner.y + cap.height,
        ),
        corner, cap, capR,
    )
    drawRoundRect(Color.Black.copy(alpha = 0.7f), corner, cap, capR, style = Stroke(1.dp.toPx()))
    drawLine(lamp, Offset(corner.x + 3.dp.toPx(), middle), Offset(corner.x + cap.width - 3.dp.toPx(), middle), 2.dp.toPx())
}

/** Ribbed plastic behind a bar or a side panel. Only under the PS2 theme. */
fun Modifier.skeuoPanel(): Modifier = if (!Skeuo.on) this else ribbedPlastic()

/** The app's on/off switch: Material's, or under the PS2 theme a slide switch with an LED track. */
@Composable
fun ArmsSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (!Skeuo.on) {
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, enabled = enabled)
        return
    }
    val at by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.8f, stiffness = 700f), label = "slide")
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .then(
                if (onCheckedChange == null) Modifier
                else Modifier.clickable(source, null, enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) },
            )
            .alpha(if (enabled) 1f else 0.45f)
            .size(width = 54.dp, height = 30.dp)
            .drawWithCache {
                val r = CornerRadius(8.dp.toPx())
                val well = Brush.verticalGradient(listOf(Color(0xFF050608), Color(0xFF1B1D23)))
                val lamp = Brush.verticalGradient(listOf(Color(0xFF1650C4), Color(0xFF4C95FF)))
                val lip = Brush.verticalGradient(listOf(Color.Black, Color.White.copy(alpha = 0.25f)))
                val knobW = 25.dp.toPx()
                val inset = 3.dp.toPx()
                val knob = Brush.verticalGradient(listOf(Color(0xFF7A7F8C), Color(0xFF3C3F49), Color(0xFF2A2C33)))
                val knobEdge = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.6f)))
                onDrawBehind {
                    drawRoundRect(well, cornerRadius = r)
                    drawRoundRect(lamp, cornerRadius = r, alpha = at)
                    drawRoundRect(lip, cornerRadius = r, style = Stroke(1.2.dp.toPx()))
                    val x = inset + (size.width - knobW - inset * 2) * at
                    val knobSize = Size(knobW, size.height - inset * 2)
                    val kr = CornerRadius(6.dp.toPx())
                    drawRoundRect(knob, Offset(x, inset), knobSize, kr)
                    drawRoundRect(knobEdge, Offset(x, inset), knobSize, kr, style = Stroke(1.dp.toPx()))
                    // The grip: three grooves, each with its lit side.
                    for (i in -1..1) {
                        val gx = x + knobW / 2f + i * 4.dp.toPx()
                        val top = size.height * 0.34f
                        val foot = size.height * 0.66f
                        drawLine(Color.Black.copy(alpha = 0.55f), Offset(gx, top), Offset(gx, foot), 1.4.dp.toPx())
                        drawLine(Color.White.copy(alpha = 0.22f), Offset(gx + 1.4.dp.toPx(), top), Offset(gx + 1.4.dp.toPx(), foot), 1.dp.toPx())
                    }
                }
            },
    )
}
