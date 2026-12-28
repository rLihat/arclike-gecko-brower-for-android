package com.example.geckobrowser.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.geckobrowser.BackTarget
import com.example.geckobrowser.BrowserViewModel
import com.example.geckobrowser.PromptKind
import com.example.geckobrowser.BrowserPromptState
import com.example.geckobrowser.ChoiceOption
import com.example.geckobrowser.ContextMenuState
import com.example.geckobrowser.NavNotice
import com.example.geckobrowser.Overlay
import com.example.geckobrowser.PrivateTabNotifier
import com.example.geckobrowser.PendingDownload
import com.example.geckobrowser.PermissionPromptState
import com.example.geckobrowser.PopupNotice
import com.example.geckobrowser.TabInfo
import com.example.geckobrowser.downKindLabel
import com.example.geckobrowser.formatBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.snapshotFlow
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import kotlin.math.abs


@Composable
fun BrowserApp(
    vm: BrowserViewModel,
    onPickAddon: () -> Unit,
    onExit: () -> Unit,
    sheetProgress: Animatable<Float, AnimationVector1D>,
    tabsProgress: Animatable<Float, AnimationVector1D>? = null,
    backScrub: Animatable<Float, AnimationVector1D>? = null,
    backPop: Animatable<Float, AnimationVector1D>? = null,
    backTarget: BackTarget? = null,
) {
    val liveHost = BrowserViewModel.hostOf(vm.activeTab?.url.orEmpty())
    val liveAccent = if (liveHost.isNotBlank()) faviconAccent(liveHost) else null
    ArcTheme(vm.darkMode, vm.accentKey, liveAccent, vm.oledMode) {
        // Frosted mode: cards/chips return to translucent glass like before.
        // Frost off: keep the solid, slightly opaque surfaces from the last fix.
        val baseColors = LocalArc.current
        val adaptedColors = if (vm.frostedGlass && baseColors.dark) {
            if (baseColors.oled) {
                baseColors.copy(
                    navSoft = Color(0x59000000),
                    menuCard = Color(0x00000000),
                    chip = Color(0x00000000),
                    chipStrong = Color(0x14000000),
                    sheetSoft = Color(0x80000000),
                    sheetFrost = Color(0x80000000),
                    navFrost = Color(0x66000000),
                )
            } else {
                baseColors.copy(
                    navSoft = Color(0x59222729),
                    menuCard = Color(0x00222729),
                    chip = Color(0x00222729),
                    chipStrong = Color(0x1A222729),
                    sheetSoft = Color(0x99222729),
                    sheetFrost = Color(0x99222729),
                    navFrost = Color(0x80222729),
                )
            }
        } else baseColors
        CompositionLocalProvider(
            LocalFrost provides vm.frostedGlass,
            LocalNewGlass provides (!vm.glassV1 && vm.frostedGlass),
            LocalArc provides adaptedColors,
        ) {
        val systemDark = isSystemInDarkTheme()
        LaunchedEffect(systemDark) { vm.updateSystemDark(systemDark) }
        val c = LocalArc.current
        val frostOn = LocalFrost.current
        val overlay = vm.overlay
        val tab = vm.activeTab
        val reduceMotion = rememberReduceMotion()
        val haptics = LocalHapticFeedback.current
        val appContext = LocalContext.current
        LaunchedEffect(vm.privateTabCount) {
            PrivateTabNotifier.sync(appContext, vm.privateTabCount)
        }
        // The tab carousel and Settings sit on a blurred copy of the current
        // page. One capture when they open is enough; held through the close.
        var pageFrost by remember { mutableStateOf<ImageBitmap?>(null) }

        // Pinch-in hides the chrome; it only applies on a live page at 100%
        // zoom with nothing layered over it. Leaving that state brings it back.
        val immersive = vm.immersiveMode
        var immBanner by remember { mutableStateOf(false) }
        val canImmersive = overlay == Overlay.None && tab != null && !tab.isHome &&
            vm.zoom == 100 && vm.pendingDownload == null
        LaunchedEffect(canImmersive) {
            if (!canImmersive && vm.immersiveMode) vm.toggleImmersive()
        }
        LaunchedEffect(immersive) {
            if (immersive) immBanner = true
            else immBanner = false
        }

        LaunchedEffect(vm.addonPickerRequest.value) {
            if (vm.addonPickerRequest.value) {
                vm.consumeAddonPickerRequest()
                onPickAddon()
            }
        }

        // A fresh page load dips the page to 92% and eases it back, matching the
        // mockup's page-load zoom. Back/forward and sheet opens don't bump these.
        val pageScale = remember { Animatable(1f) }
        LaunchedEffect(vm.loadZoomStart) {
            if (vm.loadZoomStart > 0) {
                pageScale.snapTo(if (reduceMotion) 1f else 0.92f)
            }
        }
        LaunchedEffect(vm.loadZoomEnd) {
            if (vm.loadZoomEnd > 0) {
                pageScale.animateTo(1f, spatialSpring(reduceMotion))
            }
        }

        // Tab switcher and the page behind it share ONE progress: 0 = page,
        // 1 = carousel. Opening springs 0 -> 1, closing 1 -> 0 (interruptible);
        // reduced motion snaps to the same targets.
        var tabsVisible by remember { mutableStateOf(false) }
        val tabsAnim = tabsProgress ?: remember { Animatable(0f) }
        // Preview-area bounds per tab, so the page snapshot can spring from
        // full screen into its card (and back out of the picked one).
        val cardBounds = remember { androidx.compose.runtime.mutableStateMapOf<Long, Rect>() }
        // While a card is pulled down, the hero grows out of THAT card instead
        // of the active tab's.
        var heroOverride by remember { mutableStateOf<Long?>(null) }
        val tabPullScope = rememberCoroutineScope()
        // CPU-blurred page thumbnail behind the stack: always ready, so no
        // sharp frame can show through while the hero shrinks.
        val stackThumb = vm.activeTab?.thumbnail
        var stackBackdrop by remember { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(stackThumb, tabsVisible, vm.tabsScrubbing) {
            val on = tabsVisible || vm.tabsScrubbing
            if (on && stackThumb != null) {
                stackBackdrop = blurPageBitmap(stackThumb)
            } else if (!on) {
                stackBackdrop = null
            }
        }
        LaunchedEffect(overlay) {
            if (overlay == Overlay.Tabs) {
                tabsVisible = true
                // A hand-scrub has now been adopted by the overlay.
                vm.tabsScrubbing = false
                // Carry the finger's release velocity into the opening spring.
                val release = vm.tabReleaseVelocity
                vm.tabReleaseVelocity = 0f
                tabsAnim.animateTo(1f, spatialSpring(reduceMotion), initialVelocity = release)
            } else if (tabsVisible) {
                tabsAnim.animateTo(0f, spatialSpring(reduceMotion))
                tabsVisible = false
                vm.tabsScrubbing = false
                heroOverride = null
            }
        }

        // The tab stack and Settings sit on a blurred copy of the page. One
        // capture when they open is enough; it is held until the tab stack has
        // fully settled closed (not a fixed timer) so the backdrop never turns
        // sharp mid-spring. A hand-scrub counts as open.
        LaunchedEffect(overlay, tabsVisible, vm.tabsScrubbing) {
            val tabsOn = overlay == Overlay.Tabs || tabsVisible || vm.tabsScrubbing
            val wantsFrost = tabsOn || overlay == Overlay.Settings ||
                overlay == Overlay.Translate
            val pageLive = vm.activeTab?.let { !it.isHome && it.url.isNotBlank() } == true
            if (frostOn && wantsFrost && pageLive) {
                if (pageFrost == null) {
                    val window = appContext.findActivity()?.window
                    if (window != null) {
                        pageFrost = captureFrost(window, true, maxEdge = 360, radius = 6)
                    }
                }
            } else if (!tabsOn) {
                delay(420)
                pageFrost = null
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(c.siteBg)
        ) {
            // FLIP-style transition: the page recedes into the carousel card and
            // grows back out of it when a tab is picked.
            // Swiping the plus swaps tabs: the incoming page slides in from the
            // swiped direction and fades up, mirroring the mockup. The start
            // offset is baked into a keyed Animatable so the first frame of the
            // new page is already off to the side (no flash at rest).
            val slideDistance = with(LocalDensity.current) { 64.dp.toPx() }
            val tabSwitch = vm.tabSwitch
            val pageSlide = remember(tabSwitch) {
                Animatable(tabSwitch?.let { it.dir * slideDistance } ?: 0f)
            }
            LaunchedEffect(tabSwitch) {
                if (tabSwitch == null) return@LaunchedEffect
                if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                pageSlide.animateTo(0f, spatialSpring(reduceMotion))
                vm.consumeTabSwitch()
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val behind = tabsAnim.value
                        scaleX = pageBehindScale(behind) * pageScale.value
                        scaleY = pageBehindScale(behind) * pageScale.value
                        alpha = pageBehindAlpha(behind) *
                            (1f - 0.9f * (abs(pageSlide.value) / slideDistance).coerceIn(0f, 1f))
                        translationX = pageSlide.value
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                        clip = behind > 0.001f
                        shape = RoundedCornerShape(30.dp)
                    }
            ) {
                WebHost(
                    session = vm.activeSession,
                    background = c.siteBg,
                    zoom = vm.zoom / 100f,
                    pinchEnabled = canImmersive,
                    onPinchIn = {
                        vm.toggleImmersive()
                        if (vm.hapticFeedback) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onTap = { x, y -> vm.recordPageTap(x, y) },
                    onViewReady = { vm.onGeckoViewReady(it) },
                    onRefresh = { vm.reload() },
                    onPullProgress = { vm.pullRefresh = it },
                    onPullHaptic = {
                        if (vm.hapticFeedback) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                )
                if (tab == null || tab.isHome) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .drawBehind {
                                drawRect(
                                    Brush.radialGradient(
                                        colors = listOf(c.pageTop, c.pageBottom),
                                        center = androidx.compose.ui.geometry.Offset(size.width * 0.2f, -size.height * 0.1f),
                                        radius = size.height * 1.25f,
                                    )
                                )
                            }
                    ) {
                        HomeScreen(
                            onSearch = { vm.openNewTabSearch() },
                            onOpen = { url -> vm.submit(url) },
                        )
                    }
                }
            }

            // The carousel grows out of the page when opened and flies back into
            // the pill's footprint on close. Scale/translate/alpha all read the
            // shared tabsProgress inside graphicsLayer (no per-frame recompose).
            // `tabsScrubbing` mounts it while a swipe-up is still in flight.
            if (tabsVisible || vm.tabsScrubbing) {
                // Blurred page behind the stack, fading with the same p.
                val backdrop = stackBackdrop
                if (backdrop != null) {
                    Image(
                        bitmap = backdrop,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = tabsAnim.value.coerceIn(0f, 1f) },
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = 0.28f * tabsAnim.value.coerceIn(0f, 1f) }
                            .background(Color.Black),
                    )
                }
                // The stack itself only fades; the hero below does the growing
                // and shrinking, so nothing flies out of the pill.
                TabSwitcher(
                    vm = vm,
                    frost = pageFrost,
                    onCardBounds = { id, rect -> cardBounds[id] = rect },
                    onCardPull = { id, value ->
                        heroOverride = id
                        tabPullScope.launch {
                            tabsAnim.snapTo((1f - value).coerceIn(0f, 1f))
                        }
                    },
                    onCardPullCancel = {
                        tabPullScope.launch {
                            tabsAnim.animateTo(1f, spatialSpring(reduceMotion))
                            heroOverride = null
                        }
                    },
                    modifier = Modifier.graphicsLayer {
                        alpha = surfaceAlpha(tabsAnim.value)
                    },
                )

                // Hero: the page snapshot springs from full screen into its
                // card preview (and back out of the picked tab on close).
                // Non-active tabs keep their captured thumbnails.
                val heroTabId = heroOverride ?: vm.activeId
                val heroThumb = vm.tabs.firstOrNull { it.id == heroTabId }?.thumbnail
                val heroImage = remember(heroThumb) { heroThumb?.asImageBitmap() }
                if (heroImage != null) {
                    Image(
                        bitmap = heroImage,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = tabsAnim.value.coerceIn(0f, 1f)
                                val end = cardBounds[heroTabId]
                                if (end == null || end.width <= 0f || end.height <= 0f) {
                                    // Before the cards report bounds, stay as the
                                    // full page (no pop); once settled, step aside.
                                    alpha = if (p >= 0.999f) 0f else 1f
                                    return@graphicsLayer
                                }
                                // Cover the target so the landing matches the
                                // card's ContentScale.Crop preview.
                                val cover = maxOf(
                                    end.width / size.width,
                                    end.height / size.height,
                                )
                                val s = 1f + (cover - 1f) * p
                                scaleX = s
                                scaleY = s
                                transformOrigin = TransformOrigin(0f, 0f)
                                translationX = p * (end.center.x - size.width * cover / 2f)
                                translationY = p * (end.center.y - size.height * cover / 2f)
                                // Once settled the card's own preview takes
                                // over, so scrolls don't drag a ghost with them.
                                alpha = if (p >= 0.999f) 0f else 1f
                                clip = true
                                shape = RoundedCornerShape(20.dp * p)
                            },
                    )
                }
            }

            val immAppear = remember { Animatable(0f) }
            LaunchedEffect(immBanner) {
                if (immBanner) {
                    immAppear.snapTo(0f)
                    immAppear.animateTo(1f, spatialSpring(reduceMotion))
                    delay(1800)
                    immAppear.animateTo(0f, spatialSpring(reduceMotion))
                    immBanner = false
                } else {
                    immAppear.animateTo(0f, spatialSpring(reduceMotion))
                }
            }
            if (immAppear.value > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp)
                        .fillMaxWidth(0.7f)
                        .height(58.dp)
                        .graphicsLayer {
                            alpha = immAppear.value
                            val s = 0.96f + 0.04f * immAppear.value
                            scaleX = s
                            scaleY = s
                            translationY = (1f - immAppear.value) * 14.dp.toPx()
                        }
                        .clip(RoundedCornerShape(29.dp))
                        .background(c.navSoft)
                        .then(rememberGlass(c.navSurface, fps = 15))
                        .border(1.dp, c.stroke, RoundedCornerShape(29.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(26.dp).clip(RoundedCornerShape(9.dp)).background(c.chip),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(Ico.expand, c.accent, size = 15.dp, strokeWidth = 2f)
                        }
                        Spacer(Modifier.width(11.dp))
                        Column {
                            Text("Immersive mode", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Pinch in again to bring the pill back", color = c.muted, fontSize = 11.5.sp)
                        }
                    }
                }
            }

            if (!vm.fullscreen) {
                // Sub-pages paint their own settingsBg roots; make them fully
                // transparent while the frost is up. The single tint lives in
                // SettingsScreen, so the page blur is not tinted twice.
                val chromeColors = if ((overlay == Overlay.Settings ||
                    overlay == Overlay.Translate) && pageFrost != null
                ) {
                    c.copy(settingsBg = Color.Transparent)
                } else {
                    c
                }
                // Chrome stays in the Activity. The Dialog-hosted cross-window
                // blur layer was unstable on device (crashes), so GeckoView
                // surfaces use the proven snapshot/tint path again.
                CompositionLocalProvider(LocalArc provides chromeColors) {
                    ChromeOverlay(
                        vm = vm,
                        immersive = immersive,
                        pageFrost = pageFrost,
                        sheetProgress = sheetProgress,
                        tabsProgress = tabsAnim,
                        backScrub = backScrub,
                        backPop = backPop,
                        backTarget = backTarget,
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 18.dp),
                ) {
                    UpdateBanner(vm)
                }
            }
        }
        if (vm.exitConfirm) {
            val exitScrubbing = backTarget is BackTarget.ExitConfirm
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth(0.78f)
                        .graphicsLayer {
                            val b = if (exitScrubbing) abs(backScrub?.value ?: 0f) else 0f
                            scaleX = 1f - 0.05f * b
                            scaleY = 1f - 0.05f * b
                            alpha = 1f - 0.25f * b
                        }
                        .clip(RoundedCornerShape(18.dp))
                        .background(c.surface)
                        .then(rememberGlass(c.navSurface, fps = 15))
                        .padding(18.dp),
                ) {
                    Text("Close private tabs?", color = c.text, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Private tabs are open. Close them before exiting, or keep them restored as private.",
                        color = c.muted, fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Text("Keep", color = c.text, fontSize = 13.sp,
                            modifier = Modifier.clickable { vm.cancelExit() })
                        Spacer(Modifier.width(16.dp))
                        Text("Close & exit", color = Color(0xFFE0453C), fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable {
                                vm.confirmExitClosePrivate()
                                onExit()
                            })
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun WebHost(
    session: GeckoSession?,
    background: Color,
    zoom: Float,
    pinchEnabled: Boolean,
    onPinchIn: () -> Unit,
    onTap: (Float, Float) -> Unit,
    onViewReady: (GeckoView) -> Unit,
    onRefresh: () -> Unit,
    onPullProgress: (Float) -> Unit = {},
    onPullHaptic: () -> Unit = {},
) {
    // The factory lambda only runs once, so read live values through state.
    val zoomState = rememberUpdatedState(zoom)
    val tapState = rememberUpdatedState(onTap)
    val pinchEnabledState = rememberUpdatedState(pinchEnabled)
    val pinchState = rememberUpdatedState(onPinchIn)
    val readyState = rememberUpdatedState(onViewReady)
    val refreshState = rememberUpdatedState(onRefresh)
    val pullProgressState = rememberUpdatedState(onPullProgress)
    val pullHapticState = rememberUpdatedState(onPullHaptic)

    // Live "page scrolled to the very top" from Gecko, NOT the screen edge.
    // Separate compositor slot so it doesn't clobber session.scrollDelegate.
    val atTop = remember { mutableStateOf(true) }
    // Last time the page actually scrolled; a pull can only start from rest,
    // never by hijacking a downward scroll that is already in flight.
    val lastScrollAt = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    DisposableEffect(session) {
        atTop.value = true
        val s = session
        if (s == null) {
            onDispose { }
        } else {
            val previous = s.compositorScrollDelegate
            val tracker = object : GeckoSession.CompositorScrollDelegate {
                override fun onScrollChanged(
                    session: GeckoSession,
                    update: GeckoSession.ScrollPositionUpdate,
                ) {
                    atTop.value = update.scrollY <= 0f
                    lastScrollAt.set(SystemClock.uptimeMillis())
                    previous?.onScrollChanged(session, update)
                }
            }
            s.compositorScrollDelegate = tracker
            onDispose {
                if (s.compositorScrollDelegate === tracker) s.compositorScrollDelegate = previous
                atTop.value = true
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            val density = ctx.resources.displayMetrics.density.coerceAtLeast(0.1f)
            var lastWheelAt = 0L
            // Two-finger pinch-in mirrors the mockup: the fingers must start
            // 90dp apart, the span has to fall under 0.82x, and the detector
            // fires at most once per gesture. Pinching out does nothing.
            val pinchListener = object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                private var startSpan = 0f
                private var consumed = false
                private var crossed = false
                private var lastPanAt = 0L

                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    consumed = false
                    crossed = false
                    startSpan = if (pinchEnabledState.value) detector.currentSpan else 0f
                    return startSpan >= 90f * density
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (consumed || startSpan <= 0f) return false
                    // Only record that the threshold was crossed. Firing here would
                    // hide the chrome while the page is still being panned by this
                    // same gesture; wait until the fingers settle in onScaleEnd.
                    if (detector.currentSpan < startSpan * 0.82f) crossed = true
                    return false
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    if (crossed && !consumed && startSpan > 0f && pinchEnabledState.value &&
                        SystemClock.uptimeMillis() - lastPanAt >= 250L
                    ) {
                        consumed = true
                        pinchState.value()
                    }
                }

                fun notePan() { lastPanAt = SystemClock.uptimeMillis() }
            }
            val scaleDetector = ScaleGestureDetector(ctx, pinchListener)
            GeckoView(ctx).apply {
                readyState.value(this)
                setBackgroundColor(background.toArgb())
                session?.let { setSession(it) }
                var pullStartX = -1f
                var pullStartY = -1f
                var pullStartedAtTop = false
                var pullDx = 0f
                var pullDy = 0f
                var pullBucket = 0
                setOnTouchListener { view, event ->
                    scaleDetector.onTouchEvent(event)
                    // A one-finger pan means the page is still moving; don't let a
                    // pinch that ends right after it hide the chrome.
                    if (event.actionMasked == MotionEvent.ACTION_MOVE &&
                        event.pointerCount == 1
                    ) {
                        pinchListener.notePan()
                    }
                    val density = view.resources.displayMetrics.density.coerceAtLeast(0.1f)
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        val width = view.width.toFloat().coerceAtLeast(1f)
                        val z = zoomState.value.coerceAtLeast(0.2f)
                        // Undo the top-center zoom, then convert px to dp for Compose.
                        val x = ((event.x - width / 2f) / z + width / 2f) / density
                        val y = (event.y / z) / density
                        tapState.value(x, y)
                    }
                    // Pull-to-refresh: only when the PAGE is at scroll top and
                    // the user makes a mostly-vertical downward swipe. NOT
                    // restricted to the top screen edge (common browser UX).
                    val pullThreshold = 110f * density
                    val singleFinger = event.pointerCount == 1
                    when {
                        event.actionMasked == MotionEvent.ACTION_DOWN && singleFinger -> {
                            pullStartX = event.x
                            pullStartY = event.y
                            // Only from the top and only when the page is at
                            // rest - an in-flight downward scroll must not turn
                            // into a refresh.
                            pullStartedAtTop = atTop.value &&
                                SystemClock.uptimeMillis() - lastScrollAt.get() > 250L
                            pullDx = 0f; pullDy = 0f
                            pullBucket = 0
                            pullProgressState.value(0f)
                        }
                        event.actionMasked == MotionEvent.ACTION_POINTER_DOWN -> {
                            pullStartY = -1f; pullStartedAtTop = false; pullDx = 0f; pullDy = 0f
                            pullBucket = 0
                            pullProgressState.value(0f)
                        }
                        event.actionMasked == MotionEvent.ACTION_MOVE && pullStartY >= 0f && singleFinger -> {
                            pullDx = event.x - pullStartX
                            pullDy = event.y - pullStartY
                            // The page left the top mid-gesture: this is a real
                            // scroll, not a pull.
                            if (!atTop.value) {
                                pullStartY = -1f
                                pullStartedAtTop = false
                                pullDx = 0f; pullDy = 0f
                                pullBucket = 0
                                pullProgressState.value(0f)
                            }
                            val vertical = pullDy > 0f &&
                                pullDy > kotlin.math.abs(pullDx) * 1.5f
                            // Damped: the pull, the icon turn and the haptic
                            // cadence all stretch over a longer travel instead
                            // of snapping through the 110dp threshold.
                            val progress = if (pullStartedAtTop && atTop.value && vertical) {
                                (pullDy * 0.65f / pullThreshold).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            pullProgressState.value(progress)
                            // Same stepped feedback as drag-to-cancel downloads,
                            // but six steps so consecutive ticks are further
                            // apart (and feel longer).
                            val bucket = (progress * 6f).toInt().coerceIn(0, 6)
                            if (bucket > pullBucket) pullHapticState.value()
                            pullBucket = bucket
                        }
                        event.actionMasked == MotionEvent.ACTION_UP && singleFinger -> {
                            val shouldRefresh = pullStartY >= 0f &&
                                pullStartedAtTop && atTop.value &&
                                pullDy * 0.65f > pullThreshold &&
                                pullDy > kotlin.math.abs(pullDx) * 1.5f
                            if (shouldRefresh) refreshState.value()
                            pullStartY = -1f; pullStartedAtTop = false; pullDx = 0f; pullDy = 0f
                            pullBucket = 0
                            pullProgressState.value(0f)
                        }
                        event.actionMasked == MotionEvent.ACTION_CANCEL -> {
                            pullStartY = -1f; pullStartedAtTop = false; pullDx = 0f; pullDy = 0f
                            pullBucket = 0
                            pullProgressState.value(0f)
                        }
                    }
                    false
                }
                // Trackpads deliver a pinch as ctrl+scroll; only the inward
                // direction (positive VSCROLL) toggles, debounced like the wheel.
                setOnGenericMotionListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_SCROLL &&
                        (event.metaState and android.view.KeyEvent.META_CTRL_ON) != 0 &&
                        event.getAxisValue(MotionEvent.AXIS_VSCROLL) > 0f &&
                        pinchEnabledState.value
                    ) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastWheelAt >= 900) {
                            lastWheelAt = now
                            pinchState.value()
                        }
                    }
                    false
                }
            }
        },
        update = { view ->
            if (session != null && view.session !== session) {
                view.setSession(session)
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                transformOrigin = TransformOrigin(0.5f, 0f)
            },
    )
}

