package com.example.geckobrowser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/* ---------------------------------------------------------------- frosting */

/** Serialises GPU readbacks so several live glass surfaces cannot overlap. */
private val readbackMutex = Mutex()

/**
 * GeckoView paints the page into a SurfaceView, outside the Compose layer tree,
 * so `Modifier.blur` cannot touch it. PixelCopy can: it reads back the page
 * surface itself, which is also why capturing the *window* looked black (the
 * SurfaceView is composited separately). Every capture here therefore goes
 * straight to the page surface; the window is only used for the home screen,
 * which Compose draws on top of it.
 */
internal fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** Reusable readback state for the live nav-pill frost. Owned by the caller. */
internal class FrostScratch {
    internal var surface: SurfaceView? = null
    internal var bitmap: Bitmap? = null

    internal fun release() {
        // A pending PixelCopy may still be writing into `bitmap`; recycling it
        // here can kill RenderThread. Dropping the reference is enough.
        bitmap = null
        surface = null
    }
}

/**
 * Frost for the search/menu panel ([rect] = the panel's window rect) or for the
 * whole tab-switcher background ([rect] = null). Returns null when there is no
 * trustworthy frame, so the caller keeps the plain tint instead of risking a
 * black surface. The readback is time-boxed; the blur runs after it.
 */
internal suspend fun captureFrost(
    window: Window,
    pageVisible: Boolean,
    rect: android.graphics.Rect? = null,
    maxEdge: Int = 220,
    radius: Int = 9,
): ImageBitmap? {
    val frame = withTimeoutOrNull(600) {
        val surface = findPageSurface(window.decorView)
        when {
            pageVisible && surface != null -> {
                val src = if (rect == null) {
                    android.graphics.Rect(0, 0, surface.width, surface.height)
                } else {
                    surfaceRect(rect, surface)
                }
                if (src.width() > 0 && src.height() > 0 &&
                    src.right <= surface.width && src.bottom <= surface.height
                ) captureSurface(surface, src) else null
            }
            !pageVisible -> {
                val full = captureWindow(window) ?: return@withTimeoutOrNull null
                if (rect == null) {
                    full
                } else {
                    val cropped = crop(full, rect)
                    full.recycle()
                    cropped
                }
            }
            else -> null
        }
    } ?: return null
    // A flat frame is either a blank page or a failed readback; both are better
    // served by the plain tint than by a solid rectangle.
    if (looksBlank(frame)) {
        frame.recycle()
        return null
    }
    val out = withContext(Dispatchers.Default) { frost(frame, maxEdge, radius) }
    frame.recycle()
    return out?.asImageBitmap()
}

private fun surfaceRect(rect: android.graphics.Rect, surface: SurfaceView): android.graphics.Rect {
    val loc = IntArray(2)
    surface.getLocationInWindow(loc)
    return android.graphics.Rect(
        rect.left - loc[0], rect.top - loc[1], rect.right - loc[0], rect.bottom - loc[1],
    )
}

private fun crop(source: Bitmap, rect: android.graphics.Rect): Bitmap? {
    val left = rect.left.coerceIn(0, source.width)
    val top = rect.top.coerceIn(0, source.height)
    val right = rect.right.coerceIn(0, source.width)
    val bottom = rect.bottom.coerceIn(0, source.height)
    if (right <= left || bottom <= top) return null
    return try {
        Bitmap.createBitmap(source, left, top, right - left, bottom - top)
    } catch (t: Throwable) {
        null
    }
}

/**
 * Live snapshot of exactly the pill's rect. The readback buffer is owned by
 * [scratch] and reused on every tick, so a 30fps refresh allocates only the
 * tiny blurred output bitmap (the old one becomes garbage immediately).
 */
