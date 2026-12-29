package com.example.geckobrowser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geckobrowser.BrowserViewModel
import com.example.geckobrowser.TabInfo
import kotlinx.coroutines.launch

private fun accentFor(host: String): Color = when {
    host.contains("youtube") -> Color(0xFFFF0033)
    host.contains("github") -> Color(0xFF24292F)
    host.contains("google") || host.contains("gmail") -> Color(0xFFD93B30)
    host.contains("mozilla") -> Color(0xFFFF7A59)
    host.contains("duckduckgo") -> Color(0xFFDE5833)
    host.contains("example") -> Color(0xFF7AA2B8)
    else -> Color(0xFF2F5C69)
}

@Composable
fun TabSwitcher(
    vm: BrowserViewModel,
    modifier: Modifier = Modifier,
    /** Blurred snapshot of the live page, captured when the carousel opens. */
    frost: ImageBitmap? = null,
    /** Reports each card's preview bounds for the page-to-card hero. */
    onCardBounds: ((Long, androidx.compose.ui.geometry.Rect) -> Unit)? = null,
    /** Downward card pull 0..1, so the page grows under the finger. */
    onCardPull: ((Long, Float) -> Unit)? = null,
    /** The pull was released or cancelled without committing. */
    onCardPullCancel: (() -> Unit)? = null,
    /** Commit the pull: select the tab and animate the hero to full screen. */
    onCardPullCommit: ((Long) -> Unit)? = null,
) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val tabs = vm.tabs
    val state = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val activeIndex = tabs.indexOfFirst { it.id == vm.activeId }.coerceAtLeast(0)
    // Which carousel card is nearest the viewport centre; the stack fans out
    // from it while you scroll.
    val centerIndex by remember {
        androidx.compose.runtime.derivedStateOf {
            val info = state.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull {
                kotlin.math.abs(it.offset + it.size / 2 - center)
            }?.index ?: activeIndex
        }
    }
    var grid by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    // Card pull-to-page state (horizontal fan only).
    var pullTabId by remember { mutableStateOf<Long?>(null) }
    var pullAmount by remember { mutableFloatStateOf(0f) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    // Focused-card resize + slide-down transition on view switches.
    var animKey by remember { mutableIntStateOf(0) }
    val focusAnim = remember { Animatable(0f) }
    LaunchedEffect(animKey) {
        if (animKey == 0) return@LaunchedEffect
        focusAnim.snapTo(0f)
        focusAnim.animateTo(1f, spatialSpring(reduceMotion))
    }
    // The view switcher belongs to real pages only, never an empty tab.
    val activeEmpty = vm.activeTab?.isHome != false

    LaunchedEffect(vm.overlay) {
        if (vm.overlay == com.example.geckobrowser.Overlay.Tabs) state.scrollToItem(activeIndex)
    }
    LaunchedEffect(grid) {
        // Returning to the carousel must bring the focused tab straight back
        // into view, without an animated scroll jump.
        if (!grid) state.scrollToItem(activeIndex)
    }

    ScreenHaze(enabled = LocalFrost.current && frost != null) {
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .then(if (frost == null) Modifier.background(c.switcherBg) else Modifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { vm.closeOverlay() }
    ) {
        if (frost != null) {
            Image(
                bitmap = frost,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().hazeBackdrop(),
            )
            Box(Modifier.fillMaxSize().background(c.switcherBg.copy(alpha = 0.72f)))
        }

        val cardWidth = if (grid) (maxWidth - 48.dp) / 2f else maxWidth * 0.88f
        if (grid) {
            // Keep private tabs contiguous. The focused tab leads its group;
            // if it is private, the whole PRIVATE group leads the grid.
            val focused = tabs.firstOrNull { it.id == vm.activeId }
            val others = tabs.filter { it.id != vm.activeId }
            val privates = others.filter { vm.isPrivateTab(it.id) }
            val normals = others.filter { !vm.isPrivateTab(it.id) }
            val entries = buildList<TabInfo?> {
                when {
                    focused != null && vm.isPrivateTab(focused.id) -> {
                        add(null)
                        add(focused)
                        addAll(privates)
                        addAll(normals)
                    }
                    focused != null -> {
                        add(focused)
                        addAll(normals)
                        if (privates.isNotEmpty()) {
                            add(null)
                            addAll(privates)
                        }
                    }
                    else -> {
                        addAll(normals)
                        if (privates.isNotEmpty()) {
                            add(null)
                            addAll(privates)
                        }
                    }
                }
            }
            Box(Modifier.fillMaxSize().padding(top = 56.dp, bottom = 76.dp)) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 0.dp, bottom = 16.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                gridItems(entries, key = { it?.id ?: -1L }, span = { GridItemSpan(if (it == null) 2 else 1) }) { entry ->
                    if (entry == null) {
                        Text(
                            "PRIVATE",
                            color = Color(0xFF9059FF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                        )
                    } else {
                        val tab = entry
                        TabCard(
                            vm = vm,
                            tab = tab, active = tab.id == vm.activeId, width = cardWidth,
                            grid = true, selecting = selecting, selected = tab.id in selected,
                            focusProgress = if (tab.id == vm.activeId && animKey > 0) {
                                focusAnim.value
                            } else {
                                1f
                            },
                            onSelect = {
                                if (selecting) {
                                    selected = if (tab.id in selected) selected - tab.id else selected + tab.id
                                } else if (tab.id == vm.activeId) vm.closeOverlay() else vm.selectTab(tab.id)
                            },
                            onClose = { vm.closeTab(tab.id) },
                            onToggleSelect = {
                                selecting = true
                                selected = if (tab.id in selected) selected - tab.id else selected + tab.id
                            },
                            onSwipeStart = {},
                            onBounds = { rect -> onCardBounds?.invoke(tab.id, rect) },
                        )
                    }
                }
            }
                // Thin 3dp scrollbar; only drawn when the grid actually overflows.
                val info = gridState.layoutInfo
                val total = info.totalItemsCount
                val visible = info.visibleItemsInfo.size
                if (total > visible && visible > 0) {
                    val thumbFraction = (visible.toFloat() / total).coerceIn(0.08f, 1f)
                    val progress = (gridState.firstVisibleItemIndex.toFloat() /
                        (total - visible).coerceAtLeast(1)).coerceIn(0f, 1f)
                    Canvas(
                        Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(3.dp).padding(vertical = 8.dp),
                    ) {
                        val thumbH = size.height * thumbFraction
                        drawRoundRect(
                            color = c.muted.copy(alpha = 0.45f),
                            topLeft = Offset(0f, progress * (size.height - thumbH)),
                            size = Size(size.width, thumbH),
                            cornerRadius = CornerRadius(1.5.dp.toPx()),
                        )
                    }
                }
            }
        } else if (vm.verticalTabStack) {
            // Experimental vertical stack: overlapping cards in a LazyColumn.
            // Vertical scrolling owns drags, so cards dismiss left/right.
            val stackCardH = maxHeight * 0.56f
            val stackSide = (maxHeight - stackCardH) / 2f
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = maxWidth * 0.06f,
                    end = maxWidth * 0.06f,
                    top = stackSide,
                    bottom = stackSide + 90.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(-stackCardH * 0.52f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                itemsIndexed(tabs, key = { _, tab -> tab.id }) { index, tab ->
                    TabCard(
                        vm = vm,
                        tab = tab, active = tab.id == vm.activeId, width = cardWidth,
                        stackDistance = kotlin.math.abs(index - centerIndex),
                        cardHeight = stackCardH,
                        verticalStack = true,
                        grid = false, selecting = selecting, selected = tab.id in selected,
                        focusProgress = 1f,
                        onSelect = {
                            if (selecting) {
                                selected = if (tab.id in selected) selected - tab.id else selected + tab.id
                            } else if (tab.id == vm.activeId) vm.closeOverlay() else vm.selectTab(tab.id)
                        },
                        onClose = { vm.closeTab(tab.id) },
                        onToggleSelect = {
                            selecting = true
                            selected = if (tab.id in selected) selected - tab.id else selected + tab.id
                        },
                        onSwipeStart = {},
                        onBounds = { rect -> onCardBounds?.invoke(tab.id, rect) },
                    )
                }
            }
        } else {
            // iOS Safari fan: horizontal cards, the active one centred with its
            // neighbours peeking in from both edges. Symmetric padding plus
            // scrollToItem(activeIndex) is what centres it.
            LazyRow(
                state = state,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = maxWidth * 0.06f,
                    end = maxWidth * 0.06f,
                    top = 26.dp,
                    bottom = 76.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(-cardWidth * 0.26f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(tabs, key = { _, tab -> tab.id }) { index, tab ->
                    TabCard(
                        vm = vm,
                        tab = tab, active = tab.id == vm.activeId, width = cardWidth,
                        stackDistance = kotlin.math.abs(index - centerIndex),
                        grid = false, selecting = selecting, selected = tab.id in selected,
                        focusProgress = if (tab.id == vm.activeId && animKey > 0) {
                            focusAnim.value
                        } else {
                            1f
                        },
                        onSelect = {
                            if (selecting) {
                                selected = if (tab.id in selected) selected - tab.id else selected + tab.id
                            } else if (tab.id == vm.activeId) vm.closeOverlay() else vm.selectTab(tab.id)
                        },
                        onClose = { vm.closeTab(tab.id) },
                        onToggleSelect = {
                            selecting = true
                            selected = if (tab.id in selected) selected - tab.id else selected + tab.id
                        },
                        onSwipeStart = {},
                        onBounds = { rect -> onCardBounds?.invoke(tab.id, rect) },
                        onPull = { value ->
                            pullTabId = tab.id
                            pullAmount = value
                            onCardPull?.invoke(tab.id, value)
                        },
                        onPullEnd = {
                            val id = pullTabId
                            if (id != null) {
                                if (pullAmount > 0.35f) {
                                    // Commit the pull: set the active tab, then let
                                    // the hero morph complete before closing the
                                    // switcher so the page doesn't appear to
                                    // unload instead of morphing in.
                                    vm.selectTabPrepared(id)
                                    onCardPullCommit?.invoke(id)
                                } else {
                                    onCardPullCancel?.invoke()
                                }
                            }
                            pullTabId = null
                            pullAmount = 0f
                        },
                        onPullCancel = {
                            val had = pullTabId != null
                            pullTabId = null
                            pullAmount = 0f
                            if (had) onCardPullCancel?.invoke()
                        },
                    )
                }
            }
        }

        // View switcher sits where the Extensions chip lives in the menu.
        if (!activeEmpty && !selecting) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 6.dp, bottom = 24.dp)
                    .size(46.dp)
                    .clickable {
                        grid = !grid
                        animKey++
                        if (vm.hapticFeedback) {
                            haptics.performHapticFeedback(
                                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress,
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(if (grid) Ico.grid3x2 else Ico.stretchVertical, c.text, size = 22.dp, strokeWidth = 1.9f)
            }
        }

        if (selecting) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Cancel", color = c.text, fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        selecting = false
                        selected = emptySet()
                    })
                Text("Delete", color = Color(0xFFE0453C), fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable {
                        selected.forEach { vm.closeTab(it) }
                        selecting = false
                        selected = emptySet()
                    })
            }
        }

        // The clear-all confirmation is drawn by ChromeOverlay so it floats
        // above the nav pill, exactly like the immersive banner.
    }
    }
}

