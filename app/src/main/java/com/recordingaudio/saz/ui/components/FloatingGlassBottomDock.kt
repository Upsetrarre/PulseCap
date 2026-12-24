package com.recordingaudio.saz.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.R
import com.recordingaudio.saz.ui.AppScreen
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private data class DockTabItem(
    val screen: AppScreen,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val labelResId: Int,
    val testTag: String
)

private val DockTabs = listOf(
    DockTabItem(
        screen = AppScreen.Home,
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home,
        labelResId = R.string.nav_home,
        testTag = "nav_home"
    ),
    DockTabItem(
        screen = AppScreen.SavedAudio,
        selectedIcon = Icons.Rounded.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
        labelResId = R.string.nav_saved_audio,
        testTag = "nav_saved_audio"
    ),
    DockTabItem(
        screen = AppScreen.Settings,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        labelResId = R.string.nav_settings,
        testTag = "nav_settings"
    )
)

/**
 * Interactive icon-only floating pill-shaped liquid-glass bottom navigation dock.
 * - Supports both single tap AND fluid drag-and-release scrubbing across tabs
 * - Subtle haptic tick when dragging across tab boundaries
 * - Real-time GPU blur (Android 12+ / API 31+) or Static solid mode
 * - Explicit TalkBack labels for every icon-only tab and 48dp+ touch targets
 */
