package com.example.geckobrowser.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.caverock.androidsvg.SVG

/**
 * Renders one of Zen's bundled MPL-2.0 selectable SVG icons.
 * `name` is the exact SVG filename (e.g. `folder.svg`); assets live at
 * `assets/zen-icons/selectable/<name>`. Falls back to [fallback] if it can't
 * parse/render. Unknown `fill` values are sanitized at bundle time; black
 * output is tinted so horiZen colours are unchanged.
 */
@Composable
fun ZenIcon(
    name: String,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val px = size.value.toInt().coerceAtLeast(1) * 2 // render 2x, scale down
    val bitmapState = produceState<ImageBitmap?>(null, name, px, tint) {
        value = runCatching {
            val svg = SVG.getFromAsset(context.assets, "zen-icons/selectable/$name")
            svg.setDocumentWidth(px.toFloat())
            svg.setDocumentHeight(px.toFloat())
            val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            svg.renderToCanvas(Canvas(out), RectF(0f, 0f, px.toFloat(), px.toFloat()))
            out.asImageBitmap()
        }.getOrNull()
    }
    val bitmap = bitmapState.value
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = modifier.size(size),
            colorFilter = ColorFilter.tint(tint),
        )
    } else {
        Box(modifier.size(size)) { fallback() }
    }
}