@Composable
private fun TabCard(
    vm: BrowserViewModel,
    tab: TabInfo,
    active: Boolean,
    width: androidx.compose.ui.unit.Dp,
    grid: Boolean = false,
    selecting: Boolean = false,
    selected: Boolean = false,
    /** 0..1 progress of the focused card's resize + slide-down on view change. */
    focusProgress: Float = 1f,
    /** How many cards away from the centre of the carousel stack. */
    stackDistance: Int = 0,
    /** Window bounds of the preview area, for the page-to-card hero. */
    onBounds: ((androidx.compose.ui.geometry.Rect) -> Unit)? = null,
    /** Fixed card height in the vertical stack; null keeps fill/210dp. */
    cardHeight: Dp? = null,
    /** Vertical stack: vertical scroll owns drags; dismiss with a horizontal swipe. */
    verticalStack: Boolean = false,
    /** Downward drag progress 0..1, so the page can grow under the finger. */
    onPull: ((Float) -> Unit)? = null,
    /** The pull was released; the parent decides commit or spring back. */
    onPullEnd: (() -> Unit)? = null,
    /** The pull was cancelled (gesture lost). */
    onPullCancel: (() -> Unit)? = null,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onToggleSelect: () -> Unit,
    onSwipeStart: () -> Unit,
) {
    val c = LocalArc.current
    val reduceMotion = rememberReduceMotion()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val tabPrivate = vm.isPrivateTab(tab.id)
    var longPressed by remember { mutableStateOf(false) }
    // Press feedback: the card gives a little under the finger.
    val pressSource = remember { MutableInteractionSource() }
    val pressed by pressSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        if (pressed) 0.97f else 1f,
        fastSpring(reduceMotion),
        label = "cardPress",
    )
    val scale by animateFloatAsState(
        if (active) 1f else 0.93f,
        fastSpring(reduceMotion),
        label = "cardScale",
    )
    // Stack fan: neighbours shrink, drop and fade behind the focused card.
    val stackScale by animateFloatAsState(
        (1f - 0.06f * stackDistance).coerceAtLeast(0.8f),
        spatialSpring(reduceMotion),
        label = "stackScale",
    )
    val stackShift by animateDpAsState(
        (stackDistance * 14).dp,
        spatialSpec(
            reduceMotion,
            androidx.compose.animation.core.spring(
                dampingRatio = Motion.SPATIAL_DAMPING,
                stiffness = Motion.SPATIAL_STIFFNESS,
            ),
        ),
        label = "stackShift",
    )
    val stackRotate by animateFloatAsState(
        (stackDistance * -2f).coerceIn(-8f, 8f),
        spatialSpring(reduceMotion),
        label = "stackRotate",
    )
    val stackShiftPx = with(density) { stackShift.toPx() }
    // Drag tracking for the two vertical card gestures: up dismisses, down
    // focuses the tab (the same result as a tap).
    var drag by remember { mutableFloatStateOf(0f) }
    // Downward pull that grows the card into the page.
    var pullPx by remember { mutableFloatStateOf(0f) }
    // Horizontal dismiss (vertical stack and grid): left or right.
    var dragX by remember { mutableFloatStateOf(0f) }
    val dismiss = remember { Animatable(0f) }
    val threshold = with(density) { 26.dp.toPx() }
    val lift = with(density) { 64.dp.toPx() }
    // Resize + slide down: start above and small, grow through the middle,
    // then settle exactly on the card's resting transform.
    val fp = focusProgress.coerceIn(0f, 1f)
    val focusScale: Float
    val focusY: Float
    if (fp < 0.58f) {
        val t = (fp / 0.58f).coerceIn(0f, 1f)
        focusScale = 0.82f + 0.26f * t
        focusY = -44f + 32f * t
    } else {
        val t = ((fp - 0.58f) / 0.42f).coerceIn(0f, 1f)
        focusScale = 1.08f - 0.08f * t
        focusY = -12f + 12f * t
    }
    val focusYpx = with(density) { focusY.dp.toPx() }

    Column(
        Modifier
            .width(width)
            .then(
                when {
                    grid -> Modifier.height(210.dp)
                    cardHeight != null -> Modifier.height(cardHeight)
                    else -> Modifier.fillMaxHeight()
                },
            )
            .pointerInput(tab.id) {
                detectTapGestures(onLongPress = {
                    longPressed = true
                    if (vm.hapticFeedback) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    onToggleSelect()
                })
            }
            .zIndex((20 - stackDistance).toFloat())
            .graphicsLayer {
                scaleX = scale * focusScale * pressScale * stackScale
                scaleY = scale * focusScale * pressScale * stackScale
                // Cards stay opaque; depth is dimmed inside the card instead.
                alpha = 1f - dismiss.value
                translationX = dragX
                translationY = drag - lift * dismiss.value + focusYpx + stackShiftPx
                rotationZ = stackRotate
            }
            .padding(vertical = 2.dp)
            .then(
                if (verticalStack || grid) {
                    // Vertical stack / grid: the list owns vertical scrolling,
                    // so a card is dismissed by swiping it left or right and
                    // tap is the only way to select.
                    Modifier.pointerInput(tab.id) {
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                if (dismiss.value == 0f) {
                                    dragX = (dragX + amount).coerceIn(-180f, 180f)
                                }
                            },
                            onDragEnd = {
                                if (kotlin.math.abs(dragX) >= threshold) {
                                    scope.launch {
                                        dismiss.animateTo(1f, fastSpring(reduceMotion))
                                        onClose()
                                        vm.showClearAllPrompt()
                                    }
                                } else {
                                    dragX = 0f
                                }
                            },
                            onDragCancel = { dragX = 0f },
                        )
                    }
                } else {
                    Modifier.pointerInput(tab.id) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { change, amount ->
                                change.consume()
                                if (dismiss.value == 0f) {
                                    if (amount < 0f || drag < 0f) {
                                        // Swiping up cancels any in-progress pull
                                        // and starts the lift-away dismiss drag.
                                        pullPx = 0f
                                        drag = (drag + amount).coerceIn(-160f, 0f)
                                    } else if (onPull != null) {
                                        // Down: grow the card into the page
                                        // under the finger instead of just
                                        // sliding it.
                                        pullPx = (pullPx + amount).coerceAtLeast(0f)
                                        onPull?.invoke((pullPx / threshold).coerceIn(0f, 1f))
                                    } else {
                                        drag = (drag + amount).coerceIn(0f, 90f)
                                    }
                                }
                            },
                            onDragEnd = {
                                when {
                                    drag <= -threshold -> scope.launch {
                                        // Let the card lift away, then let the row close
                                        // the gap by removing the tab.
                                        dismiss.animateTo(1f, fastSpring(reduceMotion))
                                        onClose()
                                        // Only after the card is actually gone.
                                        vm.showClearAllPrompt()
                                    }
                                    pullPx > 0f && drag < -threshold -> {
                                        // Pulled down then swiped up past threshold:
                                        // dismiss the card instead of cancelling the pull.
                                        pullPx = 0f
                                        drag = 0f
                                        scope.launch {
                                            dismiss.animateTo(1f, fastSpring(reduceMotion))
                                            onClose()
                                            vm.showClearAllPrompt()
                                        }
                                    }
                                    pullPx > 0f -> {
                                        pullPx = 0f
                                        drag = 0f
                                        onPullEnd?.invoke()
                                    }
                                    drag >= threshold -> {
                                        drag = 0f
                                        onSelect()
                                    }
                                    else -> drag = 0f
                                }
                            },
                            onDragCancel = {
                                drag = 0f
                                pullPx = 0f
                                onPullCancel?.invoke()
                            },
                        )
                    }
                },
            )
            .clickable(
                interactionSource = pressSource,
                indication = LocalIndication.current,
            ) { if (longPressed) longPressed = false else onSelect() },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SiteFavicon(
                host = BrowserViewModel.hostOf(tab.url),
                letter = if (tab.isHome) "A" else tab.title.take(1),
                size = 18.dp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (tab.isHome) "New tab" else tab.title,
                color = c.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .onGloballyPositioned { onBounds?.invoke(it.boundsInRoot()) }
                .clip(RoundedCornerShape(20.dp))
                .background(if (tab.isHome) (if (c.dark) Color.Black else c.siteBg) else Color.White)
                .border(
                    if (selected || tabPrivate) 2.dp else 0.dp,
                    when {
                        selected -> c.accent
                        tabPrivate -> Color(0xFF9059FF)
                        else -> Color.Transparent
                    },
                    RoundedCornerShape(20.dp),
                ),
        ) {
            if (LocalFrost.current && LocalHazeState.current != null) {
                GlassFill(dark = c.dark)
            }
            TabMiniature(tab)
            // Depth dimming lives inside the card, so the card itself stays
            // fully opaque (no backdrop bleeding through).
            if (stackDistance > 0) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(
                            Color.Black.copy(
                                alpha = (0.10f * stackDistance).coerceAtMost(0.30f),
                            ),
                        ),
                )
            }
        }
    }
}

