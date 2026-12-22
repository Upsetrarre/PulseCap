package com.recordingaudio.saz.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.R
import com.recordingaudio.saz.ui.AppScreen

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
 * Compact, icon-only floating pill-shaped liquid-glass bottom navigation dock.
 * - Real-time GPU blur (Android 12+ / API 31+) over both wallpaper and scrolled list content
 * - Semi-transparent dark smoked-glass fallback on Android 11- or low-performance mode
 * - Smooth sliding active pill indicator respecting reduced-motion settings
 * - Explicit accessibility labels (TalkBack) for every icon-only tab and 48dp+ touch targets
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

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassContainer(
            shape = CircleShape,
            fillColor = if (useBlur) GlassDefaults.DockFill else GlassDefaults.DockFillFallback,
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
                    .liquidGlassRim()
                    .padding(5.dp)
            ) {
                val tabCount = DockTabs.size
                val slotWidth = maxWidth / tabCount.toFloat()

                val indicatorOffset by animateDpAsState(
                    targetValue = slotWidth * selectedIndex,
                    animationSpec = if (reducedMotion) {
                        snap()
                    } else {
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    },
                    label = "dock_active_pill_offset"
                )

                // Sliding liquid-glass active pill indicator behind the selected icon
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset)
                        .width(slotWidth)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                0f to GlassDefaults.ActivePillFill.copy(alpha = 0.24f),
                                1f to GlassDefaults.ActivePillFill.copy(alpha = 0.14f)
                            ),
                            CircleShape
                        )
                        .border(
                            BorderStroke(0.8.dp, GlassDefaults.ActivePillRim.copy(alpha = 0.30f)),
                            CircleShape
                        )
                        .liquidGlassRim(
                            topColor = Color(0x42FFFFFF),
                            bottomColor = Color(0x14FFFFFF)
                        )
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DockTabs.forEach { tab ->
                        val isSelected = currentScreen == tab.screen
                        val label = stringResource(tab.labelResId)
                        val iconTint by animateColorAsState(
                            targetValue = if (isSelected) Color.White else Color.White.copy(alpha = 0.64f),
                            animationSpec = if (reducedMotion) snap() else tween(160),
                            label = "dock_icon_tint_${tab.testTag}"
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.08f else 1.0f,
                            animationSpec = if (reducedMotion) {
                                snap()
                            } else {
                                spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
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
                                    selected = isSelected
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
