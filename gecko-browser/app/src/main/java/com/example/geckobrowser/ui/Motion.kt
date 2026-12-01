package com.example.geckobrowser.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * horiZen motion tokens. Behaviour/visuals unchanged; only motion changes.
 * Spatial motion uses springs, not tween(); alpha/colour uses a short fade.
 */
object Motion {
    /** damping ~0.8, stiffness ~380 for spatial motion. */
    const val SPATIAL_DAMPING: Float = 0.8f
    const val SPATIAL_STIFFNESS: Float = 380f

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
