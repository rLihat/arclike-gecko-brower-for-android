package com.example.geckobrowser

import androidx.compose.animation.core.snap
import com.example.geckobrowser.ui.crossfadeIn
import com.example.geckobrowser.ui.crossfadeOut
import com.example.geckobrowser.ui.pxPerSecondToProgressPerSecond
import com.example.geckobrowser.ui.progressFromDrag
import com.example.geckobrowser.ui.pxToDp
import com.example.geckobrowser.ui.rubberBandDrag
import com.example.geckobrowser.ui.settledProgress
import com.example.geckobrowser.ui.shouldDismiss
import com.example.geckobrowser.ui.spatialSpring
import com.example.geckobrowser.ui.fastSpring
import com.example.geckobrowser.ui.fadeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    @Test fun progressMapping() {
        assertEquals(0f, progressFromDrag(0f, 300f), 0.0001f)
        assertEquals(0.5f, progressFromDrag(150f, 300f), 0.0001f)
        assertEquals(1f, progressFromDrag(999f, 300f), 0.0001f)
        assertEquals(0f, progressFromDrag(-50f, 300f), 0.0001f)
    }
    @Test fun upwardRubberBand() {
        assertTrue(rubberBandDrag(-90f, 300f) > -0.001f) // can't close upward
        assertEquals(progressFromDrag(150f, 300f), rubberBandDrag(150f, 300f), 0.0001f)
    }
    @Test fun releaseDecision() {
        assertTrue(shouldDismiss(0.45f, 0f))
        assertTrue(shouldDismiss(0.1f, 1.5f))
        assertFalse(shouldDismiss(0.1f, 0f))
    }
    @Test fun velocityConversion() {
        assertEquals(2f, pxPerSecondToProgressPerSecond(600f, 300f), 0.0001f)
        assertEquals(1000f, pxToDp(2000f, 2f), 0.0001f)
    }
    @Test fun endsAtExactlyZeroOrOne() {
        assertEquals(1f, settledProgress(dismiss = true), 0f)
        assertEquals(0f, settledProgress(dismiss = false), 0f)
        assertEquals(0f, settledProgress(dismiss = true, cancelled = true), 0f)
    }
    @Test fun crossfade() {
        assertEquals(1f, crossfadeOut(0f), 0.0001f); assertEquals(0f, crossfadeOut(1f), 0.0001f)
        assertEquals(0f, crossfadeIn(0f), 0.0001f); assertEquals(1f, crossfadeIn(1f), 0.0001f)
    }
    @Test fun reduceMotionSnap() {
        // spatial uses spring normally; snap when reduced
        assertTrue(spatialSpring(reduceMotion = true) is androidx.compose.animation.core.SnapSpec)
        assertTrue(fastSpring(reduceMotion = true) is androidx.compose.animation.core.SnapSpec)
        assertTrue(fadeSpec(reduceMotion = true) is androidx.compose.animation.core.SnapSpec)
        assertEquals(snap<Float>(), spatialSpring(reduceMotion = true))
    }
}