internal suspend fun captureAreaFrost(
    window: Window,
    rect: Rect,
    scratch: FrostScratch,
    maxEdge: Int = 96,
    radius: Int = 4,
): ImageBitmap? {
    val frame = withTimeoutOrNull(80) {
        val surface = scratch.surface?.takeIf { it.isShown && it.width > 0 }
            ?: findPageSurface(window.decorView).also { scratch.surface = it }
            ?: return@withTimeoutOrNull null
        val winRect = android.graphics.Rect(
            rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt(),
        )
        val src = surfaceRect(winRect, surface)
        // 1:1 only: if the surface cannot supply the whole capsule, skip it.
        if (src.left < 0 || src.top < 0 || src.right > surface.width ||
            src.bottom > surface.height || src.width() < 8 || src.height() < 8
        ) return@withTimeoutOrNull null
        val old = scratch.bitmap
        val dest = if (old != null && !old.isRecycled &&
            old.width == src.width() && old.height == src.height()
        ) {
            old
        } else {
            // Never recycle `old`: a timed-out PixelCopy request may still be
            // writing into it. Replacing scratch.bitmap drops our reference;
            // PixelCopy owns its pending target until its callback fires.
            val created = try {
                Bitmap.createBitmap(src.width(), src.height(), Bitmap.Config.ARGB_8888)
            } catch (t: Throwable) {
                return@withTimeoutOrNull null
            }
            scratch.bitmap = created
            created
        }
        if (captureSurfaceInto(surface, src, dest)) dest else null
    } ?: return null
    // Reuse the buffer on blank frames too; only the blurred output is returned.
    if (looksBlank(frame)) return null
    val out = withContext(Dispatchers.Default) { frost(frame, maxEdge, radius) }
    return out?.asImageBitmap()
}

/** Like [captureSurface], but writes into a caller-owned buffer and never recycles it. */
private suspend fun captureSurfaceInto(
    view: SurfaceView,
    rect: android.graphics.Rect,
    dest: Bitmap,
): Boolean = readbackMutex.withLock {
    suspendCancellableCoroutine { cont ->
        val handler = Handler(Looper.getMainLooper())
        try {
            PixelCopy.request(view, rect, dest, { result ->
                if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
            }, handler)
        } catch (t: Throwable) {
            if (cont.isActive) cont.resume(false)
        }
    }
}

private fun findPageSurface(view: View): SurfaceView? {
    if (view is SurfaceView && view.isShown && view.width > 0 && view.height > 0) return view
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            findPageSurface(view.getChildAt(i))?.let { return it }
        }
    }
    return null
}

private suspend fun captureSurface(
    view: SurfaceView,
    srcRect: android.graphics.Rect?,
): Bitmap? {
    val rect = srcRect ?: android.graphics.Rect(0, 0, view.width, view.height)
    if (rect.width() <= 0 || rect.height() <= 0) return null
    val bitmap = try {
        Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
    } catch (t: Throwable) {
        return null
    }
    return suspendCancellableCoroutine<Bitmap?> { cont ->
        val handler = Handler(Looper.getMainLooper())
        try {
            PixelCopy.request(view, rect, bitmap, { result ->
                // The request owns `bitmap` until this callback fires. Never
                // recycle it here on a cancelled coroutine: RenderThread may
                // still be writing into it, and freeing it first aborts the
                // process ("cannot access an invalid/free'd bitmap").
                if (!cont.isActive) return@request
                if (result == PixelCopy.SUCCESS) {
                    cont.resume(bitmap)
                } else {
                    bitmap.recycle()
                    cont.resume(null)
                }
            }, handler)
        } catch (t: Throwable) {
            bitmap.recycle()
            cont.resume(null)
        }
        // A timeout cancels us while PixelCopy is pending; dropping the
        // reference is safe (the request keeps the pixels alive), recycling is
        // not.
    }
}

private suspend fun captureWindow(window: Window): Bitmap? {
    val decor = window.decorView
    val width = decor.width
    val height = decor.height
    if (width <= 0 || height <= 0) return null
    val bitmap = try {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    } catch (t: Throwable) {
        return null
    }
    return suspendCancellableCoroutine<Bitmap?> { cont ->
        val handler = Handler(Looper.getMainLooper())
        try {
            PixelCopy.request(window, bitmap, { result ->
                // Same rule as captureSurface: PixelCopy may still be writing
                // into `bitmap` when the coroutine is cancelled by the timeout,
                // so let the request finish and the GC reclaim it.
                if (!cont.isActive) return@request
                if (result == PixelCopy.SUCCESS && !looksBlank(bitmap)) {
                    cont.resume(bitmap)
                } else {
                    bitmap.recycle()
                    cont.resume(null)
                }
            }, handler)
        } catch (t: Throwable) {
            bitmap.recycle()
            cont.resume(null)
        }
    }
}