@Composable
private fun TabMiniature(tab: TabInfo) {
    val c = LocalArc.current
    if (tab.isHome) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(c.pageTop, c.pageBottom),
                        radius = 900f,
                    )
                )
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Where to?", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color.White.copy(alpha = 0.7f))
                )
                Spacer(Modifier.height(14.dp))
                repeat(3) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 9.dp)) {
                        repeat(3) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .padding(end = 8.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White.copy(alpha = 0.75f))
                            )
                        }
                    }
                }
            }
        }
        return
    }

    val accent = accentFor(tab.url)

    // A real captured page beats the placeholder skeleton whenever we have one.
    val thumbnail = tab.thumbnail
    if (thumbnail != null) {
        Box(Modifier.fillMaxSize().background(Color.White)) {
            Image(
                bitmap = thumbnail.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    Box(Modifier.fillMaxSize().background(Color(0xFFFBFBFA))) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(accent)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tab.title,
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(Modifier.padding(12.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.16f))
                )
                Spacer(Modifier.height(12.dp))
                repeat(2) {
                    Box(
                        Modifier
                            .fillMaxWidth(if (it == 0) 0.72f else 0.52f)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFFE6E6E3))
                    )
                    Spacer(Modifier.height(7.dp))
                }
                Spacer(Modifier.height(10.dp))
                Repeat(3) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent.copy(alpha = 0.12f))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.fillMaxWidth(0.8f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFE9E9E6)))
                            Spacer(Modifier.height(6.dp))
                            Box(Modifier.fillMaxWidth(0.5f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFF0F0EE)))
                        }
                    }
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(34.dp)
                .background(Color.White.copy(alpha = 0.8f))
                .border(1.dp, Color(0xFFEDEDEA))
        ) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .width(70.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0xFFE8E8E5))
            )
        }
    }
}

@Composable
private fun Repeat(count: Int, content: @Composable () -> Unit) {
    repeat(count) { content() }
}
