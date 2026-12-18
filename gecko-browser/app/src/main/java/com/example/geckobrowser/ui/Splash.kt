package com.example.geckobrowser.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geckobrowser.BackTarget
import com.example.geckobrowser.BrowserViewModel
import com.example.geckobrowser.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Ring radii and stroke on the 512-unit logo stage, outermost first. */
private val ringRadii = floatArrayOf(176f, 112f, 48f)
private const val ringStroke = 32f

/** One reflection cut: y, thickness, amplitude, wavelength, phase (512 units). */
private data class Ripple(
    val y: Float,
    val thickness: Float,
    val amplitude: Float,
    val wavelength: Float,
    val phase: Float,
)

/** Ripple bands that chop the mirrored rings into water, fading with depth. */
private val ripples = listOf(
    Ripple(262f, 9f, 4f, 40f, 0.0f),
    Ripple(279f, 8f, 6f, 33f, 1.3f),
    Ripple(295f, 11f, 5f, 37f, 2.1f),
    Ripple(313f, 8f, 7f, 29f, 0.7f),
    Ripple(330f, 10f, 6f, 35f, 2.6f),
    Ripple(349f, 7f, 6f, 27f, 1.1f),
    Ripple(367f, 9f, 5f, 31f, 2.9f),
    Ripple(387f, 7f, 5f, 25f, 0.4f),
    Ripple(407f, 6f, 4f, 29f, 1.9f),
    Ripple(429f, 5f, 3f, 23f, 0.9f),
    Ripple(451f, 4f, 2f, 27f, 2.2f),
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
    /** Null draws the exact logo; a colour draws the tinted vector mark. */
    tint: Color? = null,
) {
    val p0 = progress.coerceIn(0f, 1f)
    if (tint == null) {
        // Exact artwork. Entrance is 0.97 -> 1 with opacity, never scale 0.
        Image(
            painter = painterResource(R.drawable.logo_zen),
            contentDescription = null,
            modifier = modifier.graphicsLayer {
                val s = 0.97f + 0.03f * p0
                scaleX = s
                scaleY = s
                alpha = p0
            },
        )
        return
    }
    val ink = tint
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
                color = ink.copy(alpha = 0.35f + 0.65f * eased),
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
                color = ink.copy(alpha = 0.9f * glint),
                start = Offset(cx - 192f * unit * glint, cy),
                end = Offset(cx + 192f * unit * glint, cy),
                strokeWidth = 3f * unit,
            )
        }

        // Below: the rings mirrored and chopped by wavy ripple bands, so the
        // reflection reads as broken water instead of stripes.
        val reflect = ((p - 0.30f) / 0.55f).coerceIn(0f, 1f)
        if (reflect <= 0f) return@Canvas
        val rippleMask = Path()
        val x0 = cx - 192f * unit
        val x1 = cx + 192f * unit
        val step = 6f * unit
        ripples.forEach { row ->
            val yBase = cy + (row.y - 256f) * unit
            val top = ArrayList<Offset>()
            val bottom = ArrayList<Offset>()
            var x = x0
            while (x <= x1) {
                val t = (x - x0) / unit / row.wavelength * 2f * PI.toFloat() + row.phase
                val topY = yBase + sin(t) * row.amplitude * unit +
                    sin(t * 1.9f + row.phase * 1.7f) * row.amplitude * 0.45f * unit
                val thickness = row.thickness * unit *
                    (0.7f + 0.3f * sin(t * 1.25f + row.phase * 2.3f))
                top.add(Offset(x, topY))
                bottom.add(Offset(x, topY + thickness))
                x += step
            }
            top.forEachIndexed { i, point ->
                if (i == 0) rippleMask.moveTo(point.x, point.y) else rippleMask.lineTo(point.x, point.y)
            }
            for (i in bottom.indices.reversed()) {
                val point = bottom[i]
                rippleMask.lineTo(point.x, point.y)
            }
            rippleMask.close()
        }
        clipPath(rippleMask) {
            ringRadii.forEach { radius ->
                val r = radius * unit
                drawArc(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            ink.copy(alpha = 0.92f * reflect),
                            ink.copy(alpha = 0.22f * reflect),
                        ),
                        startY = cy,
                        endY = cy + 200f * unit,
                    ),
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = ringStroke * unit, cap = StrokeCap.Butt),
                )
            }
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
            // The logo carries its own black field; matching it keeps the
            // splash seamless from the system splash to the Compose one.
            .background(Color.Black),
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
            .background(Color.Black),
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
