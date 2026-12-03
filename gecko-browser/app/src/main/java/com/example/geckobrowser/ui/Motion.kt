package com.example.geckobrowser.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * horiZen motion tokens. Behaviour/visuals unchanged; only motion changes.
 * Spatial motion uses springs, not tween(); alpha/colour uses a short fade.
 */
object Motion {
    /** damping ~0.8, stiffness ~380 for spatial motion. */
    const val SPATIAL_DAMPING: Float = 0.9f
    const val SPATIAL_STIFFNESS: Float = 200f

    /** Press feedback uses a tighter spring. */
    const val FAST_DAMPING: Float = 0.9f
    const val FAST_STIFFNESS: Float = 800f

    /** Alpha/colour fade, ~120-160ms. */
    const val FADE_MS: Int = 140

    val morphEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
}

fun spatialSpring(
    dampingRatio: Float = Motion.SPATIAL_DAMPING,
    stiffness: Float = Motion.SPATIAL_STIFFNESS,
): FiniteAnimationSpec<Float> = spring(dampingRatio = dampingRatio, stiffness = stiffness)

fun fastSpring(
    dampingRatio: Float = Motion.FAST_DAMPING,
    stiffness: Float = Motion.FAST_STIFFNESS,
): FiniteAnimationSpec<Float> = spring(dampingRatio = dampingRatio, stiffness = stiffness)

fun fadeTween(ms: Int = Motion.FADE_MS): TweenSpec<Float> = tween(ms, easing = androidx.compose.animation.core.LinearEasing)

/** Reduced-motion gate: spatial -> snap; use snap() when animations are off. */
fun <T> spatialSpec(reduceMotion: Boolean, spec: FiniteAnimationSpec<T>): AnimationSpec<T> =
    if (reduceMotion) snap() else spec

fun spatialSpring(reduceMotion: Boolean): AnimationSpec<Float> =
    if (reduceMotion) snap() else spatialSpring()

fun fastSpring(reduceMotion: Boolean): AnimationSpec<Float> =
    if (reduceMotion) snap() else fastSpring()

fun fadeSpec(reduceMotion: Boolean, ms: Int = Motion.FADE_MS): AnimationSpec<Float> =
    if (reduceMotion) snap() else fadeTween(ms)

/** Lerp helper. */
fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)

/** Drag progress, clamped 0..1. */
fun progressFromDrag(dragY: Float, dismissDistance: Float): Float =
    if (dismissDistance <= 0f) 0f else (dragY / dismissDistance).coerceIn(0f, 1f)

/** Upward rubber-band ~0.3x; never closes; downward is clamped to 1. */
fun rubberBandDrag(dragY: Float, dismissDistance: Float): Float = when {
    dragY <= 0f -> progressFromDrag(dragY, dismissDistance) * 0.3f // <=0, can't close upward
    else -> progressFromDrag(dragY, dismissDistance)
}

/** px/s -> progress units/s so springs continue finger motion. */
fun pxPerSecondToProgressPerSecond(pxPerSecond: Float, dismissDistance: Float): Float =
    if (dismissDistance <= 0f) 0f else pxPerSecond / dismissDistance

/** dp/s fling check. */
fun pxToDp(px: Float, density: Float): Float = if (density <= 0f) px else px / density

/** Release decision: progress > ~0.4 or downward fling > ~1000dp/s. */
fun shouldDismiss(
    progress: Float,
    velocityProgressPerSecond: Float,
    progressThreshold: Float = 0.4f,
    flingVelocityProgress: Float = 1.0f,
): Boolean = progress >= progressThreshold || velocityProgressPerSecond >= flingVelocityProgress

/** Convert a dp/s fling to progress/s; flingThresholdDp=1000dp/s. */
fun shouldDismissDp(
    progress: Float,
    velocityDpPerSecond: Float,
    dismissDistanceDp: Float,
    progressThreshold: Float = 0.4f,
    flingThresholdDp: Float = 1000f,
): Boolean {
    val vp = pxPerSecondToProgressPerSecond(velocityDpPerSecond, dismissDistanceDp)
    return progress >= progressThreshold || velocityDpPerSecond >= flingThresholdDp || vp >= 1.0f
}

/** Progress always ends at exactly 0 or 1. */
fun settledProgress(dismiss: Boolean, cancelled: Boolean = false): Float =
    if (cancelled) 0f else if (dismiss) 1f else 0f

/** Crossfade: old fades out first ~35%; new fades in last ~40-50%. */
fun crossfadeOut(progress: Float, end: Float = 0.35f): Float =
    if (end <= 0f) 1f - progress.coerceIn(0f, 1f) else (1f - progress / end).coerceIn(0f, 1f)

fun crossfadeIn(progress: Float, start: Float = 0.5f, end: Float = 0.9f): Float =
    if (end <= start) progress.coerceIn(0f, 1f) else ((progress - start) / (end - start)).coerceIn(0f, 1f)

/** Press scale ~0.96. */
fun pressScale(pressed: Boolean, reduceMotion: Boolean): Float =
    if (reduceMotion) 1f else if (pressed) 0.96f else 1f

/* ------------------------------------------------- single-progress derivations
 * One Animatable p per surface. Everything below is a pure derivation so taps,
 * drags and back all render from the same value. No allocations. */

