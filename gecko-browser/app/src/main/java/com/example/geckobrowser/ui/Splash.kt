package com.example.geckobrowser.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geckobrowser.BackTarget
import com.example.geckobrowser.BrowserViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** horiZen night field; deliberately independent of the light/dark chrome. */
val HorizenNight = Color(0xFF160C42)

/** Ring radii and stroke on the 512-unit logo stage, outermost first. */
private val ringRadii = floatArrayOf(176f, 112f, 48f)
private const val ringStroke = 32f

/** One waterline ripple: y, stroke, amplitude, wavelength, alpha (512 units). */
private data class Ripple(
    val y: Float,
    val stroke: Float,
    val amplitude: Float,
    val wavelength: Float,
    val alpha: Float,
)

/** Reflection rows under the horizon, fading with depth. */
private val ripples = listOf(
    Ripple(270f, 12f, 4f, 36f, 1.00f),
    Ripple(283f, 9f, 6f, 30f, 0.95f),
    Ripple(297f, 13f, 5f, 34f, 0.90f),
    Ripple(313f, 9f, 7f, 28f, 0.82f),
    Ripple(331f, 11f, 6f, 32f, 0.72f),
    Ripple(351f, 8f, 6f, 26f, 0.62f),
    Ripple(373f, 9f, 5f, 30f, 0.52f),
    Ripple(397f, 7f, 4f, 24f, 0.42f),
    Ripple(422f, 6f, 3f, 28f, 0.32f),
    Ripple(446f, 5f, 2f, 22f, 0.22f),
)

private val wordmarkGradient = Brush.linearGradient(
    listOf(Color(0xFFFF9BE0), Color(0xFFB49CFF), Color(0xFF3FB0FF)),
)

/**
 * The logo: three white rings over a horizon with a rippled reflection.
 * [progress] 0..1 expands the stack out of the horizon like a sunrise; 1 is
 * the resting mark. [tint] is the ring ink (white on the night field, the
 * chrome text colour on themed surfaces).
 */
@Composable
fun HorizenMark(
    progress: Float,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    Canvas(modifier) {
        val unit = min(size.width, size.height) / 512f
        val cx = size.width / 2f
        val cy = size.height / 2f
        val p = progress.coerceIn(0f, 1f)

        // Above the horizon: three concentric arcs expand outward.
        ringRadii.forEachIndexed { index, radius ->
            val stagger = (ringRadii.lastIndex - index) * 0.06f
            val local = ((p - stagger) / 0.72f).coerceIn(0f, 1f)
            if (local <= 0f) return@forEachIndexed
            val eased = 1f - (1f - local) * (1f - local)
            val r = radius * unit * (0.52f + 0.48f * eased)
            drawArc(
                color = tint.copy(alpha = 0.35f + 0.65f * eased),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = ringStroke * unit, cap = StrokeCap.Butt),
            )
        }

        // Bright glint along the horizon.
        val glint = ((p - 0.18f) / 0.42f).coerceIn(0f, 1f)
        if (glint > 0f) {
            drawLine(
                color = tint.copy(alpha = 0.9f * glint),
                start = Offset(cx - 192f * unit * glint, cy),
                end = Offset(cx + 192f * unit * glint, cy),
                strokeWidth = 3f * unit,
            )
        }

        // Below: wavy reflection rows, fading with depth.
        val reflect = ((p - 0.30f) / 0.55f).coerceIn(0f, 1f)
        if (reflect <= 0f) return@Canvas
        ripples.forEachIndexed { index, row ->
            val dy = row.y - 256f
            val halfWidth = sqrt((192f * 192f - dy * dy).coerceAtLeast(0f)) * 0.92f
            if (halfWidth <= 0f) return@forEachIndexed
            val path = Path()
            val startX = cx - halfWidth * unit
            val endX = cx + halfWidth * unit
            val phase = if (index % 2 == 0) 0f else PI.toFloat()
            val yBase = cy + dy * unit
            val step = 6f * unit
            var x = startX
            var first = true
            while (x <= endX) {
                val angle = ((x - startX) / unit) / row.wavelength * 2f * PI.toFloat() + phase
                val y = yBase + sin(angle) * row.amplitude * unit
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += step
            }
            drawPath(
                path = path,
                color = tint.copy(alpha = row.alpha * reflect),
                style = Stroke(width = row.stroke * unit, cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * Full-screen splash: the mark on the night field, the wordmark fading in
 * below it, all driven by one 0..1 [progress] so the caller owns the clock.
 */
@Composable
fun HorizenSplash(progress: Float, modifier: Modifier = Modifier) {
    val p = progress.coerceIn(0f, 1f)
    val wordIn = ((p - 0.22f) / 0.38f).coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxSize()
            .background(HorizenNight),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.offset(y = (-18).dp),
        ) {
            HorizenMark(progress = p, modifier = Modifier.size(188.dp))
            Spacer(Modifier.height(26.dp))
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .offset(y = ((1f - wordIn) * 10f).dp)
                    .alpha(wordIn),
            ) {
                Text(
                    "hori",
                    color = Color(0xFFF4F0FF),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-1).sp,
                )
                Text(
                    "Z",
                    style = TextStyle(
                        brush = wordmarkGradient,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-1).sp,
                    ),
                )
                Text(
                    "en",
                    color = Color(0xFFF4F0FF),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-1).sp,
                )
            }
        }
    }
}

private val splashEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

/**
 * The app plus its splash. The splash runs for at most 1.2s and skips ahead the
 * moment the restored tabs are ready (never less than a beat, so the rings are
 * seen). Hand-over shrinks the logo while the browser rises into place.
 */
@Composable
fun BrowserRoot(
    vm: BrowserViewModel,
    sheetProgress: Animatable<Float, AnimationVector1D>,
    tabsProgress: Animatable<Float, AnimationVector1D>? = null,
    backScrub: Animatable<Float, AnimationVector1D>? = null,
    backPop: Animatable<Float, AnimationVector1D>? = null,
    backTarget: BackTarget? = null,
    onPickAddon: () -> Unit,
    onExit: () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    var splashVisible by remember { mutableStateOf(true) }
    val progress = remember { Animatable(0f) }
    val handover = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        val start = SystemClock.uptimeMillis()
        if (reduceMotion) {
            progress.snapTo(1f)
        } else {
            launch { progress.animateTo(1f, tween(1200, easing = splashEasing)) }
        }
        while (!vm.ready && SystemClock.uptimeMillis() - start < 1200) delay(30)
        val elapsed = SystemClock.uptimeMillis() - start
        // Give the mark one visible beat, but never hold the browser back.
        if (!reduceMotion && elapsed < 420) delay(420 - elapsed)
        handover.animateTo(1f, spatialSpring(reduceMotion))
        splashVisible = false
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(HorizenNight),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = handover.value
                    val s = 0.965f + 0.035f * handover.value
                    scaleX = s
                    scaleY = s
                    translationY = (1f - handover.value) * 26.dp.toPx()
                    transformOrigin = TransformOrigin(0.5f, 0.42f)
                },
        ) {
            BrowserApp(
                vm = vm,
                onPickAddon = onPickAddon,
                onExit = onExit,
                sheetProgress = sheetProgress,
                tabsProgress = tabsProgress,
                backScrub = backScrub,
                backPop = backPop,
                backTarget = backTarget,
            )
        }
        if (splashVisible) {
            HorizenSplash(
                progress = progress.value,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (1f - handover.value).coerceIn(0f, 1f)
                        val s = 1f - 0.06f * handover.value
                        scaleX = s
                        scaleY = s
                        translationY = -14.dp.toPx() * handover.value
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    },
            )
        }
    }
}