@Composable
fun FloatingGlassBottomDock(
    currentScreen: AppScreen,
    onNavigate: (AppScreen) -> Unit,
    modifier: Modifier = Modifier
) {
    val backdrop = LocalBackdropBlurState.current
    val reducedMotion = LocalReducedMotion.current || backdrop.reducedMotion
    val useBlur = backdrop.useRealTimeBlur && !backdrop.lowPerfMode
    val selectedIndex = DockTabs.indexOfFirst { it.screen == currentScreen }.coerceAtLeast(0)
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val latestOnNavigate by rememberUpdatedState(onNavigate)
    val latestSelectedIndex by rememberUpdatedState(selectedIndex)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassContainer(
            shape = CircleShape,
            fillColor = if (useBlur) null else GlassDefaults.DockFillFallback,
            borderColor = GlassDefaults.DockBorder,
            borderWidth = 1.dp,
            blurRadius = GlassDefaults.DockBlurRadius,
            shadowElevation = 18.dp,
            includeContentLayerInBlur = true,
            enableRealTimeBlur = true,
            showGlossHighlights = false,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 384.dp)
                .height(62.dp)
                .testTag("main_bottom_nav")
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp)
            ) {
                val tabCount = DockTabs.size
                val slotWidth = maxWidth / tabCount.toFloat()
                val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
                val maxOffsetPx = (slotWidthPx * (tabCount - 1)).coerceAtLeast(0f)

                var isDragging by remember { mutableStateOf(false) }
                var dragOffsetPx by remember { mutableFloatStateOf(0f) }
                var hoveredIndex by remember { mutableIntStateOf(selectedIndex) }
                val pillOffsetPx = remember { Animatable(0f) }
                var hasInitializedOffset by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                val pillSpringSpec = remember {
                    spring<Float>(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMedium
                    )
                }

                LaunchedEffect(selectedIndex, slotWidthPx, reducedMotion) {
                    val targetPx = (slotWidthPx * selectedIndex).coerceIn(0f, maxOffsetPx)
                    if (!hasInitializedOffset || reducedMotion) {
                        pillOffsetPx.snapTo(targetPx)
                        hasInitializedOffset = true
                    } else if (!isDragging) {
                        pillOffsetPx.animateTo(targetPx, animationSpec = pillSpringSpec)
                    }
                }

                val pillScale by animateFloatAsState(
                    targetValue = if (isDragging && !reducedMotion) 1.06f else 1.0f,
                    animationSpec = if (reducedMotion) snap() else spring(0.6f, Spring.StiffnessMedium),
                    label = "dock_pill_drag_scale"
                )
                val activeDisplayIndex = if (isDragging) hoveredIndex else selectedIndex

                // Sliding / draggable liquid-glass active pill indicator behind the icons
                Box(
                    modifier = Modifier
                        .offset {
                            val xPx = if (isDragging) {
                                dragOffsetPx.coerceIn(0f, maxOffsetPx)
                            } else {
                                pillOffsetPx.value.coerceIn(0f, maxOffsetPx)
                            }
                            IntOffset(xPx.roundToInt(), 0)
                        }
                        .width(slotWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = pillScale
                            scaleY = pillScale
                        }
                        .clip(CircleShape)
                        .background(
                            GlassDefaults.ActivePillFill.copy(alpha = if (isDragging) 0.24f else 0.16f),
                            CircleShape
                        )
                        .border(
                            BorderStroke(
                                if (isDragging) 1.dp else 0.75.dp,
                                GlassDefaults.ActivePillRim.copy(alpha = if (isDragging) 0.34f else 0.18f)
                            ),
                            CircleShape
                        )
                )

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(slotWidthPx, maxOffsetPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val startX = down.position.x
                                var movedPastSlop = false
                                var releasedHandled = false
                                var lastSlot = latestSelectedIndex
                                val slop = viewConfiguration.touchSlop

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        if (movedPastSlop) {
                                            releasedHandled = true
                                            val releasePx = dragOffsetPx.coerceIn(0f, maxOffsetPx)
                                            val target = hoveredIndex.coerceIn(0, tabCount - 1)
                                            val targetPx = (slotWidthPx * target).coerceIn(0f, maxOffsetPx)
                                            if (target != latestSelectedIndex) {
                                                latestOnNavigate(DockTabs[target].screen)
                                            }
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                pillOffsetPx.snapTo(releasePx)
                                                isDragging = false
                                                if (reducedMotion) {
                                                    pillOffsetPx.snapTo(targetPx)
                                                } else {
                                                    pillOffsetPx.animateTo(targetPx, animationSpec = pillSpringSpec)
                                                }
                                            }
                                            change.consume()
                                        }
                                        break
                                    }
                                    val dx = change.position.x - startX
                                    if (!movedPastSlop && abs(dx) > slop * 0.6f) {
                                        movedPastSlop = true
                                        dragOffsetPx = (change.position.x - slotWidthPx / 2f).coerceIn(0f, maxOffsetPx)
                                        isDragging = true
                                        lastSlot = ((change.position.x / slotWidthPx).toInt()).coerceIn(0, tabCount - 1)
                                        hoveredIndex = lastSlot
                                    }
                                    if (movedPastSlop) {
                                        change.consume()
                                        val centeredPx = (change.position.x - slotWidthPx / 2f).coerceIn(0f, maxOffsetPx)
                                        dragOffsetPx = centeredPx
                                        val newSlot = (change.position.x / slotWidthPx).toInt().coerceIn(0, tabCount - 1)
                                        if (newSlot != lastSlot) {
                                            lastSlot = newSlot
                                            hoveredIndex = newSlot
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                }
                                if (isDragging && !releasedHandled) {
                                    val releasePx = dragOffsetPx.coerceIn(0f, maxOffsetPx)
                                    val targetPx = (slotWidthPx * latestSelectedIndex).coerceIn(0f, maxOffsetPx)
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        pillOffsetPx.snapTo(releasePx)
                                        isDragging = false
                                        if (reducedMotion) {
                                            pillOffsetPx.snapTo(targetPx)
                                        } else {
                                            pillOffsetPx.animateTo(targetPx, animationSpec = pillSpringSpec)
                                        }
                                    }
                                }
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DockTabs.forEachIndexed { idx, tab ->
                        val isSelected = activeDisplayIndex == idx
                        val label = stringResource(tab.labelResId)
                        val iconTint by animateColorAsState(
                            targetValue = if (isSelected) Color.White else Color.White.copy(alpha = 0.62f),
                            animationSpec = if (reducedMotion) snap() else tween(140),
                            label = "dock_icon_tint_${tab.testTag}"
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) (if (isDragging) 1.18f else 1.08f) else 1.0f,
                            animationSpec = if (reducedMotion) {
                                snap()
                            } else {
                                spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            },
                            label = "dock_icon_scale_${tab.testTag}"
                        )
                        val interactionSource = remember { MutableInteractionSource() }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .semantics {
                                    contentDescription = label
                                    selected = currentScreen == tab.screen
                                }
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = ripple(
                                        bounded = true,
                                        color = Color.White.copy(alpha = 0.25f)
                                    ),
                                    role = Role.Tab,
                                    onClick = { onNavigate(tab.screen) }
                                )
                                .testTag(tab.testTag),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = label,
                                tint = iconTint,
                                modifier = Modifier
                                    .size(25.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    }
                            )
                        }
                    }
                }
            }
        }
    }
}
