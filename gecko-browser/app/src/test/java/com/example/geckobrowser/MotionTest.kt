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
import com.example.geckobrowser.ui.pillScrubProgress
import com.example.geckobrowser.ui.sheetScrubProgress
import com.example.geckobrowser.ui.shouldCommitPill
import com.example.geckobrowser.ui.shouldCloseSheet
import com.example.geckobrowser.ui.shouldCommitBack
import com.example.geckobrowser.ui.backProgress
import com.example.geckobrowser.ui.backScale
import com.example.geckobrowser.ui.backShiftX
import com.example.geckobrowser.ui.backScrim
import com.example.geckobrowser.ui.surfaceScale
import com.example.geckobrowser.ui.surfaceTranslationY
import com.example.geckobrowser.ui.surfaceAlpha
import com.example.geckobrowser.ui.pageBehindScale
import com.example.geckobrowser.ui.pageBehindAlpha
import com.example.geckobrowser.ui.sheetHandoverAlpha
import com.example.geckobrowser.ui.menuIconAlpha
import com.example.geckobrowser.ui.mainIconAlpha
import com.example.geckobrowser.ui.searchCircleAlpha
import com.example.geckobrowser.ui.searchPillAlpha
import com.example.geckobrowser.ui.chevronAngle
import com.example.geckobrowser.ui.velocityToProgress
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

    @Test fun pillScrub() {
        assertEquals(0f, pillScrubProgress(0f, 260f), 0.0001f)
        assertEquals(0.5f, pillScrubProgress(130f, 260f), 0.0001f)
        assertEquals(1f, pillScrubProgress(260f, 260f), 0.0001f)
        assertEquals(1.02f, pillScrubProgress(999f, 260f), 0.0001f)
        assertEquals(0f, pillScrubProgress(-40f, 260f), 0.0001f)
        assertEquals(0f, pillScrubProgress(40f, 0f), 0.0001f)
    }

    @Test fun sheetScrub() {
        assertEquals(1f, sheetScrubProgress(0f, 240f), 0.0001f)
        assertEquals(0.5f, sheetScrubProgress(120f, 240f), 0.0001f)
        assertEquals(0f, sheetScrubProgress(999f, 240f), 0.0001f)
        assertEquals(1.04f, sheetScrubProgress(-40f, 240f), 0.0001f)
    }

    @Test fun releaseThresholds() {
        assertFalse(shouldCommitPill(0.2f, 0f))
        assertTrue(shouldCommitPill(0.6f, 0f))
        assertTrue(shouldCommitPill(0.2f, 900f))
        assertTrue(shouldCloseSheet(0.3f, 0f))
        assertFalse(shouldCloseSheet(0.7f, 0f))
        assertTrue(shouldCloseSheet(0.7f, 1200f))
        assertFalse(shouldCommitBack(0.2f, 0f))
        assertTrue(shouldCommitBack(0.4f, 0f))
        assertTrue(shouldCommitBack(0.2f, 950f))
    }

    @Test fun backDerivations() {
        assertEquals(1f, backProgress(0f), 0.0001f)
        assertEquals(0.45f, backProgress(1f), 0.0001f)
        assertEquals(1f, backScale(0f), 0.0001f)
        assertEquals(0.94f, backScale(1f), 0.0001f)
        assertEquals(16f, backShiftX(1f, 16f), 0.0001f)
        assertEquals(1f, backScrim(0f), 0.0001f)
        assertEquals(0.5f, backScrim(1f), 0.0001f)
    }

    @Test fun surfaceDerivations() {
        assertEquals(0.14f, surfaceScale(0f), 0.0001f)
        assertEquals(1f, surfaceScale(1f), 0.0001f)
        assertEquals(36f, surfaceTranslationY(0f, 100f), 0.0001f)
        assertEquals(0f, surfaceTranslationY(1f, 100f), 0.0001f)
        assertEquals(0f, surfaceAlpha(0f), 0.0001f)
        assertEquals(1f, surfaceAlpha(1f), 0.0001f)
        assertEquals(1f, pageBehindScale(0f), 0.0001f)
        assertEquals(0.96f, pageBehindScale(1f), 0.0001f)
        assertEquals(1f, pageBehindAlpha(0f), 0.0001f)
        assertEquals(0.4f, pageBehindAlpha(1f), 0.0001f)
        assertEquals(1f, sheetHandoverAlpha(0.25f), 0.0001f)
        assertEquals(0f, sheetHandoverAlpha(0f), 0.0001f)
    }

    @Test fun iconTrades() {
        assertEquals(0f, menuIconAlpha(0.5f), 0.0001f)
        assertEquals(1f, menuIconAlpha(0.9f), 0.0001f)
        assertEquals(1f, mainIconAlpha(0.1f), 0.0001f)
        assertEquals(0f, mainIconAlpha(0.45f), 0.0001f)
        assertEquals(0f, searchCircleAlpha(0.5f), 0.0001f)
        assertEquals(1f, searchCircleAlpha(0.8f), 0.0001f)
        assertEquals(1f, searchPillAlpha(0.2f), 0.0001f)
        assertEquals(0f, searchPillAlpha(0.5f), 0.0001f)
        assertEquals(0f, chevronAngle(0f), 0.0001f)
        assertEquals(180f, chevronAngle(1f), 0.0001f)
    }

    @Test fun velocityToProgressUnits() {
        assertEquals(3f, velocityToProgress(780f, 260f), 0.0001f)
        assertEquals(0f, velocityToProgress(780f, 0f), 0.0001f)
    }
}