/* --------------------------------------------------------------- chrome */

private val sheetOverlays = setOf(
    Overlay.Search, Overlay.Menu, Overlay.Settings, Overlay.SiteSettings, Overlay.Account,
    Overlay.Downloads, Overlay.Extensions, Overlay.ExtensionDetails, Overlay.ExtensionPopup, Overlay.History,
    Overlay.Translate, Overlay.Passwords, Overlay.About, Overlay.ExtensionMenu, Overlay.ReleaseNotes,
)

/** Sheets whose background is frosted from the live page. */
private val frostedSheets = setOf(
    Overlay.Search, Overlay.Menu, Overlay.ExtensionMenu, Overlay.SiteSettings,
    Overlay.Extensions, Overlay.ExtensionDetails,
)

/** Sheets that can be dragged DOWNWARD to dismiss; content doesn't reflow. */
private val dragDismissSheets = setOf(Overlay.Search, Overlay.Menu)

@Composable
private fun ChromeOverlay(
    vm: BrowserViewModel,
    immersive: Boolean,
    pageFrost: ImageBitmap? = null,
    sheetProgress: Animatable<Float, AnimationVector1D>,
    /** Shared tab-stack progress, so the pill can scrub it open by hand. */
    tabsProgress: Animatable<Float, AnimationVector1D>? = null,
    backScrub: Animatable<Float, AnimationVector1D>? = null,
    backPop: Animatable<Float, AnimationVector1D>? = null,
    backTarget: BackTarget? = null,
) {
    val c = LocalArc.current
    val frostOn = LocalFrost.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(vm.downloadsDonePulse) {
        if (vm.downloadsDonePulse > 0 && vm.hapticFeedback) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenW = maxWidth
        val screenH = maxHeight
        val density = LocalDensity.current
        val reduceMotion = rememberReduceMotion()
        // Edge-to-edge means the IME overlays us; lift the search sheet above it.
        val imeDp = with(density) { WindowInsets.ime.getBottom(this).toDp() }
        val keyboardOpen = imeDp > 0.dp
        // The IME inset animates both ways; a shrinking inset means the
        // keyboard is on its way out, so the sheet should already be Menu-sized
        // while it slides back down instead of growing on a separate spring.
        var previousImeDp by remember { mutableFloatStateOf(0f) }
        val keyboardClosing = imeDp.value < previousImeDp - 0.5f
        SideEffect { previousImeDp = imeDp.value }
        val overlay = vm.overlay
        val open = overlay in sheetOverlays

        var lastSheet by remember { mutableStateOf(Overlay.Menu) }
        if (open) lastSheet = overlay

        // Pill drag-up preview: the finger owns `sheetProgress` and previews the
        // surface it will open without flipping `vm.overlay` until release
        // commits. Null means no drag is in flight.
        var scrubTarget by remember { mutableStateOf<Overlay?>(null) }

        // Sheet rect ("to" of the morph) is independent of `open`; `open` only
        // drives sheetProgress. Use the last sheet while closing so `to` doesn't
        // snap back to the pill before progress has animated down to 0.
        val activeSheet = if (open) overlay else (scrubTarget ?: lastSheet)

        // Only the bottom-sheet pages move with the keyboard; full pages stay put.
        val sheetLift = if (activeSheet == Overlay.Search) imeDp else 0.dp
        val fullHeight = activeSheet == Overlay.Settings || activeSheet == Overlay.SiteSettings ||
            activeSheet == Overlay.Account || activeSheet == Overlay.Downloads ||
            activeSheet == Overlay.Extensions || activeSheet == Overlay.ExtensionDetails ||
            activeSheet == Overlay.ExtensionPopup || activeSheet == Overlay.History ||
            activeSheet == Overlay.Translate || activeSheet == Overlay.Passwords ||
            activeSheet == Overlay.About || activeSheet == Overlay.ReleaseNotes ||
            // v5: expanding the space card grows the sheet to fill the screen.
            (activeSheet == Overlay.Search && vm.searchExpanded)

        val sheetFullHeight = activeSheet == Overlay.Settings ||
            activeSheet == Overlay.SiteSettings || activeSheet == Overlay.Account ||
            activeSheet == Overlay.Downloads || activeSheet == Overlay.Extensions ||
            activeSheet == Overlay.ExtensionDetails || activeSheet == Overlay.ExtensionPopup ||
            activeSheet == Overlay.History || activeSheet == Overlay.Translate ||
            activeSheet == Overlay.Passwords || activeSheet == Overlay.About ||
            activeSheet == Overlay.ReleaseNotes ||
            (activeSheet == Overlay.Search && vm.searchExpanded)

        // End rect (the open sheet) height/top-radius change with their own
        // springs, not with p: Menu -> Settings grows the sheet while p stays 1
        // (A5) and predictive back shrinks it back the same way. Reduced motion
        // snaps to the same targets.
        // Search reports its hugging content height, so a short suggestion
        // list or an empty one never leaves a blank band in the sheet.
        var searchContentH by remember { mutableFloatStateOf(0f) }
        val endHeight = remember {
            Animatable(if (sheetFullHeight) screenH.value else screenH.value * 0.47f)
                .apply { updateBounds(lowerBound = 0f) }
        }
        // Corner size can't be negative; damping <1 overshoots toward 0 on
        // full-height pages, so bound it (and snap the end value) too.
        val endTopRadius = remember {
            Animatable(if (sheetFullHeight) 0f else 30f).apply { updateBounds(lowerBound = 0f) }
        }
        LaunchedEffect(
            sheetFullHeight, screenH, activeSheet, searchContentH, keyboardOpen, keyboardClosing,
        ) {
            val targetH = when {
                sheetFullHeight -> screenH.value
                // Only while typing: hug the content so no dead band sits above
                // the keyboard. With the keyboard closed (or closing), Search
                // keeps the same 47% height as Menu.
                activeSheet == Overlay.Search && keyboardOpen && !keyboardClosing &&
                    searchContentH > 0f ->
                    searchContentH.coerceIn(120f, screenH.value * 0.47f)
                else -> screenH.value * 0.47f
            }
            val targetR = if (sheetFullHeight) 0f else 30f
            // Search resizes with the keyboard and the suggestion list, so it
            // gets a calm, non-bouncy spring instead of the spatial one.
            val menuH = screenH.value * 0.47f
            val heightSpec = if (activeSheet == Overlay.Search) {
                androidx.compose.animation.core.spring<Float>(
                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                    stiffness = 300f,
                )
            } else {
                spatialSpring()
            }
            if (reduceMotion) {
                endHeight.snapTo(targetH)
                endTopRadius.snapTo(targetR)
            } else if (activeSheet == Overlay.Search && keyboardClosing) {
                // Keyboard closing: already match Menu's height instead of
                // growing while the sheet is also sliding back down.
                endHeight.snapTo(targetH)
                launch { endTopRadius.animateTo(targetR, heightSpec) }
            } else {
                launch { endHeight.animateTo(targetH, heightSpec) }
                launch { endTopRadius.animateTo(targetR, heightSpec) }
            }
        }

        var panelVisible by remember { mutableStateOf(false) }
        // The sheet is mounted while open, while it collapses, and while a pill
        // drag previews it (the finger owns p, so `open` is still false).
        val showPanel = open || panelVisible || scrubTarget != null

        // Read-only crash snapshot for CrashLog; no mutation, no recomposition.
        DisposableEffect(Unit) {
            CrashLog.motionSnapshot = {
                "overlay=" + vm.overlay +
                    " searchExpanded=" + vm.searchExpanded +
                    " sheetFullHeight=" + sheetFullHeight +
                    " activeSheet=" + activeSheet +
                    " lastSheet=" + lastSheet +
                    " scrubTarget=" + scrubTarget +
                    " panelVisible=" + panelVisible +
                    " showPanel=" + showPanel +
                    " reduceMotion=" + reduceMotion +
                    " sheetProgress=" + sheetProgress.value +
                    " sheetProgressFinite=" + sheetProgress.value.isFinite() +
                    " endTopRadius=" + endTopRadius.value +
                    " endTopRadiusFinite=" + endTopRadius.value.isFinite() +
                    " endHeight=" + endHeight.value +
                    " endHeightFinite=" + endHeight.value.isFinite()
            }
            onDispose { CrashLog.motionSnapshot = null }
        }
        // ONE progress float per overlay morph: 0f = collapsed pill, 1f = open
        // sheet. Width/height/bottom/corner-radii/scrim/content-alpha/rise are
        // all lerp()'d from this single value; gestures read & write it. Springs
        // continue from the current value+velocity on re-trigger (no restart).
        // Key on the actual sheet, not just `open`. Predictive back can pop a
        // full-height screen back to Menu while `open` stays true; without
        // re-keying, sheetProgress could be left at 0 and hide menu content.
        LaunchedEffect(open, activeSheet) {
            // A pill drag owns `p` while the finger is down; release decides.
            if (scrubTarget != null) return@LaunchedEffect
            if (open) {
                panelVisible = true
                sheetProgress.animateTo(1f, spatialSpring(reduceMotion))
            } else {
                sheetProgress.animateTo(0f, spatialSpring(reduceMotion))
                panelVisible = false
            }
        }
        // Real frosted glass: the page lives in GeckoView's SurfaceView, so it is
        // snapshotted, shrunk and blurred once per sheet open. Null means the
        // device refused the capture and the plain tint is used instead.
        var backdrop by remember { mutableStateOf<ImageBitmap?>(null) }
        // Which overlay the frozen frame belongs to. Without this, navigating
        // Settings -> Menu (or any full page -> sheet) kept panelVisible true
        // and silently skipped the capture, leaving the sheet unfrosted.
        var backdropFor by remember { mutableStateOf<Overlay?>(null) }
        // Where the search sheet actually put its trailing badge (see SearchSheet).
        var searchAnchor by remember { mutableStateOf<Rect?>(null) }
        // The page rect under the nav pill, and the frozen copy drawn inside it.
        var pillRect by remember { mutableStateOf<Rect?>(null) }
        // A state object (not a value) so 30fps updates recompose only the
        // small frost image, never the whole overlay.
        val pillFrost = remember { mutableStateOf<ImageBitmap?>(null) }
        // The readback buffer is reused on every frame tick; only the tiny
        // blurred output is replaced, so a live refresh does not churn memory.
        val pillScratch = remember { FrostScratch() }
        // After the morph the X is drawn inside the field row itself, so it can
        // never drift from the sheet; the pill hands over at the same spot.
        var searchSettled by remember { mutableStateOf(false) }
        val context = LocalContext.current
        // A real page is on screen (not the new-tab page), which is the only
        // case where a SurfaceView readback can produce usable frost.
        val pageLive = vm.activeTab?.let { !it.isHome && it.url.isNotBlank() } == true
        // Only capture frost once the page has finished loading, otherwise the
        // snapshot is a blank/partial frame and the blur is inconsistent.
        val pageReady = pageLive && vm.activeTab?.isLoading != true
        LaunchedEffect(open, activeSheet, pageReady, scrubTarget) {
            val active = open || scrubTarget != null
            if (!active) {
                delay(470)
                backdrop = null
                backdropFor = null
                searchSettled = false
                vm.searchExpanded = false
                return@LaunchedEffect
            }
            searchSettled = false
            val frost = frostOn && activeSheet in frostedSheets
            val stale = backdrop == null || backdropFor != activeSheet
            // Page-surface captures are safe even while another panel is up:
            // they read the page layer, not the window. Home uses a window
            // capture, so it still waits for the panel to be gone.
            val needCapture = frost && stale && (pageReady || !pageLive || !panelVisible) &&
                !(pageLive && !pageReady) // don't snapshot a still-loading page
            if (needCapture) {
                val window = context.findActivity()?.window
                if (window != null) {
                    // Capture only the panel's final rect. Outside the sheet
                    // the page must stay sharp, so no full-screen frost exists.
                    // Search hugs its content, so read the live end height.
                    val panelH = endHeight.value.dp
                    val panelRect = android.graphics.Rect(
                        0,
                        with(density) { (screenH - panelH - sheetLift).toPx() }.toInt(),
                        with(density) { screenW.toPx() }.toInt(),
                        with(density) { (screenH - sheetLift).toPx() }.toInt(),
                    )
                    backdrop = captureFrost(window, pageLive, panelRect)
                    backdropFor = activeSheet
                }
            } else if (!frost) {
                backdrop = null
                backdropFor = null
            }
            if (activeSheet == Overlay.Search) {
                delay(420)
                if (open) searchSettled = true
            }
        }

        // Swipe-up-to-cancel on the chip: the drag progress drives the floating
        // trash confirm, and `cancelDone` plays it out after the release.
        var cancelProgress by remember { mutableFloatStateOf(0f) }
        var cancelDone by remember { mutableStateOf(false) }

        fun contentFor(sheet: Overlay): @Composable () -> Unit = when (sheet) {
            Overlay.Search -> ({
                SearchSheet(
                    vm,
                    onFieldAnchor = { rect ->
                        // Ignore measurements taken while the sheet is closing (it is
                        // still the last content when the overlay has already gone).
                        if (overlay == Overlay.Search) searchAnchor = rect
                    },
                    onExpandedChange = { vm.searchExpanded = it },
                    onContentHeight = { searchContentH = it.value },
                )
            })
            Overlay.Menu -> ({ MenuSheet(vm) })
            Overlay.Settings -> ({
                SettingsScreen(vm, onBack = { vm.onBackPressed() }, frost = pageFrost)
            })
            Overlay.SiteSettings -> ({ SiteSettingsScreen(vm, onBack = { vm.onBackPressed() }) })
            Overlay.Account -> ({ AccountScreen(vm) { vm.onBackPressed() } })
            Overlay.Downloads -> ({ DownloadsScreen(vm) { vm.onBackPressed() } })
            Overlay.Extensions -> ({ ExtensionsScreen(vm) { vm.onBackPressed() } })
            Overlay.ExtensionDetails -> ({ ExtensionDetailsScreen(vm) { vm.onBackPressed() } })
            Overlay.History -> ({ HistoryScreen(vm) { vm.onBackPressed() } })
            Overlay.Translate -> ({
                TranslateScreen(vm, onBack = { vm.onBackPressed() }, frost = pageFrost)
            })
            Overlay.Passwords -> ({ PasswordsScreen(vm) { vm.onBackPressed() } })
            Overlay.About -> ({ AboutScreen(vm) { vm.onBackPressed() } })
            Overlay.ReleaseNotes -> ({ ReleaseNotesScreen(vm) { vm.onBackPressed() } })
            Overlay.ExtensionPopup -> ({ ExtensionPopupSheet(vm) })
            Overlay.ExtensionMenu -> ({ ExtensionMenuSheet(vm) })
            else -> ({})
        }

        val content: @Composable () -> Unit = contentFor(activeSheet)

        // iOS-style in-sheet slide between menus: previous page + current page,
        // horizontal slide only; no sheet scale/shrink, no scrim scrub.
        val slideBack = (backTarget as? BackTarget.SheetBack)?.takeIf {
            it.overlay != it.to && it.to != Overlay.Menu
        }
        val settingsRouteUp = backTarget is BackTarget.SettingsRouteUp
        val isSlide = slideBack != null || settingsRouteUp
        val previousContent: @Composable () -> Unit = when {
            slideBack != null -> contentFor(slideBack.to)
            settingsRouteUp -> ({
                SettingsScreen(
                    vm,
                    onBack = { vm.onBackPressed() },
                    frost = pageFrost,
                    routeName = "hub",
                )
            })
            else -> ({})
        }

        // Scrim only behind the bottom sheets; the full pages are opaque.
        // Driven by the SAME sheetProgress (no separate tween); full pages dim
        // nothing. Reading `sheetProgress.value` here scopes recomposition to
        // this small scrim, not the page.
        val scrimBack = if (isSlide) 1f else backScrim(kotlin.math.abs(backScrub?.value ?: 0f))
        val scrim = sheetProgress.value * (if (sheetFullHeight) 0f else 1f) * scrimBack
        if (scrim > 0.01f) {
            // Dim only. The blur belongs inside the panel; everything outside
            // the search/menu sheet stays sharp.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.30f * scrim))
                    .clickable { vm.closeOverlay() }
            )
        }

        // The panel content rises 26dp -> 0 over the same sheetProgress staging
        // (fades in ~0.5..0.9, rises over the same range). No separate timing,
        // no text-size animation. The full-page settings views skip the lift.
        val rises = activeSheet == Overlay.Search || activeSheet == Overlay.Menu

        // Drag-to-dismiss: a downward drag on the handle (or the top of a list
        // via nestedScroll) writes the SAME p as the morph; upward rubber-bands
        // to +0.04. Release settles to 0 (close) or 1 (stay).
        val sheetDragPx = with(density) { 240.dp.toPx() }
        val sheetScope = rememberCoroutineScope()
        // Key on activeSheet too: Menu -> Settings keeps `open` true, and a
        // stale capture would still allow drag-dismiss on non-Menu/Search pages.
        val sheetNested = remember(sheetDragPx, open, activeSheet) {
            object : NestedScrollConnection {
                var dyPx = 0f
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    // Swipe-down dismissal is only for the Menu and Search
                    // sheets; other overlays exit through their own controls.
                    if (source != NestedScrollSource.Drag || !open ||
                        activeSheet !in dragDismissSheets
                    ) {
                        return Offset.Zero
                    }
                    // Down from the top of the list closes; up from the settled
                    // sheet rubber-bands, but never while a close is in flight.
                    if (available.y <= 0f && sheetProgress.value < 0.999f) {
                        return Offset.Zero
                    }
                    dyPx += available.y
                    sheetScope.launch {
                        sheetProgress.snapTo(sheetScrubProgress(dyPx, sheetDragPx))
                    }
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (!open || activeSheet !in dragDismissSheets || dyPx == 0f) {
                        return Velocity.Zero
                    }
                    // Snapshot + reset first; then queue on the SAME scope as
                    // the scrub snapTos so ordering is FIFO and a queued snap
                    // can't cancel the settle animation.
                    val wasRubberBand = dyPx < 0f
                    dyPx = 0f
                    val vDown = available.y
                    val p = sheetProgress.value
                    sheetScope.launch {
                        if (wasRubberBand) {
                            // Rubber band released: settle back to the open sheet.
                            sheetProgress.animateTo(1f, spatialSpring(reduceMotion))
                        } else if (shouldCloseSheet(p, vDown)) {
                            try {
                                sheetProgress.animateTo(
                                    0f,
                                    spatialSpring(reduceMotion),
                                    initialVelocity = -velocityToProgress(vDown, sheetDragPx),
                                )
                            } finally {
                                // Close regardless: the settle spring can be
                                // cancelled by a re-target, it must not eat back.
                                vm.closeOverlay()
                            }
                        } else {
                            sheetProgress.animateTo(
                                1f,
                                spatialSpring(reduceMotion),
                                initialVelocity = -velocityToProgress(vDown, sheetDragPx),
                            )
                        }
                    }
                    return available
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    dyPx = 0f
                    return Velocity.Zero
                }
            }
        }

        if (showPanel) {
            // ONE progress float. `from` = the pill's current bounds
            // (~70% width, 58dp tall, 18dp from bottom, 29dp corners);
            // `to` = the open sheet's bounds. w/h/bottom/radii/scrim/alpha/rise
            // are all lerp(from, to, sheetProgress.value) from the SAME value.
            val progress = sheetProgress.value
            val expandedW = screenW
            val collapsedW = screenW * 0.7f
            // Pill `from` rect (unchanged constants; layout/visuals unchanged).
            val pillW = collapsedW
            val pillH = 58.dp
            val pillBottom = 18.dp
            val pillRadius = 29.dp
            // Sheet `to` rect; independent of `open` (progress drives morph).
            val sheetW = expandedW
            val sheetH = endHeight.value.dp
            val sheetBottom = sheetLift
            val sheetTopRadius = endTopRadius.value.dp.coerceAtLeast(0.dp)
            val sheetBottomRadius = 0.dp

            // RoundedCornerShape requires non-negative corners; springs can
            // overshoot, and p can reach 1.02/1.04 on scrubs.
            val w = lerp(pillW.value, sheetW.value, progress).dp.coerceAtLeast(0.dp)
            val h = lerp(pillH.value, sheetH.value, progress).dp.coerceAtLeast(0.dp)
            val bottom = lerp(pillBottom.value, sheetBottom.value, progress).dp
            val topR = lerp(pillRadius.value, sheetTopRadius.value, progress).dp.coerceAtLeast(0.dp)
            val bottomR = lerp(pillRadius.value, sheetBottomRadius.value, progress).dp.coerceAtLeast(0.dp)

            // Staged crossfade: nothing squashes. Sheet content fades in over
            // ~0.5..0.9 (same `progress`); rise 26dp -> 0 over the same range.
            // (Pill content fades out over 0..0.35 via crossfadeOut on the pill.)
            val contentStage = crossfadeIn(progress, start = 0.35f, end = 0.9f)
            val contentAlpha = contentStage
            val contentRise = 26.dp * (1f - contentStage)
            // In-overlay back (settings sub-route, settings -> menu, account
            // -> parent) pops the top page; it must never collapse to the pill.
            // The progress is read inside graphicsLayer so the scrub never
            // recomposes this sheet per frame.
            val isPop = backTarget is BackTarget.SheetBack || settingsRouteUp

            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottom)
                    .width(w)
                    .height(h)
                    // Predictive back: iOS-style horizontal slide for menu-to-
                    // menu back. Other pops keep scale/shift; sheet-close etc.
                    // unaffected. `backScrub` is sign-encoded for legacy scrub.
                    .graphicsLayer {
                        val b = backScrub?.value ?: 0f
                        val magnitude = kotlin.math.abs(b)
                        val popProgress = if (isPop) {
                            (backPop?.value ?: 0f).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        if (isSlide) {
                            scaleX = 1f
                            scaleY = 1f
                            translationX = 0f
                        } else if (magnitude > 0f || popProgress > 0f) {
                            val dir = if (b < 0f) -1f else 1f
                            scaleX = backScale(magnitude) * (1f - 0.1f * popProgress)
                            scaleY = backScale(magnitude) * (1f - 0.1f * popProgress)
                            translationX = backShiftX(magnitude, 16.dp.toPx()) * dir +
                                dir * 16.dp.toPx() * popProgress
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        }
                    }
                    .clip(RoundedCornerShape(topR, topR, bottomR, bottomR))
                    // Glass hands over to the pill over the last quarter of the
                    // collapse, so closing never pops the sheet away. Only the
                    // menu/search sheets do this; a live popup must not be
                    // composited with alpha.
                    .then(
                        if (activeSheet == Overlay.Menu || activeSheet == Overlay.Search) {
                            Modifier.graphicsLayer { alpha = sheetHandoverAlpha(sheetProgress.value) }
                        } else {
                            Modifier
                        },
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* keep taps on the panel from dismissing it */ }
                    .background(
                        when {
                            c.oled && !frostOn && !fullHeight -> Color.Black
                            activeSheet in frostedSheets && frostOn -> Color.Transparent
                            activeSheet in frostedSheets -> c.sheet
                            activeSheet == Overlay.ExtensionMenu -> c.sheetSoft
                            activeSheet == Overlay.Downloads || activeSheet == Overlay.History ||
                                activeSheet == Overlay.Translate || activeSheet == Overlay.Passwords ||
                                activeSheet == Overlay.About || activeSheet == Overlay.ReleaseNotes -> c.settingsBg
                            else -> c.surface
                        }
                    ),
            ) {
                // The frosted page lives only inside the panel's rounded clip.
                // Its translucent tint sits above the snapshot, so the rest of
                // the window keeps the live, sharp page. Without a snapshot the
                // panel must still be opaque: a translucent tint over the live
                // page turned the sheet's text into a layer cake.
                if (activeSheet in dragDismissSheets && open && !vm.clearAllPrompt) {
                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(28.dp)
                            .pointerInput(activeSheet, open) {
                                val tracker = VelocityTracker()
                                var dyPx = 0f
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        dyPx = 0f
                                        tracker.resetTracking()
                                    },
                                    onDragEnd = {
                                        val vDown = tracker.calculateVelocity().y
                                        val p = sheetProgress.value
                                        if (shouldCloseSheet(p, vDown)) {
                                            sheetScope.launch {
                                                sheetProgress.animateTo(
                                                    0f,
                                                    spatialSpring(reduceMotion),
                                                    initialVelocity = -velocityToProgress(vDown, sheetDragPx),
                                                )
                                                vm.closeOverlay()
                                            }
                                        } else {
                                            sheetScope.launch {
                                                sheetProgress.animateTo(
                                                    1f,
                                                    spatialSpring(reduceMotion),
                                                    initialVelocity = -velocityToProgress(vDown, sheetDragPx),
                                                )
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        sheetScope.launch {
                                            sheetProgress.animateTo(1f, spatialSpring(reduceMotion))
                                        }
                                    },
                                ) { change, dragAmount ->
                                    if (!open) return@detectVerticalDragGestures
                                    dyPx += dragAmount
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    sheetScope.launch {
                                        sheetProgress.snapTo(sheetScrubProgress(dyPx, sheetDragPx))
                                    }
                                }
                            },
                    )
                }
                if (frostOn && activeSheet in frostedSheets) {
                    val frozen = backdrop
                    if (frozen != null) {
                        Image(
                            bitmap = frozen,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(Modifier.fillMaxSize().background(c.sheetFrost))
                    } else {
                        Box(Modifier.fillMaxSize().background(c.sheet))
                    }
                }
                if (isSlide) {
                    // iOS navigation pop: previous page rests underneath with
                    // parallax (-30% -> 0); current page slides fully right.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val popProgress = (backPop?.value ?: 0f).coerceIn(0f, 1f)
                                translationX = -screenW.toPx() * 0.30f * (1f - popProgress)
                            },
                    ) { previousContent() }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .nestedScroll(sheetNested)
                        .graphicsLayer {
                            // A live GeckoView popup must not be composited with
                            // alpha/translation — Fenix shows it as a flat fragment.
                            alpha = if (activeSheet == Overlay.ExtensionPopup) 1f else contentAlpha
                            translationY = if (rises) contentRise.toPx() else 0f
                            translationX = if (isSlide) {
                                val popProgress = (backPop?.value ?: 0f).coerceIn(0f, 1f)
                                screenW.toPx() * popProgress
                            } else {
                                0f
                            }
                        },
                ) {
                    content()
                }
            }
        }

        // The nav pill floats above the sheet, exactly like the mockup. The
        // back/forward notice keeps the pill on screen so its swipe zone stays
        // usable while the popup is up; immersive mode, the download question,
        // a blocked popup, find-in-page and a page-level toast all still hide it.
        val popupPill = vm.popupBlocked != null && overlay == Overlay.None &&
            !vm.findOpen
        val pillVisible = (overlay == Overlay.None || overlay == Overlay.Menu ||
            overlay == Overlay.Search || overlay == Overlay.Tabs) && !immersive &&
            vm.pendingDownload == null && !popupPill && !vm.findOpen &&
            !(overlay == Overlay.None && vm.toastMessage != null) && !vm.clearAllPrompt &&
            !vm.plusChooserOpen
        // Layer 3: the pill snapshot is cheap and bounded — max 10fps, only while
        // the page is scrolling/changing, at ~1/6 resolution. Idle pages keep
        // their last frosted frame; a failed readback falls back to a plain tint.
        val siteHost = BrowserViewModel.hostOf(vm.activeTab?.url.orEmpty())
        val siteAccent = (if (siteHost.isNotBlank()) faviconAccent(siteHost) else null) ?: c.accent
        LaunchedEffect(pillVisible, overlay, pageLive) {
            if (!frostOn || !pillVisible ||
                (overlay != Overlay.None && overlay != Overlay.Tabs) || !pageLive
            ) {
                pillFrost.value = null
                return@LaunchedEffect
            }
            val window = context.findActivity()?.window ?: return@LaunchedEffect
            vm.notePageActivity()
            var lastTick = 0L
            try {
                while (true) {
                    var due = false
                    withFrameNanos { now ->
                        if (now - lastTick >= 100_000_000L) {
                            lastTick = now
                            due = true
                        }
                    }
                    if (due) {
                        val lastActivity: Long = vm.pageActivityAt
                        val active = (android.os.SystemClock.uptimeMillis() - lastActivity) < 600L
                        // Frost is frozen for the whole surface motion: no
                        // readback while a sheet is up, scrubbed or collapsing,
                        // and none during predictive back. Recapture once settled.
                        val moving = sheetProgress.value > 0.001f || scrubTarget != null ||
                            kotlin.math.abs(backScrub?.value ?: 0f) > 0.001f
                        if (active && !moving) {
                            val rect = pillRect
                            if (rect != null) {
                                captureAreaFrost(
                                    window, rect, pillScratch, maxEdge = 48, radius = 3,
                                )?.let { pillFrost.value = it }
                            }
                        } else if (pillFrost.value != null) {
                            // Idle: keep the last good frame instead of churning.
                        }
                    }
                }
            } finally {
                pillScratch.release()
            }
        }

        if (pillVisible) {
            val searchMode = activeSheet == Overlay.Search
            val progressNow = sheetProgress.value
            // The morph surface keeps its name while it collapses, so the same
            // p drives the close; once settled the pill is plain chrome again.
            val menuMorph = activeSheet == Overlay.Menu && (open || progressNow > 0.001f)
            val searchMorph = activeSheet == Overlay.Search && (open || progressNow > 0.001f)
            val sheetH = screenH * 0.47f
            // The X mirrors the engine badge: same 34dp box, on the placeholder's
            // line, pinned to the trailing edge. The sheet reports that box, so
            // the pill lands on the real layout; the arithmetic below only covers
            // the frame before the first measurement (16 + 17dp from the edge,
            // and the 18dp drag strip + 28dp half-row for the line).
            val anchor = if (searchMorph) searchAnchor else null
            val searchBottom = if (anchor != null) {
                with(density) { screenH - anchor.center.y.toDp() - 29.dp }
            } else {
                sheetLift + sheetH - 75.dp
            }
            val searchX = if (anchor != null) {
                with(density) { anchor.center.x.toDp() } - screenW / 2
            } else {
                screenW / 2 - 33.dp
            }
            NavPill(
                vm = vm,
                screenW = screenW,
                menuMorph = menuMorph,
                searchMode = searchMode,
                searchMorph = searchMorph,
                searchBottom = searchBottom,
                searchX = searchX,
                // Once settled, the sheet draws the toggle itself in the field
                // row and the pill gets out of the way.
                visible = !(searchMode && searchSettled),
                immersive = immersive,
                frost = if (overlay == Overlay.None || overlay == Overlay.Tabs) pillFrost else null,
                glow = if (pageLive && (overlay == Overlay.None || overlay == Overlay.Tabs)) {
                    siteAccent
                } else {
                    null
                },
                onBounds = { pillRect = it },
                progress = sheetProgress,
                tabsProgress = tabsProgress,
                scrubEnabled = !open && overlay == Overlay.None,
                onScrub = { target, value ->
                    if (target != null) scrubTarget = target
                    sheetScope.launch { sheetProgress.snapTo(value) }
                },
                onScrubEnd = { commit ->
                    val target = scrubTarget
                    if (commit && target != null) {
                        scrubTarget = null
                        when (target) {
                            Overlay.Search -> vm.openSearch()
                            else -> vm.openMenu()
                        }
                    } else {
                        // Cancelled: settle p back to the pill, then unmount the
                        // preview. Clearing the target first would hide the
                        // sheet while p is still > 0.
                        sheetScope.launch {
                            try {
                                sheetProgress.animateTo(0f, spatialSpring(reduceMotion))
                            } finally {
                                // Always clear the preview, or the sheet would
                                // stay mounted with no one owning `p`.
                                scrubTarget = null
                            }
                        }
                    }
                },
            )
        }

        // Plus long-press chooser. It lives outside the pill so hiding the pill
        // cannot take the chooser down with it; a full-screen tap-catcher
        // dismisses it and the chip sits directly above where the pill was.
        if (vm.plusChooserOpen) {
            val privatePurpleChooser = Color(0xFF9059FF)
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { vm.plusChooserOpen = false },
            ) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 22.dp)
                        .fillMaxWidth(0.86f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(c.menuCard)
                        .then(rememberGlass(c.navSurface, fps = 15))
                        .border(1.dp, c.stroke, RoundedCornerShape(26.dp))
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable {
                                vm.plusChooserOpen = false
                                vm.createTab(false)
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("New tab", color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(Modifier.width(1.dp).height(22.dp).background(c.hairline))
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable {
                                vm.plusChooserOpen = false
                                vm.createTab(true)
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Private tab", color = privatePurpleChooser, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // The live download chip sits in the free gutter beside the 70% pill.
        // The expanded menu always offers it; on the page it only appears while
        // a transfer is moving, then lingers three seconds after the last one
        // finishes before hiding itself.
        val activeDownloadCount = vm.activeDownloads.size
        var showDownloadsChip by remember { mutableStateOf(false) }
        LaunchedEffect(activeDownloadCount) {
            if (activeDownloadCount > 0) {
                showDownloadsChip = true
            } else if (showDownloadsChip) {
                delay(3000)
                showDownloadsChip = false
            }
        }
        val chipVisible = !immersive && vm.flight == null && !vm.findOpen &&
            vm.pendingDownload == null && !popupPill &&
            !(overlay == Overlay.None && vm.toastMessage != null) && (
            when (overlay) {
                Overlay.Menu -> true
                Overlay.None -> !vm.compactPill && showDownloadsChip && vm.downloads.isNotEmpty()
                else -> false
            }
            )
        DownloadChip(
            vm = vm,
            visible = chipVisible,
            iconOnly = overlay == Overlay.Menu,
            onCancelProgress = { cancelProgress = it },
            onCanceled = { cancelDone = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp, bottom = 24.dp),
        )
        // Mozilla account chip mirrors the downloads chip. Extensions are
        // already reachable from the menu pill, so this slot is the account.
        // Menu-only profile chip: ride the same sheetProgress (no separate
        // tween). Keep rendered while collapsing so it fades out with the sheet.
        val accountChipVisible = overlay == Overlay.Menu ||
            (lastSheet == Overlay.Menu && sheetProgress.value > 0.001f)
        ExtensionChip(
            visible = accountChipVisible,
            onClick = { vm.openAccount() },
            avatarUrl = vm.fxaAvatar,
            name = vm.fxaDisplayName ?: vm.fxaEmail ?: "Mozilla account",
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 6.dp, bottom = 24.dp),
            sheetProgress = sheetProgress,
        )
        DownloadCancelPreview(
            progress = cancelProgress,
            done = cancelDone,
            onDonePlayed = { cancelDone = false },
        )
        NavNoticeHost(vm)

        // Live page requests borrow the pill footprint; a permission question is
        // deliberately its own card so the site and permission stay readable.
        // Prompt/context/find/fullscreen back scrubs only that layer; the sheet
        // behind it is untouched.
        val promptScrub = when (val t = backTarget) {
            is BackTarget.Prompt -> if (t.kind == PromptKind.ClearAll) 0f else 1f
            BackTarget.ContextMenu, BackTarget.Find, BackTarget.Fullscreen -> 1f
            else -> 0f
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // Read the scrub inside the layer: no per-frame recompose.
                    val s = promptScrub * kotlin.math.abs(backScrub?.value ?: 0f)
                    scaleX = 1f - 0.05f * s
                    scaleY = 1f - 0.05f * s
                    alpha = 1f - 0.3f * s
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                },
        ) {
            PermissionPromptHost(vm)
            BrowserPromptHost(vm)

            DownloadPromptHost(vm)
            FindBarHost(vm)
            PopupBlockedHost(vm)
            SelectionHost(vm, screenW, screenH)
            ContextMenuHost(vm, screenW, screenH)
        }
        ToastHost(vm, raised = pillVisible)
        DownloadFlightLayer(vm, screenW, screenH)

        // Clear-all confirmation reuses the download question's pill footprint,
        // so the chrome reads as morphing into the prompt. The nav pill is hidden
        // while it is up.
        val reduceMotionClear = rememberReduceMotion()
        AnimatedVisibility(
            visible = vm.clearAllPrompt && overlay == Overlay.Tabs,
            enter = popupEnter(reduceMotionClear),
            exit = popupExit(reduceMotionClear),
            modifier = Modifier.fillMaxSize(),
        ) {
            // This prompt can ONLY be dismissed by its close X (or acting on it):
            // swiping/tapping tabs behind it must not clear the popup.
            Box(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp)
                        .fillMaxWidth(0.7f)
                        .height(58.dp)
                        .clip(RoundedCornerShape(29.dp))
                        .background(c.navSurface)
                        .then(rememberGlass(c.navSurface, fps = 15))
                        .border(1.dp, c.stroke, RoundedCornerShape(29.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { /* keep taps on the popup */ }
                        .padding(start = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.chip),
                        contentAlignment = Alignment.Center,
                    ) { Glyph(Ico.trash, c.iconInk, size = 17.dp, strokeWidth = 1.9f) }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Clear all tabs?", color = c.text, fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("All tabs will be closed", color = c.muted, fontSize = 10.5.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier.size(26.dp).clip(RoundedCornerShape(9.dp))
                            .clickable { vm.dismissClearAllPrompt() },
                        contentAlignment = Alignment.Center,
                    ) { Glyph(Ico.close, c.muted, size = 14.dp, strokeWidth = 2f) }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color(0xFFE0453C))
                            .clickable { vm.clearAllTabs() },
                        contentAlignment = Alignment.Center,
                    ) { Glyph(Ico.trash, Color.White, size = 16.dp, strokeWidth = 2f) }
                }
            }
        }

        if (vm.closePrivateConfirm) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth(0.78f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(c.surface)
                        .then(rememberGlass(c.navSurface, fps = 15))
                        .padding(18.dp),
                ) {
                    Text("Close private tabs?", color = c.text, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text("All open private tabs will be closed. This can't be undone.",
                        color = c.muted, fontSize = 12.5.sp)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Text("Cancel", color = c.text, fontSize = 13.sp,
                            modifier = Modifier.clickable { vm.cancelClosePrivateTabs() })
                        Spacer(Modifier.width(16.dp))
                        Text("Close", color = Color(0xFFE0453C), fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { vm.confirmClosePrivateTabs() })
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.ToastHost(vm: BrowserViewModel, raised: Boolean) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val message = vm.toastMessage
    // Over a visible pill the message sits just above the capsule; when the
    // pill is hidden (on a page toast, or a full-height overlay like Settings
    // where there is no capsule) it takes the pill's own footprint.
    LaunchedEffect(message) {
        if (message != null) {
            delay(2100)
            vm.clearToast()
        }
    }
    AnimatedVisibility(
        visible = message != null,
        enter = popupEnter(reduceMotion),
        exit = popupExit(reduceMotion),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        Box(
            Modifier
                .padding(bottom = if (raised) 92.dp else 18.dp)
                .fillMaxWidth(0.7f)
                .height(58.dp)
                .clip(RoundedCornerShape(29.dp))
                .background(c.navSurface)
                .then(rememberGlass(c.navSurface, fps = 15))
                .border(1.dp, c.stroke, RoundedCornerShape(29.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                message.orEmpty(),
                color = c.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 18.dp),
            )
        }
    }
}

/* ---------------------------------------------------------- downloads UI */

@Composable
private fun DownloadChip(
    vm: BrowserViewModel,
    visible: Boolean,
    iconOnly: Boolean,
    onCancelProgress: (Float) -> Unit,
    onCanceled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val active = vm.activeDownloads
    val progress = vm.downloadRingProgress
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(vm.chipPulse) {
        if (vm.chipPulse == 0 || active.isEmpty()) return@LaunchedEffect
        pulse.snapTo(1f)
        pulse.animateTo(1.22f, fastSpring(reduceMotion))
        pulse.animateTo(0.94f, fastSpring(reduceMotion))
        pulse.animateTo(1f, fastSpring(reduceMotion))
    }
    val bob by rememberInfiniteTransition(label = "dlBob").animateFloat(
        initialValue = 0f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(675, easing = LinearEasing), RepeatMode.Reverse),
        label = "dlBobY",
    )
    // 0..1 upward drag. Local state keeps every pointer sample, then mirrors the
    // value up so the trash confirm can float above the chip.
    var drag by remember { mutableFloatStateOf(0f) }
    var cancelBucket by remember { mutableIntStateOf(0) }
    val haptics = LocalHapticFeedback.current
    val label = when {
        active.isNotEmpty() -> "${active.size} download${if (active.size == 1) "" else "s"} in progress"
        vm.downloads.isNotEmpty() -> "${vm.downloads.size} download${if (vm.downloads.size == 1) "" else "s"}"
        else -> "Downloads"
    }

    AnimatedVisibility(
        visible = visible,
        enter = popupEnter(reduceMotion),
        exit = popupExit(reduceMotion),
        modifier = modifier,
    ) {
        Box(
            Modifier
                .size(46.dp)
                .graphicsLayer {
                    scaleX = pulse.value
                    scaleY = pulse.value
                }
                .clip(CircleShape)
                .semantics { contentDescription = label }
                .pointerInput(active.isNotEmpty()) {
                    if (active.isEmpty()) return@pointerInput
                    val travel = 76.dp.toPx()
                    detectVerticalDragGestures(
                        onVerticalDrag = { change, amount ->
                            change.consume()
                            drag = (drag - amount / travel).coerceIn(0f, 1f)
                            val bucket = (drag * 4f).toInt().coerceIn(0, 4)
                            if (bucket > cancelBucket && vm.hapticFeedback) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            cancelBucket = bucket
                            onCancelProgress(drag)
                        },
                        onDragEnd = {
                            if (drag >= 0.8f) {
                                vm.cancelNewestDownload()
                                onCanceled()
                            }
                            drag = 0f
                            cancelBucket = 0
                            onCancelProgress(0f)
                        },
                        onDragCancel = {
                            drag = 0f
                            cancelBucket = 0
                            onCancelProgress(0f)
                        },
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { vm.openDownloads() },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                if (active.isNotEmpty()) {
                    val stroke = 4.dp.toPx()
                    val radius = (size.minDimension - stroke) / 2f
                    drawCircle(
                        color = c.stroke,
                        radius = radius,
                        style = Stroke(stroke),
                    )
                    drawArc(
                        color = c.accent,
                        startAngle = -90f,
                        sweepAngle = 360f * progress / 100f,
                        useCenter = false,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            }
            Box(
                Modifier
                    .size(38.dp)
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    // In the expanded menu the chip reads as one more pill icon:
                    // no bead, just the glyph (the ring still reports progress).
                    .background(if (iconOnly) Color.Transparent else c.navSoft)
                    .then(
                        rememberGlass(
                            c.navSoft,
                            fps = 15,
                            maxEdge = 96,
                            radius = 4,
                            enabled = !iconOnly,
                        ),
                    )
                    .then(if (iconOnly) Modifier else Modifier.border(1.dp, c.stroke, CircleShape)),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    Ico.download,
                    if (active.isEmpty()) c.text else c.accent,
                    size = 19.dp,
                    strokeWidth = 2f,
                    modifier = if (active.isNotEmpty()) Modifier.offset(y = bob.dp) else Modifier,
                )
            }
            if (active.size > 1) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 7.dp, y = (-6).dp)
                        .size(21.dp)
                        .clip(CircleShape)
                        .background(c.pageTop),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 17.dp, minHeight = 17.dp)
                            .clip(CircleShape)
                            .background(c.accent)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            active.size.toString(),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtensionChip(
    visible: Boolean,
    onClick: () -> Unit,
    avatarUrl: String? = null,
    name: String? = null,
    modifier: Modifier = Modifier,
    sheetProgress: Animatable<Float, AnimationVector1D>,
) {
    // Menu-only account/profile chip: no separate AnimatedVisibility tween.
    // No layout/position change; alpha/scale read from sheetProgress in
    // graphicsLayer. Stays rendered while collapsing so it animates out.
    if (visible) {
        Box(
            modifier
                .size(46.dp)
                .graphicsLayer {
                    val p = sheetProgress.value
                    alpha = if (visible) crossfadeIn(p, 0.35f, 0.9f) else crossfadeOut(p, 0.35f)
                    val s = lerp(0.92f, 1f, p)
                    scaleX = s
                    scaleY = s
                }
                .clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            AccountAvatar(avatarUrl, name, 26.dp)
        }
    }
}

/* -------------------------------------------------- swipe-to-cancel UI */

@Composable
private fun BoxScope.DownloadCancelPreview(
    progress: Float,
    done: Boolean,
    onDonePlayed: () -> Unit,
) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val shown = progress > 0.02f || done
    if (shown) {
        LaunchedEffect(done) {
            if (done) {
                delay(320)
                onDonePlayed()
            }
        }
    }
    if (!shown) return

    val armed = progress >= 0.55f
    val near = progress >= 0.75f
    val red = if (c.dark) Color(0xFFFF9D92) else Color(0xFFD14C40)
    val trashAlpha by animateFloatAsState(
        if (done) 0f else 0.3f + 0.7f * progress,
        tween(if (done) 220 else 60),
        label = "trashAlpha",
    )
    val trashScale by animateFloatAsState(
        if (done) 0.5f else 0.74f + 0.28f * progress,
        fastSpring(reduceMotion),
        label = "trashScale",
    )
    val xAlpha by animateFloatAsState(
        if (near && !done) 1f else 0f,
        tween(140),
        label = "xAlpha",
    )

    Column(
        Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 6.dp, bottom = 76.dp)
            .width(46.dp)
            .height(104.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Box(Modifier.size(42.dp)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = trashAlpha
                        scaleX = trashScale
                        scaleY = trashScale
                        translationY = (1f - progress) * 18.dp.toPx()
                    }
                    .clip(CircleShape)
                    .background(if (armed) red.copy(alpha = 0.14f) else c.menuCard)
                    .border(
                        1.dp,
                        if (armed) red.copy(alpha = 0.5f) else c.stroke,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(Ico.trash, if (armed) red else c.text, size = 20.dp, strokeWidth = 2f)
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-4).dp)
                    .size(16.dp)
                    .alpha(xAlpha)
                    .clip(CircleShape)
                    .background(red),
                contentAlignment = Alignment.Center,
            ) {
                Text("×", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Spacer(Modifier.height(7.dp))
        Glyph(
            Ico.arrowUp,
            if (armed) red else c.muted.copy(alpha = 0.35f + 0.65f * progress),
            size = 22.dp,
            strokeWidth = 2f,
            modifier = Modifier
                .alpha(if (done) 0f else 1f)
                .offset(y = ((1f - progress) * 6f).dp),
        )
    }
}

/* ---------------------------------------------- back/forward nav notice */

@Composable
private fun BoxScope.NavNoticeHost(vm: BrowserViewModel) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val notice = vm.navNotice
    var last by remember { mutableStateOf<NavNotice?>(null) }
    if (notice != null) last = notice
    // Driven by hand so a second swipe re-plays the entrance instead of just
    // swapping the text inside an already-visible popup.
    val appear = remember { Animatable(0f) }
    LaunchedEffect(notice?.at) {
        if (notice == null) {
            appear.animateTo(0f, fastSpring(reduceMotion))
        } else {
            appear.snapTo(0f)
            appear.animateTo(1f, spatialSpring(reduceMotion))
        }
    }
    if (notice == null && appear.value <= 0.01f) return
    val n = last ?: return
    Row(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 84.dp)
            .fillMaxWidth(0.7f)
            .height(58.dp)
            .graphicsLayer {
                alpha = appear.value
                val s = 0.96f + 0.04f * appear.value
                scaleX = s
                scaleY = s
                translationY = (1f - appear.value) * 14.dp.toPx()
            }
            .clip(RoundedCornerShape(29.dp))
            .background(c.menuCard)
            .then(rememberGlass(c.navSurface, fps = 15))
            .border(1.dp, c.stroke, RoundedCornerShape(29.dp)),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(c.chip),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(
                if (n.forward) Ico.chevronRight else Ico.chevronLeft,
                c.accent,
                size = 15.dp,
                strokeWidth = 2f,
            )
        }
        Spacer(Modifier.width(11.dp))
        Column {
            Text(
                if (n.forward) "Forward" else "Back",
                color = c.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                n.url?.let { BrowserViewModel.hostOf(it) }
                    ?: if (n.forward) "No page to go forward to" else "No page to go back to",
                color = c.muted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/* ------------------------------------------------------ prompts and loading */

// Old ellipsis dots loader removed; MorphWaveLoader is the single loading indicator.

@Composable
private fun BoxScope.PermissionPromptHost(vm: BrowserViewModel) {
    val prompt = vm.permissionPrompt ?: return
    val c = LocalArc.current
    var rememberChoice by remember(prompt.id) { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.26f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { vm.cancelPermissionPrompt() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .padding(bottom = 18.dp)
                .fillMaxWidth(0.82f)
                .shadow(20.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
                .background(c.navSurface)
                .then(rememberGlass(c.navSurface))
                .border(1.dp, c.stroke, RoundedCornerShape(24.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { /* keep taps on the card */ }
                .padding(16.dp),
        ) {
            Text(
                "${prompt.host} wants to use ${prompt.kind.label.lowercase()}",
                color = c.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Remember for this site",
                    color = c.muted,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f),
                )
                ArcSwitch(rememberChoice) { rememberChoice = it }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PromptTextButton("Block", primary = false) {
                    vm.answerPermission(false, rememberChoice)
                }
                Spacer(Modifier.width(8.dp))
                PromptTextButton("Allow", primary = true) {
                    vm.answerPermission(true, rememberChoice)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.BrowserPromptHost(vm: BrowserViewModel) {
    val prompt = vm.browserPrompt ?: return
    val c = LocalArc.current
    val frostOn = LocalFrost.current

    // Field state is keyed to the prompt id so a new question starts clean.
    var textValue by remember(prompt.id) {
        mutableStateOf((prompt as? BrowserPromptState.Text)?.value.orEmpty())
    }
    var userValue by remember(prompt.id) {
        mutableStateOf((prompt as? BrowserPromptState.Auth)?.username.orEmpty())
    }
    var passValue by remember(prompt.id) { mutableStateOf("") }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.30f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { vm.cancelPrompt() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .padding(bottom = 18.dp)
                .fillMaxWidth(0.86f)
                .shadow(22.dp, RoundedCornerShape(26.dp))
                .clip(RoundedCornerShape(26.dp))
                // Frost off: a solid, theme-matched card. Frost on: the
                // translucent menuCard lets the snapshot through, with a
                // matching surface tint so text stays readable in both themes.
                .background(if (frostOn) c.menuCard else c.surface)
                .then(rememberGlass(c.surface, fps = 15, maxEdge = 140, radius = 6))
                .border(1.dp, c.stroke, RoundedCornerShape(26.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { /* keep taps on the card */ }
                .padding(18.dp),
        ) {
            when (prompt) {
                is BrowserPromptState.Alert -> {
                    PromptHeading(prompt.title)
                    if (prompt.message.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        PromptNote(prompt.message)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("OK", primary = true) { vm.answerAlert(prompt.id) }
                    }
                }

                is BrowserPromptState.Button -> {
                    PromptHeading(prompt.title)
                    if (prompt.message.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        PromptNote(prompt.message)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("Cancel", primary = false) {
                            vm.answerButton(prompt.id, confirm = false)
                        }
                        Spacer(Modifier.width(8.dp))
                        PromptTextButton("OK", primary = true) {
                            vm.answerButton(prompt.id, confirm = true)
                        }
                    }
                }

                is BrowserPromptState.Text -> {
                    PromptHeading(prompt.title)
                    if (prompt.message.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        PromptNote(prompt.message)
                    }
                    PromptField(
                        value = textValue,
                        onValueChange = { textValue = it },
                        placeholder = "Type here",
                        onGo = { vm.answerText(prompt.id, textValue) },
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("Cancel", primary = false) { vm.cancelPrompt() }
                        Spacer(Modifier.width(8.dp))
                        PromptTextButton("OK", primary = true) {
                            vm.answerText(prompt.id, textValue)
                        }
                    }
                }

                is BrowserPromptState.Choice -> {
                    PromptHeading(prompt.title)
                    if (prompt.message.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        PromptNote(prompt.message)
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        prompt.options.forEach { option: ChoiceOption ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (option.selected) c.chip else Color.Transparent)
                                    .clickable { vm.answerChoice(prompt.id, option.id) }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    option.label,
                                    color = c.text,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                if (option.selected) {
                                    Text("✓", color = c.accent, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("Cancel", primary = false) { vm.cancelPrompt() }
                    }
                }

                is BrowserPromptState.Auth -> {
                    PromptHeading(prompt.host.ifBlank { "Sign in" })
                    if (prompt.message.isNotBlank() && prompt.message != prompt.host) {
                        Spacer(Modifier.height(6.dp))
                        PromptNote(prompt.message)
                    }
                    PromptField(
                        value = userValue,
                        onValueChange = { userValue = it },
                        placeholder = "Username",
                    )
                    PromptField(
                        value = passValue,
                        onValueChange = { passValue = it },
                        placeholder = "Password",
                        password = true,
                        onGo = { vm.answerAuth(prompt.id, userValue, passValue) },
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("Cancel", primary = false) { vm.cancelPrompt() }
                        Spacer(Modifier.width(8.dp))
                        PromptTextButton("Sign in", primary = true) {
                            vm.answerAuth(prompt.id, userValue, passValue)
                        }
                    }
                }

                is BrowserPromptState.ExternalLink -> {
                    PromptHeading(if (prompt.appName.isNotBlank()) "Open in ${prompt.appName}?"
                        else "Open in another app?")
                    Spacer(Modifier.height(6.dp))
                    PromptNote(prompt.host)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        prompt.url,
                        color = c.muted,
                        fontSize = 10.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("Cancel", primary = false) { vm.cancelPrompt() }
                        Spacer(Modifier.width(8.dp))
                        PromptTextButton("Open", primary = true) {
                            vm.answerExternalLink(prompt.id, open = true)
                        }
                    }
                }

                is BrowserPromptState.ExtensionInstall -> {
                    var useInPrivate by remember(prompt.id) { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (prompt.icon != null) {
                            Image(
                                bitmap = prompt.icon.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(c.chip),
                                contentAlignment = Alignment.Center,
                            ) { Glyph(Ico.puzzle, c.accent, size = 24.dp, strokeWidth = 1.8f) }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            PromptHeading("Add ${prompt.name}?")
                            Text(
                                "This add-on is asking for:",
                                color = c.muted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    prompt.permissions.take(6).forEach { permission ->
                        Text("· $permission", color = c.muted, fontSize = 11.5.sp)
                    }
                    if (prompt.origins.isNotEmpty()) {
                        Text(
                            "· Sites: ${prompt.origins.take(3).joinToString()}",
                            color = c.muted,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (prompt.dataCollectionPermissions.isNotEmpty()) {
                        Text(
                            "· Data: ${prompt.dataCollectionPermissions.take(3).joinToString()}",
                            color = c.muted,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.chip)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArcSwitch(useInPrivate) { useInPrivate = it }
                        Spacer(Modifier.width(10.dp))
                        Text("Run in private browsing", color = c.text, fontSize = 12.5.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("Cancel", primary = false) {
                            vm.answerExtensionInstall(prompt.id, allow = false)
                        }
                        Spacer(Modifier.width(8.dp))
                        PromptTextButton("Add", primary = true) {
                            vm.answerExtensionInstall(prompt.id, allow = true, useInPrivate = useInPrivate)
                        }
                    }
                }

                is BrowserPromptState.File -> {
                    PromptHeading("Choose a file")
                    Spacer(Modifier.height(8.dp))
                    PromptNote("The system file picker is open.")
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PromptTextButton("Cancel", primary = false) { vm.cancelPrompt() }
                    }
                }
            }
        }
    }
}

@Composable
private fun PromptHeading(text: String) {
    val c = LocalArc.current
    Text(
        text,
        color = c.text,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PromptNote(text: String) {
    val c = LocalArc.current
    Text(
        text,
        color = c.muted,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    )
}

@Composable
private fun PromptTextButton(label: String, primary: Boolean, onClick: () -> Unit) {
    val c = LocalArc.current
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) c.accent else c.chip)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (primary) Color.White else c.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PromptField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    password: Boolean = false,
    onGo: (() -> Unit)? = null,
) {
    val c = LocalArc.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.chip)
            .border(1.dp, c.stroke, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = c.muted, fontSize = 13.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = c.text, fontSize = 13.sp),
            cursorBrush = SolidColor(c.accent),
            visualTransformation = if (password) {
                PasswordVisualTransformation()
            } else {
                androidx.compose.ui.text.input.VisualTransformation.None
            },
            keyboardOptions = KeyboardOptions(
                imeAction = if (onGo != null) ImeAction.Go else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onGo = { onGo?.invoke() },
                onDone = { onGo?.invoke() },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/* ----------------------------------------------------------- extension popup */

@Composable
private fun ExtensionPopupSheet(vm: BrowserViewModel) {
    val c = LocalArc.current
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(Ico.puzzle, c.text, size = 17.dp, strokeWidth = 1.8f)
            Spacer(Modifier.width(9.dp))
            Text(
                vm.extensionPopupTitle.ifBlank { "Extension" },
                color = c.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .clickable { vm.closeExtensionPopup() },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(Ico.close, c.muted, size = 14.dp, strokeWidth = 2f)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.hairline))
        val popup = vm.extensionPopup
        if (popup != null) {
            key(popup) {
                AndroidView(
                    factory = { ctx ->
                        GeckoView(ctx).apply {
                            // SurfaceView cannot be animated or layered over
                            // the page's GeckoView; GV's popup example uses a
                            // texture-backed view.
                            setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
                            setBackgroundColor(c.sheet.toArgb())
                            setSession(popup)
                        }
                    },
                    update = { view ->
                        if (view.session !== popup) {
                            view.releaseSession()
                            view.setSession(popup)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun BoxScope.DownloadPromptHost(vm: BrowserViewModel) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val haptics = LocalHapticFeedback.current
    val current = vm.pendingDownload
    var last by remember { mutableStateOf<PendingDownload?>(null) }
    // Keep the last pending file so the popup has content while it animates out.
    if (current != null) last = current
    LaunchedEffect(current?.url) {
        if (current != null && vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    AnimatedVisibility(
        visible = current != null,
        enter = popupEnter(reduceMotion),
        exit = popupExit(reduceMotion),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { vm.cancelDownloadPrompt() },
        ) {
            val pending = last
            if (pending != null) {
                // A pill-sized question in the pill's own footprint: file tile,
                // name and size, a quiet ✕ and the download button.
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp)
                        .fillMaxWidth(0.7f)
                        .height(58.dp)
                        .clip(RoundedCornerShape(29.dp))
                        .background(c.navSurface)
                        .then(rememberGlass(c.navSurface, fps = 15))
                        .border(1.dp, c.stroke, RoundedCornerShape(29.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { /* keep taps on the popup */ }
                        .padding(start = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DownloadFileTile(pending.name, size = 32.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            pending.name,
                            color = c.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            "${if (pending.size > 0) formatBytes(pending.size) else "Unknown size"} · ${pending.host}",
                            color = c.muted,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { vm.cancelDownloadPrompt() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(Ico.close, c.muted, size = 14.dp, strokeWidth = 2f)
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(c.accent)
                            .clickable { vm.confirmDownloadPrompt() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(Ico.download, Color.White, size = 17.dp, strokeWidth = 2f)
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.PopupBlockedHost(vm: BrowserViewModel) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val notice = vm.popupBlocked
    var last by remember { mutableStateOf<PopupNotice?>(null) }
    // Keep the last request so the pill has content while it animates away.
    if (notice != null) last = notice
    // A sheet takes the stage; the request times out and is denied on its own.
    AnimatedVisibility(
        visible = notice != null && vm.overlay == Overlay.None && !vm.fullscreen &&
            !vm.findOpen,
        enter = popupEnter(reduceMotion),
        exit = popupExit(reduceMotion),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            val shown = last
            if (shown != null) {
                // The same footprint as the pill, so it reads as the browser
                // speaking rather than the page.
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp)
                        .fillMaxWidth(0.7f)
                        .height(58.dp)
                        .clip(RoundedCornerShape(29.dp))
                        .background(c.navSurface)
                        .then(rememberGlass(c.navSurface, fps = 15))
                        .border(1.dp, c.stroke, RoundedCornerShape(29.dp))
                        .padding(start = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.chip),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(Ico.tabs, c.iconInk, size = 17.dp, strokeWidth = 1.9f)
                    }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Popup blocked",
                            color = c.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            shown.host,
                            color = c.muted,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        "Allow once",
                        color = c.accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(c.chip)
                            .clickable { vm.answerPopup(shown.id, allow = true) }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { vm.dismissPopupNotice() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(Ico.close, c.muted, size = 14.dp, strokeWidth = 2f)
                    }
                }
            }
        }
    }
}

private data class CtxAction(
    val label: String,
    val icon: List<Path>,
    val onClick: () -> Unit,
)

/**
 * Find in page: a field in the pill's footprint with the match counter and
 * previous/next. It keeps focus and raises the keyboard as it opens, and Gecko
 * highlights every hit and dims the rest of the page while it is up.
 */
@Composable
private fun BoxScope.FindBarHost(vm: BrowserViewModel) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val open = vm.findOpen
    AnimatedVisibility(
        visible = open && vm.overlay == Overlay.None,
        enter = popupEnter(reduceMotion),
        exit = popupExit(reduceMotion),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            val focus = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            val density = LocalDensity.current
            // With edge-to-edge the keyboard is an inset, not a window resize.
            val imeBottom = with(density) { WindowInsets.ime.getBottom(this).toDp() }
            // The field is the reason the bar exists, so it starts focused.
            LaunchedEffect(Unit) {
                runCatching { focus.requestFocus() }
                keyboard?.show()
            }
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp + imeBottom)
                    .fillMaxWidth(0.88f)
                    .widthIn(max = 430.dp)
                    .height(54.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(c.navSurface)
                    .then(rememberGlass(c.navSurface, fps = 20, maxEdge = 170, radius = 6))
                    .border(1.dp, c.stroke, RoundedCornerShape(27.dp))
                    .padding(start = 13.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(Ico.find, c.muted, size = 17.dp, strokeWidth = 1.9f)
                Spacer(Modifier.width(9.dp))
                BasicTextField(
                    value = vm.findQuery,
                    onValueChange = { vm.updateFindQuery(it) },
                    singleLine = true,
                    textStyle = TextStyle(color = c.text, fontSize = 14.sp),
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.findNext() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focus),
                    decorationBox = { inner ->
                        if (vm.findQuery.isEmpty()) {
                            Text("Find in page", color = c.muted, fontSize = 14.sp)
                        }
                        inner()
                    },
                )
                val counter = when {
                    vm.findQuery.isBlank() -> ""
                    vm.findTotal == 0 -> "No results"
                    else -> "${vm.findCurrent}/${vm.findTotal}"
                }
                if (counter.isNotEmpty()) {
                    Text(
                        counter,
                        color = if (vm.findTotal == 0) c.muted else c.text,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp, end = 2.dp),
                    )
                }
                FindButton(Ico.chevronUp, enabled = vm.findTotal > 1) { vm.findPrev() }
                FindButton(Ico.chevronUp, enabled = vm.findTotal > 1, flipped = true) {
                    vm.findNext()
                }
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { vm.closeFind() },
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(Ico.close, c.muted, size = 15.dp, strokeWidth = 2f)
                }
            }
        }
    }
}

@Composable
private fun FindButton(
    icon: List<Path>,
    enabled: Boolean,
    flipped: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalArc.current
    Box(
        Modifier
            .size(31.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(
            icon,
            if (enabled) c.text else c.muted,
            size = 16.dp,
            strokeWidth = 2f,
            modifier = if (flipped) Modifier.rotate(180f) else Modifier,
        )
    }
}

@Composable
private fun BoxScope.SelectionHost(vm: BrowserViewModel, screenW: Dp, screenH: Dp) {
    val c = LocalArc.current
    val haptics = LocalHapticFeedback.current
    val state = vm.selectionState ?: return
    if (vm.overlay != Overlay.None || vm.fullscreen) return
    LaunchedEffect(state) {
        if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    val width = 216.dp
    val maxX = (screenW - width - 8.dp).coerceAtLeast(8.dp)
    val x = (state.x.dp - width / 2).coerceIn(8.dp, maxX)
    val maxY = (screenH - 64.dp).coerceAtLeast(8.dp)
    val y = (state.y.dp + 10.dp).coerceIn(8.dp, maxY)

    Row(
        Modifier
            .offset(x = x, y = y)
            .widthIn(min = 186.dp, max = width)
            .shadow(18.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(c.sheet)
            .then(rememberGlass(c.sheet, fps = 15, maxEdge = 120, radius = 4))
            .border(1.dp, c.stroke, RoundedCornerShape(14.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.canCopy) {
            SelectionAction("Copy", Ico.copy) {
                vm.runSelectionAction(GeckoSession.SelectionActionDelegate.ACTION_COPY)
            }
        }
        if (state.canSelectAll) {
            SelectionAction("Select all", Ico.tabs) {
                vm.runSelectionAction(GeckoSession.SelectionActionDelegate.ACTION_SELECT_ALL)
            }
        }
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .clickable { vm.hideSelection() },
            contentAlignment = Alignment.Center,
        ) {
            Glyph(Ico.close, c.muted, size = 14.dp, strokeWidth = 2f)
        }
    }
}

@Composable
private fun SelectionAction(label: String, icon: List<Path>, onClick: () -> Unit) {
    val c = LocalArc.current
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, c.iconInk, size = 15.dp, strokeWidth = 1.9f)
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            color = c.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun BoxScope.ContextMenuHost(vm: BrowserViewModel, screenW: Dp, screenH: Dp) {
    val c = LocalArc.current
    val ctx = vm.contextMenu ?: return
    // A long-press should feel like one: the sheet and the buzz land together.
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(ctx) {
        if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    val actions = contextActions(vm, ctx)
    if (actions.isEmpty()) return
    val width = 248.dp
    val estimated = 46.dp + 40.dp * actions.size.toFloat()
    val maxX = (screenW - width - 8.dp).coerceAtLeast(8.dp)
    val maxY = (screenH - estimated - 8.dp).coerceAtLeast(8.dp)
    val x = ctx.x.dp.coerceIn(8.dp, maxX)
    val y = ctx.y.dp.coerceIn(8.dp, maxY)

    Box(
        Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { vm.dismissContextMenu() },
    ) {
        Column(
            Modifier
                .offset(x = x, y = y)
                .widthIn(min = 198.dp, max = width)
                .shadow(20.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(c.sheet)
                .then(rememberGlass(c.sheet, fps = 15, maxEdge = 120, radius = 4))
                .border(1.dp, c.stroke, RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { /* keep taps inside */ }
                .padding(6.dp),
        ) {
            Text(
                ctx.head,
                color = c.muted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 7.dp, bottom = 6.dp),
            )
            actions.forEach { action ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { action.onClick() }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(action.icon, c.muted, size = 17.dp, strokeWidth = 1.8f)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        action.label,
                        color = c.text,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun contextActions(vm: BrowserViewModel, ctx: ContextMenuState): List<CtxAction> = buildList {
    if (ctx.isImage) {
        val src = ctx.src ?: ctx.link ?: return@buildList
        add(CtxAction("Open image", Ico.open) {
            vm.dismissContextMenu()
            vm.openInNewTab(src)
        })
        add(CtxAction("Save image", Ico.download) {
            vm.downloadLink(src, ctx.head, ctx.x, ctx.y)
        })
        add(CtxAction("Copy image address", Ico.link) {
            vm.dismissContextMenu()
            vm.copyText(src, "Image address copied")
        })
        add(CtxAction("Share image", Ico.share) {
            vm.dismissContextMenu()
            vm.shareText(src)
        })
        return@buildList
    }
    val link = ctx.link ?: ctx.src ?: return@buildList
    add(CtxAction("Open link", Ico.open) {
        vm.dismissContextMenu()
        vm.submit(link)
    })
    add(CtxAction("Open in new tab", Ico.tabs) {
        vm.dismissContextMenu()
        vm.openInNewTab(link)
    })
    add(CtxAction("Download link", Ico.download) {
        vm.downloadLink(link, null, ctx.x, ctx.y)
    })
    add(CtxAction("Copy link", Ico.link) {
        vm.dismissContextMenu()
        vm.copyText(link, "Link copied")
    })
    add(CtxAction("Share link", Ico.share) {
        vm.dismissContextMenu()
        vm.shareText(link)
    })
}

@Composable
private fun BoxScope.DownloadFlightLayer(vm: BrowserViewModel, screenW: Dp, screenH: Dp) {
    val flight = vm.flight ?: return
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val progress = remember(flight.id) { Animatable(0f) }
    LaunchedEffect(flight.id) {
        try {
            progress.animateTo(1f, spatialSpring(reduceMotion))
        } finally {
            // Clear the flight even if the animation is cut short, or the chip would
            // never come back.
            vm.finishFlight(flight.id)
        }
    }
    val t = progress.value
    val targetX = screenW.value - 6f - 23f
    val targetY = screenH.value - 24f - 23f
    val startX = (flight.startX ?: targetX).coerceAtLeast(6f)
    val startY = (flight.startY ?: targetY).coerceAtLeast(6f)
    val controlX = startX + (targetX - startX) * 0.46f
    val controlY = minOf(startY, targetY) - 34f
    val inv = 1f - t
    val cx = inv * inv * startX + 2f * inv * t * controlX + t * t * targetX
    val cy = inv * inv * startY + 2f * inv * t * controlY + t * t * targetY
    val side = when {
        t < 0.16f -> 42f
        t < 0.56f -> lerpF(42f, 50f, (t - 0.16f) / 0.40f)
        else -> lerpF(50f, 46f, (t - 0.56f) / 0.44f)
    }
    val radius = when {
        t < 0.16f -> 12f
        t < 0.56f -> lerpF(12f, 15f, (t - 0.16f) / 0.40f)
        else -> lerpF(15f, 23f, (t - 0.56f) / 0.44f)
    }
    val fade = when {
        t < 0.16f -> t / 0.16f
        t < 0.9f -> 1f
        else -> lerpF(1f, 0.9f, (t - 0.9f) / 0.1f)
    }
    val scale = when {
        t < 0.16f -> lerpF(0.62f, 1f, t / 0.16f)
        t < 0.56f -> lerpF(1f, 1.04f, (t - 0.16f) / 0.40f)
        else -> lerpF(1.04f, 1f, (t - 0.56f) / 0.44f)
    }
    val kind = fileKindOf(flight.name)
    val shape = RoundedCornerShape(radius.dp)
    Box(
        Modifier
            .offset(x = (cx - side / 2f).dp, y = (cy - side / 2f).dp)
            .size(side.dp)
            .graphicsLayer {
                alpha = fade
                scaleX = scale
                scaleY = scale
            }
            .shadow(20.dp, shape)
            .clip(shape)
            .background(c.sheet)
            .then(rememberGlass(c.sheet, fps = 15, maxEdge = 96, radius = 4))
            .border(1.dp, c.stroke, shape),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(1.dp)
                .clip(RoundedCornerShape((radius - 1f).dp))
                .background(fileTileBg(kind)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                downKindLabel(flight.name),
                color = fileTileInk(kind),
                fontSize = (side * 0.238f).sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.3.sp,
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = listOf(Color.White.copy(alpha = 0.5f), Color.Transparent),
                        start = Offset.Zero,
                        end = Offset(160f, 60f),
                    )
                )
                .alpha(0.55f)
        )
    }
}

private fun lerpF(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction

/* ------------------------------------------------------------- nav pill */

/** Isolated leaf so 30fps frost updates do not recompose the whole pill. */
@Composable
private fun PillFrostImage(frost: State<ImageBitmap?>, tint: Color) {
    val bitmap = frost.value
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().background(tint))
    }
}

@Composable
private fun BoxScope.NavPill(
    vm: BrowserViewModel,
    screenW: Dp,
    /** Menu is the morphing surface (stays true while it collapses). */
    menuMorph: Boolean,
    searchMode: Boolean,
    /** Search is the morphing surface (stays true while it collapses). */
    searchMorph: Boolean,
    searchBottom: Dp,
    searchX: Dp,
    visible: Boolean,
    /** Chrome hidden (immersive); gates MorphWaveLoader. */
    immersive: Boolean,
    /** Pre-blurred page pixels under the capsule, drawn inside the glass. */
    frost: State<ImageBitmap?>?,
    /** Site accent used for the underglow bloom. */
    glow: Color?,
    /** Reports the capsule's place in the window so it can be read back. */
    onBounds: (Rect) -> Unit,
    /** The single hoisted morph progress shared with the sheet. */
    progress: Animatable<Float, AnimationVector1D>,
    /** Shared tab-stack progress, scrubbed by a swipe-up on the tab icon. */
    tabsProgress: Animatable<Float, AnimationVector1D>? = null,
    /** Pill drag-up owns `p` only while no sheet is open. */
    scrubEnabled: Boolean = false,
    /** Reports the surface the drag would open plus the scrubbed p. */
    onScrub: (Overlay?, Float) -> Unit = { _, _ -> },
    /** Release: true opens the previewed surface, false settles back to pill. */
    onScrubEnd: (Boolean) -> Unit = {},
) {
    val c = LocalArc.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val reduceMotion = rememberReduceMotion()
    val haptics = LocalHapticFeedback.current
    val tab = vm.activeTab
    val compact = vm.compactPill && !menuMorph && !searchMorph
    val privatePurple = Color(0xFF9059FF)

    // The capsule leans a few dp toward the gesture and springs back, so the
    // navbar feels like it is being pulled rather than just read.
    // iOS-style "no history" shake, the same shape as a wrong-password field.
    val shakeX = remember { Animatable(0f) }
    val shakeScope = rememberCoroutineScope()
    val shakePx = with(density) { 10.dp.toPx() }
    val shake: () -> Unit = {
        if (!reduceMotion) {
            shakeScope.launch {
                shakeX.snapTo(0f)
                shakeX.animateTo(
                    0f,
                    androidx.compose.animation.core.keyframes {
                        durationMillis = 360
                        shakePx at 60
                        -shakePx at 120
                        shakePx * 0.6f at 180
                        -shakePx * 0.6f at 240
                        shakePx * 0.3f at 300
                        0f at 360
                    },
                )
                shakeX.snapTo(0f)
            }
        }
    }
    val backSwipe: () -> Unit = {
        if (tab?.canGoBack == true) {
            vm.navGesture(forward = false)
            if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        } else {
            // Nothing to go back to: the shake is the message, the tick is
            // the acknowledgement.
            shake()
            if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    val forwardSwipe: () -> Unit = {
        if (tab?.canGoForward == true) {
            vm.navGesture(forward = true)
            if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        } else {
            shake()
            if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    // Swipe-up scrub: the finger drives the tab stack open, and letting go
    // before the swipe threshold springs it shut again.
    var tabPullDy by remember { mutableFloatStateOf(0f) }
    var tabScrubActive by remember { mutableStateOf(false) }
    var tabLastAt by remember { mutableStateOf(0L) }
    var tabVelocity by remember { mutableFloatStateOf(0f) }
    val tabPullThreshold = with(density) { 170.dp.toPx() }
    val onTabDrag: (Offset) -> Unit = { d ->
        if (tabsProgress != null && vm.overlay == Overlay.None && vm.tabs.isNotEmpty()) {
            if (!tabScrubActive) {
                tabLastAt = SystemClock.uptimeMillis()
                tabVelocity = 0f
                vm.tabReleaseVelocity = 0f
            }
            val now = SystemClock.uptimeMillis()
            val dt = (now - tabLastAt).coerceAtLeast(1L)
            // Smoothed finger velocity (px/s, negative = upward).
            tabVelocity = tabVelocity * 0.6f + (d.y / dt * 1000f) * 0.4f
            tabLastAt = now
            tabPullDy = (tabPullDy + d.y).coerceAtMost(0f)
            val pull = (-tabPullDy / tabPullThreshold).coerceIn(0f, 1f)
            if (pull > 0.02f) {
                tabScrubActive = true
                vm.tabsScrubbing = true
                shakeScope.launch { tabsProgress?.snapTo(pull) }
            }
        }
    }
    val onTabDragEnd: () -> Unit = {
        if (tabScrubActive) {
            // The discrete swipe-up (if recognized) has already set the
            // overlay; otherwise settle the stack back down.
            val opened = vm.overlay == Overlay.Tabs
            // Progress units per second (upward finger = positive).
            val release = (-tabVelocity / tabPullThreshold).coerceIn(-12f, 12f)
            if (opened) {
                // Swipe-up into the switcher: overlay's LaunchedEffect springs
                // tabsProgress from the scrubbed value to 1 - never a snap -
                // and picks up this release velocity.
                vm.tabReleaseVelocity = release.coerceAtLeast(0f)
            } else {
                // Card pull from the main page: select the pulled tab, then let
                // the hero morph complete before the switcher unmounts.
                // Closing the overlay early makes the page appear to unload
                // instead of growing out of the card.
                val id = pullTabId
                if (id != null) {
                    vm.selectTabPrepared(id)
                }
                shakeScope.launch {
                    tabsProgress?.animateTo(
                        0f,
                        spatialSpring(reduceMotion),
                        initialVelocity = release,
                    )
                    vm.tabsScrubbing = false
                    vm.closeOverlay()
                }
            }
            tabScrubActive = false
            tabPullDy = 0f
        }
    }

    // When a card pull morph finishes (tabsProgress returns to 0), release the
    // switcher so the page shows cleanly. Kept as a separate effect so the hero
    // can complete its spring before the switcher unmounts.
    LaunchedEffect(Unit) {
        snapshotFlow { tabsProgress.value }
            .collect { value ->
                if (value <= 0.01f && vm.tabsScrubbing) {
                    vm.tabsScrubbing = false
                }
            }
    }

    // The one hoisted progress: taps, drags and back all write it. menuMorph /
    // searchMorph stay true while the sheet collapses, so the same p plays the
    // close as well as the open.
    val p = progress.value

    val style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
    val measured = remember(vm.domain, style) {
        measurer.measure(vm.domain, style).size.width
    }
    val chipWidth = (measured / density.density).dp + 24.dp
    val maxChip = screenW * 0.58f
    val minChip = 84.dp.coerceAtMost(maxChip)

    // The compact <-> full resize is not an overlay morph, so it keeps its own
    // spring. The menu/search morph never uses animateDpAsState: its rect is the
    // pill's home rect and the sheet is driven by the shared p.
    val pillSpring: androidx.compose.animation.core.FiniteAnimationSpec<androidx.compose.ui.unit.Dp> =
        if (reduceMotion) androidx.compose.animation.core.snap<androidx.compose.ui.unit.Dp>()
        else androidx.compose.animation.core.spring(
            dampingRatio = Motion.SPATIAL_DAMPING,
            stiffness = Motion.SPATIAL_STIFFNESS,
        )
    val restW by animateDpAsState(
        if (compact) chipWidth.coerceIn(minChip, maxChip) else screenW * 0.7f,
        pillSpring,
        label = "pillW",
    )
    val restH by animateDpAsState(if (compact) 34.dp else 58.dp, pillSpring, label = "pillH")
    val restBottom by animateDpAsState(if (compact) 9.dp else 18.dp, pillSpring, label = "pillBottom")

    val w = if (menuMorph || searchMorph) screenW * 0.7f else restW
    val h = if (menuMorph || searchMorph) 58.dp else restH
    val bottom = if (menuMorph || searchMorph) 18.dp else restBottom

    val pillAlpha by animateFloatAsState(
        if (vm.plusChooserOpen) 0f else (if (visible) 1f else 0f),
        tween(160),
        label = "pillAlpha",
    )
    // Search hands the full pill over to a 58dp glyph circle pinned to the
    // sheet's top-right: full pill for p<0.5, circle for p>=0.5. On close the
    // pill only comes back as the sheet is almost gone, so no glyph flies.
    val homeAlpha = pillAlpha * if (searchMorph) searchPillAlpha(p) else 1f
    val circleAlpha = if (searchMode) {
        // Hand the glyph back to the sheet's own badge over the last 15% so the
        // settled sheet is the only thing drawing the toggle.
        pillAlpha * searchCircleAlpha(p) * (1f - crossfadeIn(p, 0.85f, 1f))
    } else {
        0f
    }
    // Menu icons crossfade on the same p; the chevron follows it too.
    val mainAlpha = if (menuMorph) mainIconAlpha(p) else 1f
    val menuAlpha = if (menuMorph) menuIconAlpha(p) else 0f
    // Close: pill bg/frost restores EARLY before p=0 (not at the very end).
    val menuOpen = vm.overlay == Overlay.Menu
    val restorePillBgEarly = menuMorph && !menuOpen && p < 0.15f

    // Keep the last accent so the underglow fades out on an empty tab instead
    // of snapping off.
    var lastGlow by remember { mutableStateOf<Color?>(null) }
    if (glow != null) lastGlow = glow
    val glowAlpha by animateFloatAsState(if (glow != null) 1f else 0f, tween(240), label = "pillGlow")

    // In the menu the pill stays visible as a capsule in the sheet's base:
    // chip fill and a hairline stroke, handed over slowly. The search pill
    // keeps its glass until it fades, so no glyph is ever drawn on bare page.
    val capsuleBg by animateColorAsState(
        when {
            // Menu close: restore pill bg/frost a bit EARLY, before p=0 ends
            // (no brief gap; `menuMorph` until p<0.001; no separate timer).
            menuMorph && !restorePillBgEarly -> Color.Transparent
            vm.tabs.isEmpty() && !searchMorph -> Color.Transparent
            else -> c.navSoft
        },
        // No separate color timer; horiZen pill unchanged.
        androidx.compose.animation.core.snap(),
        label = "pillBg",
    )
    val capsuleStroke by animateColorAsState(
        if ((menuMorph && !restorePillBgEarly) || (searchMorph && p >= 0.5f)) Color.Transparent else c.stroke,
        androidx.compose.animation.core.snap(),
        label = "pillStroke",
    )

    if (homeAlpha > 0.001f || scrubEnabled) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottom)
                .width(w)
                .height(h)
                .alpha(homeAlpha)
                // Gesture lean: a few dp toward the swipe, spring back on end.
                .graphicsLayer {
                    // Only the no-history shake moves the pill; a per-drag lean
                    // distorted hit-testing and broke gesture recognition.
                    translationX = shakeX.value
                }
                .onGloballyPositioned { onBounds(it.boundsInWindow()) },
        ) {
        // MorphWaveLoader is 48dp, white, centered on the outer (unclipped) pill
        // layer; it replaces LoadingGlow. `active` preserves pipLoading +
        // overlay==None + !immersive + !fullscreen + visible + non-empty-tab.
        MorphWaveLoader(
            active = vm.pipLoading &&
                vm.activeTab != null &&
                vm.tabs.isNotEmpty() &&
                vm.overlay == Overlay.None &&
                !immersive &&
                !vm.fullscreen &&
                visible &&
                !compact,
            modifier = Modifier.align(Alignment.Center),
            color = Color.White,
        )
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(h / 2))
                .background(capsuleBg)
                .border(1.dp, capsuleStroke, RoundedCornerShape(h / 2))
                // Pill drag-up: the finger scrubs the SAME p the sheet morph
                // uses, previewing the surface the touched third will open.
                // Runs on the Initial pass so a committed drag consumes the
                // moves and the button underneath never also clicks.
                .then(
                    if (scrubEnabled && !compact) {
                        Modifier.pointerInput(scrubEnabled) {
                            val startSlop = 10.dp.toPx()
                            val distance = 260.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial,
                                )
                                // Only the middle (search) and right (menu)
                                // thirds morph; the left third keeps its own
                                // tab/history gesture untouched.
                                val target = when {
                                    down.position.x < size.width / 3f -> null
                                    down.position.x < size.width * 2f / 3f -> Overlay.Search
                                    else -> Overlay.Menu
                                }
                                if (target == null) return@awaitEachGesture
                                var dx = 0f
                                var dy = 0f
                                var scrubbing = false
                                val tracker = VelocityTracker()
                                tracker.addPosition(down.uptimeMillis, down.position)
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes
                                        .firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val move = change.position - change.previousPosition
                                    dx += move.x
                                    dy += move.y
                                    tracker.addPosition(
                                        change.uptimeMillis,
                                        change.position,
                                    )
                                    if (!scrubbing && -dy > startSlop &&
                                        -dy > abs(dx) * 1.2f
                                    ) {
                                        scrubbing = true
                                        onScrub(target, 0f)
                                    }
                                    if (scrubbing) {
                                        change.consume()
                                        onScrub(
                                            target,
                                            pillScrubProgress(-dy, distance),
                                        )
                                    }
                                }
                                if (scrubbing) {
                                    val vUp = -tracker.calculateVelocity().y
                                    onScrubEnd(
                                        shouldCommitPill(
                                            pillScrubProgress(-dy, distance),
                                            vUp,
                                        )
                                    )
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                )
                .then(if (compact) Modifier.clickable { vm.expandPill() } else Modifier),
        ) {
            // Frosted glass: the page snapshot is the capsule's fill, with a
            // tint on top so the glyphs stay legible.
            if (frost != null) PillFrostImage(frost, c.navFrost)
            // Very subtle site accent, pinned to the bottom edge of the glass
            // rather than blooming around the whole capsule.
            val accentGlow = lastGlow
            if (accentGlow != null && glowAlpha > 0.01f &&
                !searchMorph && !menuMorph
            ) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(9.dp)
                        .drawBehind {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        accentGlow.copy(alpha = 0.16f * glowAlpha),
                                    ),
                                    startY = 0f,
                                    endY = size.height,
                                ),
                            )
                        },
                )
            }
            // The icon sets crossfade on the same p; the chevron follows it.
            // Both read p inside graphicsLayer, so the hand-off costs a draw.
            // Condense mode is no longer instant: p-driven content crossfade +
            // spring; the `restW/H/Bottom` resize spring is kept (fine).
            androidx.compose.animation.Crossfade(
                targetState = compact,
                animationSpec = if (reduceMotion) {
                    androidx.compose.animation.core.snap()
                } else {
                    spatialSpring()
                },
                label = "condense",
            ) { isCompact ->
                if (isCompact) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (vm.pipLoading) "Loading..." else vm.domain,
                        color = c.text,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            } else {
                if (mainAlpha > 0.001f) {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = if (menuMorph) mainIconAlpha(progress.value) else 1f }
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val tabsOrEmpty = vm.overlay == Overlay.Tabs || vm.tabs.isEmpty()
                        PillButton(
                            onClick = { if (tabsOrEmpty) vm.openHistory() else vm.toggleTabs() },
                            onSwipeUp = { if (!tabsOrEmpty) vm.openTabs() },
                            onDragDelta = onTabDrag,
                            onDragEnd = onTabDragEnd,
                        ) {
                            val iconKey: Any = when {
                                tabsOrEmpty -> "clock"
                                tab == null || tab.isHome || tab.url.isBlank() -> "tabs"
                                else -> tab.id
                            }
                            // Tab switch: the outgoing icon slides off behind
                            // while the incoming one slides in, like the Google
                            // account switcher.
                            AnimatedContent(
                                targetState = iconKey,
                                transitionSpec = {
                                    val slide: androidx.compose.animation.core.FiniteAnimationSpec<androidx.compose.ui.unit.IntOffset> =
                                        if (reduceMotion) {
                                            androidx.compose.animation.core.snap()
                                        } else {
                                            androidx.compose.animation.core.spring(
                                                dampingRatio = Motion.SPATIAL_DAMPING,
                                                stiffness = Motion.SPATIAL_STIFFNESS,
                                            )
                                        }
                                    val scaleSpec: androidx.compose.animation.core.FiniteAnimationSpec<Float> =
                                        if (reduceMotion) {
                                            androidx.compose.animation.core.snap()
                                        } else {
                                            androidx.compose.animation.core.spring(
                                                dampingRatio = Motion.SPATIAL_DAMPING,
                                                stiffness = Motion.SPATIAL_STIFFNESS,
                                            )
                                        }
                                    val fade: androidx.compose.animation.core.FiniteAnimationSpec<Float> =
                                        if (reduceMotion) {
                                            androidx.compose.animation.core.snap()
                                        } else {
                                            tween(150)
                                        }
                                    (slideInHorizontally(animationSpec = slide) { it / 3 } +
                                        fadeIn(animationSpec = fade) +
                                        scaleIn(initialScale = 0.7f, animationSpec = scaleSpec)) togetherWith
                                        (slideOutHorizontally(animationSpec = slide) { -it / 3 } +
                                            fadeOut(animationSpec = fade) +
                                            scaleOut(targetScale = 0.7f, animationSpec = scaleSpec))
                                },
                                label = "pillTabIcon",
                            ) { key ->
                                when (key) {
                                    "clock" -> Glyph(Ico.clock, c.text, size = 21.dp, strokeWidth = 2.1f)
                                    "tabs" -> Glyph(Ico.tabs, c.iconInk, size = 21.dp, strokeWidth = 2.1f)
                                    else -> {
                                        val t = tab
                                        SiteFavicon(
                                            host = BrowserViewModel.hostOf(t?.url.orEmpty()),
                                            letter = if (t == null) "A" else hostLetter(t),
                                            size = 24.dp,
                                        )
                                    }
                                }
                            }
                        }
                        PillButton(
                            onClick = { vm.openSearch() },
                            onLongClick = {
                                vm.plusChooserOpen = true
                                android.util.Log.d("HZ", "plus long press -> chooser shown")
                            },
                            onSwipeUp = { vm.openSearch() },
                            // Swipe-down dismiss is only for Menu and Search.
                            onSwipeDown = if (menuMorph || searchMorph) ({ vm.closeOverlay() }) else null,
                            onSwipeLeft = { if (vm.tabs.size > 1) { vm.switchTab(1); if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress) } },
                            onSwipeRight = { if (vm.tabs.size > 1) { vm.switchTab(-1); if (vm.hapticFeedback) haptics.performHapticFeedback(HapticFeedbackType.LongPress) } },
                        ) {
                            // Boolean gate: the rotation itself is read in the
                            // draw phase, so the pill doesn't recompose per
                            // frame of the pull.
                            val pulling by remember {
                                androidx.compose.runtime.derivedStateOf { vm.pullRefresh > 0f }
                            }
                            if (pulling) {
                                // Pull-to-refresh: the plus becomes a reload
                                // icon that turns with the pull.
                                Glyph(
                                    Ico.refresh,
                                    c.text,
                                    size = 24.dp,
                                    strokeWidth = 2.2f,
                                    modifier = Modifier.graphicsLayer {
                                        rotationZ = 270f * vm.pullRefresh
                                        alpha = 0.45f + 0.55f * vm.pullRefresh
                                    },
                                )
                            } else if (vm.pipLoading) {
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    repeat(3) { index ->
                                        val phase = ((System.currentTimeMillis() / 300f + index * 0.33f) % 1f)
                                        val bump = (1f - abs(phase - 0.5f) * 2f).coerceIn(0f, 1f)
                                        Box(
                                            Modifier
                                                .size(5.dp)
                                                .clip(CircleShape)
                                                .background(c.accent.copy(alpha = 0.3f + 0.7f * bump))
                                        )
                                    }
                                }
                            } else if (vm.activeTabIsPrivate) {
                                Glyph(Ico.mask, privatePurple, size = 24.dp, strokeWidth = 2.2f)
                            } else {
                                Glyph(Ico.plus, c.text, size = 24.dp, strokeWidth = 2.2f)
                            }
                        }
                        PillButton(
                            onClick = { vm.toggleMenu() },
                            onSwipeUp = { vm.openMenu() },
                            // Swipe-down dismiss is only for Menu and Search.
                            onSwipeDown = if (menuMorph || searchMorph) ({ vm.closeOverlay() }) else null,
                            // Swipe right goes back, swipe left goes forward -
                            // the page moves the way the finger does.
                            onSwipeLeft = forwardSwipe,
                            onSwipeRight = backSwipe,
                            strictHorizontal = true,
                        ) {
                            Glyph(Ico.chevronUp, c.text, size = 24.dp, strokeWidth = 2.2f)
                        }
                    }
                }
                if (menuAlpha > 0.001f) {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = menuIconAlpha(progress.value) }
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PillButton(
                            onClick = { vm.openExtensionMenu() },
                        ) { Glyph(Ico.puzzle, c.text, size = 24.dp, strokeWidth = 1.9f) }
                        PillButton(
                            onClick = { vm.openSettings() },
                        ) {
                            Glyph(Ico.cog, c.text, size = 24.dp, strokeWidth = 1.9f)
                        }
                        PillButton(
                            onClick = { vm.toggleMenu() },
                            onSwipeUp = { vm.openMenu() },
                            onSwipeDown = { vm.closeOverlay() },
                            // Swipe right goes back, swipe left goes forward -
                            // the page moves the way the finger does.
                            onSwipeLeft = forwardSwipe,
                            onSwipeRight = backSwipe,
                            strictHorizontal = true,
                        ) {
                            Glyph(Ico.chevronUp, c.text, size = 24.dp, strokeWidth = 2.2f,
                                modifier = Modifier.graphicsLayer { rotationZ = chevronAngle(progress.value) })
                        }
                    }
                }
            }
                }
        }
    }
    }
    // 58dp private-search glyph circle pinned to the sheet's top-right. It is
    // the private toggle the sheet's own badge takes over once settled.
    if (circleAlpha > 0.001f) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .offset(x = searchX)
                .padding(bottom = searchBottom)
                .size(58.dp)
                .alpha(circleAlpha)
                .clip(CircleShape)
                .background(c.navSoft)
                .border(1.dp, c.stroke, CircleShape)
                .then(Modifier.swipeActions(onDown = { vm.closeOverlay() }))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    vm.updatePendingPrivateSearch(!vm.pendingPrivateSearch)
                    if (vm.hapticFeedback) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Glyph(
                Ico.mask,
                if (vm.pendingPrivateSearch) privatePurple else c.text,
                size = 24.dp,
                strokeWidth = 2.2f,
            )
        }
    }
}

private fun hostLetter(tab: TabInfo): String {
    val host = BrowserViewModel.hostOf(tab.url)
    return host.firstOrNull { it.isLetterOrDigit() }?.toString() ?: "A"
}