/** Downscale + box-blur pass, all on a tiny bitmap so the cost stays ~10ms. */
private fun frost(source: Bitmap, maxEdge: Int, radius: Int): Bitmap? {
    val scale = maxEdge.toFloat() / maxOf(source.width, source.height)
    val w = maxOf(2, (source.width * scale).toInt())
    val h = maxOf(2, (source.height * scale).toInt())
    val small = if (scale < 1f) {
        try {
            Bitmap.createScaledBitmap(source, w, h, true)
        } catch (t: Throwable) {
            return null
        } ?: return null
    } else {
        source
    }
    val pixels = IntArray(small.width * small.height)
    small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
    boxBlur(pixels, small.width, small.height, radius, passes = 3)
    val out = try {
        Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888)
    } catch (t: Throwable) {
        null
    } ?: return null
    out.setPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
    if (small !== source) small.recycle()
    return out
}

/**
 * One-shot CPU blur of a captured page thumbnail, used as the tab-preview
 * backdrop. Unlike a PixelCopy frost it is ready immediately, so the sharp page
 * can never show through while the tab card shrinks into place.
 */
internal suspend fun blurPageBitmap(
    source: Bitmap,
    maxEdge: Int = 180,
    radius: Int = 8,
): ImageBitmap? = withContext(Dispatchers.Default) {
    // A hardware or recycled bitmap can refuse getPixels; the caller then
    // simply keeps the plain tint.
    runCatching { frost(source, maxEdge, radius) }.getOrNull()?.asImageBitmap()
}

/**
 * Some devices hand back an all-black frame for SurfaceView content. Rejecting
 * a flat capture keeps the fallback instead of painting a black rectangle.
 */
private fun looksBlank(bitmap: Bitmap): Boolean {
    val stepX = maxOf(1, bitmap.width / 12)
    val stepY = maxOf(1, bitmap.height / 12)
    var min = 255
    var max = 0
    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val p = bitmap.getPixel(x, y)
            val lum = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 +
                (p and 0xFF) * 29) shr 8
            if (lum < min) min = lum
            if (lum > max) max = lum
            x += stepX
        }
        y += stepY
    }
    return max - min < 10
}

private fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int, passes: Int) {
    val scratch = IntArray(pixels.size)
    repeat(passes) {
        blurPass(pixels, scratch, width, height, radius, horizontal = true)
        blurPass(scratch, pixels, width, height, radius, horizontal = false)
    }
}

private fun blurPass(
    src: IntArray,
    dst: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val span = radius * 2 + 1
    if (horizontal) {
        for (y in 0 until height) {
            val row = y * width
            var r = 0
            var g = 0
            var b = 0
            for (i in -radius..radius) {
                val p = src[row + i.coerceIn(0, width - 1)]
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
            }
            for (x in 0 until width) {
                dst[row + x] = (0xFF shl 24) or ((r / span) shl 16) or
                    ((g / span) shl 8) or (b / span)
                val out = src[row + (x - radius).coerceIn(0, width - 1)]
                val inn = src[row + (x + radius + 1).coerceIn(0, width - 1)]
                r += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    } else {
        for (x in 0 until width) {
            var r = 0
            var g = 0
            var b = 0
            for (i in -radius..radius) {
                val p = src[i.coerceIn(0, height - 1) * width + x]
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
            }
            for (y in 0 until height) {
                dst[y * width + x] = (0xFF shl 24) or ((r / span) shl 16) or
                    ((g / span) shl 8) or (b / span)
                val out = src[(y - radius).coerceIn(0, height - 1) * width + x]
                val inn = src[(y + radius + 1).coerceIn(0, height - 1) * width + x]
                r += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }
}