/** Pill drag-up: `dragUpPx` is positive upward; p overshoots to 1.02. */
fun pillScrubProgress(dragUpPx: Float, distancePx: Float): Float =
    if (distancePx <= 0f) 0f else (dragUpPx / distancePx).coerceIn(0f, 1.02f)

/** Sheet drag-down: `dyPx` is positive downward; upward rubber-bands to 1.04. */
fun sheetScrubProgress(dyPx: Float, distancePx: Float): Float =
    if (distancePx <= 0f) 1f else (1f - dyPx / distancePx).coerceIn(0f, 1.04f)

/** Release a pill scrub: commit past 40% or an upward fling over ~800dp/s. */
fun shouldCommitPill(p: Float, velocityUpPxPerSec: Float): Boolean =
    p > 0.4f || velocityUpPxPerSec > 800f

/** Release a sheet scrub: close under 60% or a downward fling over ~1000dp/s. */
fun shouldCloseSheet(p: Float, velocityDownPxPerSec: Float): Boolean =
    p < 0.6f || velocityDownPxPerSec > 1000f

/** Release predictive back: commit past 35% or a swipe over ~900dp/s. */
fun shouldCommitBack(b: Float, velocityPxPerSec: Float): Boolean =
    b > 0.35f || velocityPxPerSec > 900f

/** Back scrub: held progress b -> surface progress p. */
fun backProgress(b: Float): Float = 1f - 0.55f * b.coerceIn(0f, 1f)

/** Back scrub: surface scale about its bottom centre. */
fun backScale(b: Float): Float = 1f - 0.06f * b.coerceIn(0f, 1f)

/** Back scrub: horizontal shift toward the swipe edge. */
fun backShiftX(b: Float, maxShiftPx: Float): Float = maxShiftPx * b.coerceIn(0f, 1f)

/** Back scrub: scrim multiplier. */
fun backScrim(b: Float): Float = 1f - 0.5f * b.coerceIn(0f, 1f)

/**
 * Shared predictive-dismiss shell for Dialog/AlertDialog/Popup content. The
 * handler must be composed inside the dialog window so it registers on that
 * window's dispatcher; this helper wraps the content and animates the scrub.
 */
@Composable
fun PredictiveBackDismiss(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val progress = remember { Animatable(0f) }
    var edge by remember { mutableFloatStateOf(1f) }
    PredictiveBackHandler { events ->
        try {
            events.collect { event ->
                progress.snapTo(event.progress.coerceIn(0f, 1f))
                edge = if (event.swipeEdge == 0) -1f else 1f
            }
            progress.animateTo(1f, spatialSpring(reduceMotion))
            onDismiss()
        } catch (e: kotlinx.coroutines.cancellation.CancellationException) {
            withContext(NonCancellable) {
                progress.animateTo(0f, spatialSpring(reduceMotion))
            }
            throw e
        }
    }
    Box(
        modifier.graphicsLayer {
            val b = progress.value
            scaleX = 1f - 0.06f * b
            scaleY = 1f - 0.06f * b
            alpha = 1f - 0.3f * b
            translationX = edge * 16.dp.toPx() * b
        },
    ) { content() }
}

/** Tab switcher grows from the pill: scale 0.14 -> 1. */
fun surfaceScale(p: Float): Float = lerp(0.14f, 1f, p)

/** Tab switcher: translate 36% of its height -> 0. */
fun surfaceTranslationY(p: Float, heightPx: Float): Float =
    (1f - p.coerceIn(0f, 1f)) * 0.36f * heightPx

/** Tab switcher opacity: clamp(p * 1.8). */
fun surfaceAlpha(p: Float): Float = (p * 1.8f).coerceIn(0f, 1f)

/** Page behind the carousel: 1 -> 0.96. */
fun pageBehindScale(p: Float): Float = lerp(1f, 0.96f, p)

/** Page behind the carousel: 1 -> 0.4. */
fun pageBehindAlpha(p: Float): Float = lerp(1f, 0.4f, p)

/** Sheet glass hands over to the pill over the last quarter of the collapse. */
fun sheetHandoverAlpha(p: Float): Float =
    if (p <= 0f) 0f else (p / 0.25f).coerceIn(0f, 1f)

/** Menu icon set fades in over p 0.55..0.9. */
fun menuIconAlpha(p: Float): Float = crossfadeIn(p, 0.55f, 0.9f)

/** Main icon set fades out over p 0.1..0.45. */
fun mainIconAlpha(p: Float): Float = 1f - ((p - 0.1f) / 0.35f).coerceIn(0f, 1f)

/** Search glyph circle ramps in over p 0.5..0.8. */
fun searchCircleAlpha(p: Float): Float = ((p - 0.5f) / 0.3f).coerceIn(0f, 1f)

/** Full pill at home ramps out over p 0.2..0.5. */
fun searchPillAlpha(p: Float): Float = 1f - ((p - 0.2f) / 0.3f).coerceIn(0f, 1f)

/** Menu chevron follows the same p (0 -> 180). */
fun chevronAngle(p: Float): Float = 180f * p.coerceIn(0f, 1f)

/** px/s -> progress units/s for spring initialVelocity. */
fun velocityToProgress(velocityPxPerSec: Float, distancePx: Float): Float =
    if (distancePx <= 0f) 0f else velocityPxPerSec / distancePx
