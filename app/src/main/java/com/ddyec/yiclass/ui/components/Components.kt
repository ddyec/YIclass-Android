package com.ddyec.yiclass.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.ui.theme.CourseTone
import com.ddyec.yiclass.ui.theme.LocalYIColors
import com.ddyec.yiclass.ui.theme.YIMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Soft atmospheric ambient wash canvas giving every screen luminous modern depth. */
@Composable
fun AmbientCanvas(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(cs.surface)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ext.ambientPrimary.copy(alpha = if (ext.isDark) 0.13f else 0.065f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.14f, h * 0.04f),
                    radius = w * 0.85f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ext.ambientSecondary.copy(alpha = if (ext.isDark) 0.09f else 0.042f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.90f, h * 0.16f),
                    radius = w * 0.70f
                )
            )
        }
        content()
    }
}

/** Marks dynamic status UI as an accessibility live region so screen readers announce updates without moving focus. */
fun Modifier.liveStatus(mode: LiveRegionMode = LiveRegionMode.Polite): Modifier =
    this.semantics { liveRegion = mode }

/** Tactile spring press scale modifier with subtle haptic feedback. */
@Composable
fun Modifier.springClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.95f,
    role: Role? = null,
    description: String? = null,
    onClick: () -> Unit
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = YIMotion.expressiveSpring(),
        label = "springScale"
    )
    val haptic = LocalHapticFeedback.current
    return this
        .scale(scale)
        .let { m -> if (description != null) m.semantics { contentDescription = description } else m }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = role
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

/** Standard Android minimum accessible touch target size (48dp x 48dp, exceeds WCAG 2.2 SC 2.5.8 24dp AA). */
val MinTouchTargetSize = 48.dp

/**
 * Wraps a compact visual control in an accessible 48dp x 48dp minimum interactive container
 * while preserving the compact inner visual geometry, TalkBack semantics, and spring press feedback.
 */
@Composable
fun TouchTargetBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = MinTouchTargetSize,
    minHeight: Dp = MinTouchTargetSize,
    enabled: Boolean = true,
    pressedScale: Float = 0.90f,
    role: Role? = Role.Button,
    description: String? = null,
    shape: Shape = CircleShape,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .minimumInteractiveComponentSize()
            .clip(shape)
            .springClickable(
                enabled = enabled,
                pressedScale = pressedScale,
                role = role,
                description = description,
                onClick = onClick
            ),
        contentAlignment = contentAlignment,
        content = content
    )
}

/** Smooth spring-sliding pill segmented control (guaranteed crisp Z-order above thumb). */
@Composable
fun ExpressiveSegmentedControl(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 35.dp,
    fontSize: TextUnit = 12.5.sp
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val haptic = LocalHapticFeedback.current
    val clamped = selectedIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
    val outerHeight = maxOf(height, MinTouchTargetSize)
    val minTotalWidth = MinTouchTargetSize * labels.size.coerceAtLeast(1)

    Box(
        modifier = modifier
            .widthIn(min = minTotalWidth)
            .height(outerHeight),
        contentAlignment = Alignment.Center
    ) {
        // Compact visual track + sliding elevated thumb centered inside the 48dp touch height
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(CircleShape)
                .background(if (ext.isDark) cs.surfaceContainer else cs.surfaceContainerLow)
                .border(
                    width = 0.7.dp,
                    color = ext.subtleDivider,
                    shape = CircleShape
                )
                .padding(3.dp)
        ) {
            val segWidth = maxWidth / labels.size.coerceAtLeast(1)
            val thumbOffset by animateDpAsState(
                targetValue = segWidth * clamped,
                animationSpec = YIMotion.expressiveSpring(),
                label = "segThumb"
            )

            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .shadow(
                        elevation = if (ext.isDark) 1.5.dp else 2.5.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = 0.12f),
                        spotColor = Color.Black.copy(alpha = 0.10f)
                    )
                    .clip(CircleShape)
                    .background(if (ext.isDark) cs.surfaceContainerHighest else cs.surfaceContainerLowest)
                    .border(
                        width = 0.6.dp,
                        color = if (ext.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                        shape = CircleShape
                    )
            )
        }

        // Crisp interactive labels above thumb spanning the full >=48dp touch height
        Row(modifier = Modifier.fillMaxSize()) {
            labels.forEachIndexed { idx, label ->
                val active = idx == clamped
                val textColor by animateColorAsState(
                    targetValue = if (active) cs.onSurface else cs.onSurfaceVariant,
                    label = "segText"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .semantics {
                            selected = active
                            role = Role.Tab
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab
                        ) {
                            if (idx != clamped) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = fontSize,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * True floating translucent glass navigation dock that hovers seamlessly over edge-to-edge
 * content without carving a rigid bottom shelf. Supports iOS-style adaptive compaction while
 * scrolling down so the reading/timetable surface breathes freely.
 */
internal object DockRecompositionProbe {
    var onDockComposed: (() -> Unit)? = null
}

@Composable
fun FloatingGlassDock(
    selectedPage: Int,
    pendingEventCount: Int,
    compactProvider: () -> Boolean,
    onSelectPage: (Int) -> Unit,
    onOpenAssistant: () -> Unit,
    modifier: Modifier = Modifier
) {
    DockRecompositionProbe.onDockComposed?.invoke()
    val compact = compactProvider()
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val haptic = LocalHapticFeedback.current

    val items = remember {
        listOf(
            Triple("课表", R.drawable.ic_nav_schedule, R.drawable.ic_nav_schedule_fill),
            Triple("日程", R.drawable.ic_nav_agenda, R.drawable.ic_nav_agenda_fill),
            Triple("设置", R.drawable.ic_nav_settings, R.drawable.ic_nav_settings_fill)
        )
    }

    val dockHeight by animateDpAsState(
        targetValue = if (compact) 44.dp else 50.dp,
        animationSpec = YIMotion.expressiveSpring(),
        label = "dockH"
    )
    val pillWidth by animateDpAsState(
        targetValue = if (compact) 164.dp else 258.dp,
        animationSpec = YIMotion.expressiveSpring(),
        label = "dockW"
    )
    val orbSize by animateDpAsState(
        targetValue = if (compact) 44.dp else 50.dp,
        animationSpec = YIMotion.expressiveSpring(),
        label = "orbSz"
    )
    val bottomGap by animateDpAsState(
        targetValue = if (compact) 6.dp else 10.dp,
        animationSpec = YIMotion.expressiveSpring(),
        label = "dockBottom"
    )

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Feather-soft bottom fade scrim so scrolled cards glide cleanly beneath the glass dock
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(66.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            cs.surface.copy(alpha = if (ext.isDark) 0.56f else 0.70f),
                            cs.surface.copy(alpha = if (ext.isDark) 0.88f else 0.92f)
                        )
                    )
                )
        )

        Row(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = bottomGap),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Frosted floating pill dock (outer touch height >= 48dp even in compact scroll mode)
            val dockTouchHeight = maxOf(dockHeight, MinTouchTargetSize)
            Box(
                modifier = Modifier
                    .widthIn(max = pillWidth)
                    .width(pillWidth)
                    .height(dockTouchHeight),
                contentAlignment = Alignment.Center
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dockHeight)
                        .shadow(
                            elevation = if (ext.isDark) 8.dp else 14.dp,
                            shape = CircleShape,
                            ambientColor = Color.Black.copy(alpha = if (ext.isDark) 0.35f else 0.14f),
                            spotColor = Color.Black.copy(alpha = if (ext.isDark) 0.45f else 0.18f)
                        )
                        .clip(CircleShape)
                        .background(ext.dockSurface)
                        .border(
                            width = 0.85.dp,
                            brush = Brush.verticalGradient(
                                listOf(ext.dockTopSpec, ext.dockBorder)
                            ),
                            shape = CircleShape
                        )
                        .padding(4.dp)
                ) {
                    val tabW = maxWidth / 3f
                    val pillOffset by animateDpAsState(
                        targetValue = tabW * selectedPage.coerceIn(0, 2),
                        animationSpec = YIMotion.expressiveSpring(),
                        label = "dockPill"
                    )

                    // Animated sliding active capsule
                    Box(
                        modifier = Modifier
                            .offset(x = pillOffset)
                            .width(tabW)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(cs.primary.copy(alpha = if (ext.isDark) 0.22f else 0.12f))
                    )
                }

                Row(modifier = Modifier.fillMaxSize()) {
                    items.forEachIndexed { idx, (label, outlineIcon, filledIcon) ->
                        val active = idx == selectedPage
                        val tint by animateColorAsState(
                            targetValue = if (active) cs.primary else cs.onSurfaceVariant,
                            label = "dockTint"
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .semantics {
                                    selected = active
                                    role = Role.Tab
                                }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Tab
                                ) {
                                    if (idx != selectedPage) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectPage(idx)
                                    }
                                },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                Icon(
                                    painter = painterResource(if (active) filledIcon else outlineIcon),
                                    contentDescription = label,
                                    tint = tint,
                                    modifier = Modifier.size(if (compact) 19.dp else 18.dp)
                                )
                                if (idx == 1 && pendingEventCount > 0 && !active) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.5.dp)
                                            .align(Alignment.TopEnd)
                                            .offset(x = 2.dp, y = (-1).dp)
                                            .clip(CircleShape)
                                            .background(cs.primary)
                                    )
                                }
                            }
                            AnimatedVisibility(
                                visible = !compact,
                                enter = fadeIn() + expandHorizontally(),
                                exit = fadeOut() + shrinkHorizontally()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = label,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = tint,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.width(10.dp))

            // Sibling Frosted Glass AI Orb — shares the exact glass craft of the nav pill, >=48dp touch target
            val orbBg = lerpColor(
                ext.dockSurface,
                cs.primary,
                if (ext.isDark) 0.22f else 0.13f
            )
            val orbTouchSize = maxOf(orbSize, MinTouchTargetSize)
            TouchTargetBox(
                onClick = onOpenAssistant,
                minWidth = orbTouchSize,
                minHeight = orbTouchSize,
                pressedScale = 0.90f,
                role = Role.Button,
                description = "打开AI课表助手",
                modifier = Modifier.size(orbTouchSize)
            ) {
                Box(
                    modifier = Modifier
                        .size(orbSize)
                        .shadow(
                            elevation = if (ext.isDark) 8.dp else 10.dp,
                            shape = CircleShape,
                            ambientColor = cs.primary.copy(alpha = if (ext.isDark) 0.28f else 0.16f),
                            spotColor = Color.Black.copy(alpha = if (ext.isDark) 0.42f else 0.10f)
                        )
                        .clip(CircleShape)
                        .background(orbBg)
                        .border(
                            width = 0.9.dp,
                            brush = Brush.verticalGradient(
                                listOf(
                                    cs.primary.copy(alpha = if (ext.isDark) 0.42f else 0.30f),
                                    ext.dockBorder
                                )
                            ),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_book),
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(if (compact) 20.dp else 22.dp)
                    )
                }
            }
        }
    }
}

fun lerpColor(start: Color, end: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * f,
        green = start.green + (end.green - start.green) * f,
        blue = start.blue + (end.blue - start.blue) * f,
        alpha = start.alpha + (end.alpha - start.alpha) * f
    )
}

/** Unified, calm architectural surface container for grouped list/setting sections. */
@Composable
fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val ext = LocalYIColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = ext.cardSurface,
        border = BorderStroke(0.65.dp, ext.subtleDivider)
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

/** Position of a virtualized row within a grouped card rendered by [groupedCardItems]. */
enum class GroupedCardPosition {
    SINGLE,
    TOP,
    MIDDLE,
    BOTTOM
}

/**
 * Emits each item in [items] as an individual keyed [LazyColumn] item styled as a contiguous
 * grouped card matching [SettingsGroupCard] (`22.dp` outer corners, `0.65.dp` outer perimeter
 * border with no interior double seam, and `ext.cardSurface` background).
 */
fun <T> LazyListScope.groupedCardItems(
    items: List<T>,
    key: ((index: Int, item: T) -> Any)? = null,
    contentType: (index: Int, item: T) -> Any? = { _, _ -> "grouped_card_row" },
    modifier: Modifier = Modifier,
    itemContent: @Composable LazyItemScope.(index: Int, item: T, position: GroupedCardPosition) -> Unit
) {
    val size = items.size
    itemsIndexed(
        items = items,
        key = key,
        contentType = contentType
    ) { index, item ->
        val position = when {
            size <= 1 -> GroupedCardPosition.SINGLE
            index == 0 -> GroupedCardPosition.TOP
            index == size - 1 -> GroupedCardPosition.BOTTOM
            else -> GroupedCardPosition.MIDDLE
        }
        GroupedCardItemSurface(
            position = position,
            modifier = modifier
        ) {
            itemContent(index, item, position)
        }
    }
}

private val GroupedCardCornerRadius = 22.dp
private val GroupedCardBorderWidth = 0.65.dp

@Composable
internal fun GroupedCardItemSurface(
    position: GroupedCardPosition,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val ext = LocalYIColors.current
    if (position == GroupedCardPosition.SINGLE) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(GroupedCardCornerRadius),
            color = ext.cardSurface,
            border = BorderStroke(GroupedCardBorderWidth, ext.subtleDivider),
            content = content
        )
        return
    }

    val shape = when (position) {
        GroupedCardPosition.TOP -> RoundedCornerShape(
            topStart = GroupedCardCornerRadius,
            topEnd = GroupedCardCornerRadius,
            bottomStart = 0.dp,
            bottomEnd = 0.dp
        )
        GroupedCardPosition.BOTTOM -> RoundedCornerShape(
            topStart = 0.dp,
            topEnd = 0.dp,
            bottomStart = GroupedCardCornerRadius,
            bottomEnd = GroupedCardCornerRadius
        )
        GroupedCardPosition.MIDDLE, GroupedCardPosition.SINGLE -> RectangleShape
    }

    val borderColor = ext.subtleDivider
    val borderModifier = Modifier.drawWithCache {
        val stroke = GroupedCardBorderWidth.toPx()
        val half = stroke / 2f
        val w = size.width
        val h = size.height
        val maxR = minOf(w / 2f, (h - half).coerceAtLeast(0f))
        val r = minOf(GroupedCardCornerRadius.toPx(), maxR)
        val innerR = (r - half).coerceAtLeast(0f)

        val path = when (position) {
            GroupedCardPosition.TOP -> Path().apply {
                moveTo(half, h)
                lineTo(half, half + innerR)
                if (innerR > 0f) {
                    arcTo(
                        rect = Rect(half, half, half + 2f * innerR, half + 2f * innerR),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                }
                lineTo(w - half - innerR, half)
                if (innerR > 0f) {
                    arcTo(
                        rect = Rect(w - half - 2f * innerR, half, w - half, half + 2f * innerR),
                        startAngleDegrees = 270f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                }
                lineTo(w - half, h)
            }
            GroupedCardPosition.BOTTOM -> Path().apply {
                moveTo(half, 0f)
                lineTo(half, h - half - innerR)
                if (innerR > 0f) {
                    arcTo(
                        rect = Rect(half, h - half - 2f * innerR, half + 2f * innerR, h - half),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = -90f,
                        forceMoveTo = false
                    )
                }
                lineTo(w - half - innerR, h - half)
                if (innerR > 0f) {
                    arcTo(
                        rect = Rect(w - half - 2f * innerR, h - half - 2f * innerR, w - half, h - half),
                        startAngleDegrees = 90f,
                        sweepAngleDegrees = -90f,
                        forceMoveTo = false
                    )
                }
                lineTo(w - half, 0f)
            }
            GroupedCardPosition.MIDDLE, GroupedCardPosition.SINGLE -> null
        }

        onDrawWithContent {
            drawContent()
            if (path != null) {
                drawPath(path = path, color = borderColor, style = Stroke(width = stroke))
            } else if (position == GroupedCardPosition.MIDDLE) {
                drawLine(
                    color = borderColor,
                    start = Offset(half, 0f),
                    end = Offset(half, h),
                    strokeWidth = stroke
                )
                drawLine(
                    color = borderColor,
                    start = Offset(w - half, 0f),
                    end = Offset(w - half, h),
                    strokeWidth = stroke
                )
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(borderModifier),
        shape = shape,
        color = ext.cardSurface,
        content = content
    )
}

/**
 * Refined, box-free monochrome setting/menu row with generous rhythm and inset hairline divider.
 * Avoids generic pastel square icon badges in favor of calm editorial typography and iconography.
 */
@Composable
fun CleanSettingRow(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String? = null,
    showDivider: Boolean = false,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }
                .defaultMinSize(minHeight = if (subtitle != null) 62.dp else 54.dp)
                .padding(horizontal = 18.dp, vertical = if (subtitle != null) 12.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(15.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        fontSize = 12.5.sp,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(12.dp))
                trailing()
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 53.dp, end = 18.dp),
                thickness = 0.6.dp,
                color = ext.subtleDivider
            )
        }
    }
}

fun segmentedShape(index: Int, count: Int, outer: Dp = 20.dp, inner: Dp = 6.dp): RoundedCornerShape {
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(
        topStart = top,
        topEnd = top,
        bottomStart = bottom,
        bottomEnd = bottom
    )
}

@Composable
fun PillBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 11.5.sp,
    horizontalPadding: Dp = 10.dp,
    verticalPadding: Dp = 4.dp
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun CompactPillButton(
    text: String,
    primary: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    visualHeight: Dp = 32.dp,
    contentDescription: String? = null
) {
    val cs = MaterialTheme.colorScheme
    val bg = if (primary) cs.primary else cs.primaryContainer
    val fg = if (primary) cs.onPrimary else cs.onPrimaryContainer
    TouchTargetBox(
        onClick = onClick,
        modifier = modifier,
        pressedScale = 0.93f,
        role = Role.Button,
        contentDescription = contentDescription,
        shape = CircleShape
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = visualHeight)
                .clip(CircleShape)
                .background(bg)
                .padding(horizontal = 13.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1
            )
        }
    }
}

/** Shared Material 3 colors for [YIFormTextField] including accessible error state styling. */
@Composable
fun yiFormTextFieldColors(): TextFieldColors {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = ext.cardSurface,
        unfocusedContainerColor = ext.cardSurface,
        errorContainerColor = ext.cardSurface,
        focusedBorderColor = cs.primary,
        unfocusedBorderColor = ext.subtleDivider,
        errorBorderColor = cs.error,
        focusedLabelColor = cs.primary,
        unfocusedLabelColor = cs.onSurfaceVariant,
        errorLabelColor = cs.error,
        focusedLeadingIconColor = cs.primary,
        unfocusedLeadingIconColor = cs.onSurfaceVariant,
        errorLeadingIconColor = cs.error,
        focusedTrailingIconColor = cs.primary,
        unfocusedTrailingIconColor = cs.onSurfaceVariant,
        errorTrailingIconColor = cs.error,
        errorSupportingTextColor = cs.error,
        errorCursorColor = cs.error
    )
}

/**
 * Accessible form text field wrapping Material 3 [OutlinedTextField] with inline error and helper
 * text support and explicit Compose error semantics (WCAG 2.2 SC 3.3.1 & SC 4.1.2).
 */
@Composable
fun YIFormTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    helperText: String? = null,
    helperColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    shape: Shape = RoundedCornerShape(14.dp),
    colors: TextFieldColors = yiFormTextFieldColors()
) {
    val cs = MaterialTheme.colorScheme
    val isError = errorMessage != null
    val supporting: (@Composable () -> Unit)? = when {
        errorMessage != null -> {
            { Text(text = errorMessage, color = cs.error) }
        }
        helperText != null -> {
            { Text(text = helperText, color = helperColor) }
        }
        else -> null
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = isError,
        supportingText = supporting,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        enabled = enabled,
        readOnly = readOnly,
        shape = shape,
        colors = colors,
        modifier = modifier.semantics {
            if (errorMessage != null) {
                error(errorMessage)
            }
        }
    )
}

/**
 * Accessible toggle row exposing a single merged [Role.Switch] semantics node containing the row
 * title, optional subtitle, and checked state (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun YIToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes iconRes: Int? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    showDivider: Boolean = false,
    enabled: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onCheckedChange
                )
                .defaultMinSize(minHeight = if (subtitle != null) 62.dp else 54.dp)
                .padding(horizontal = 18.dp, vertical = if (subtitle != null) 12.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(15.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        fontSize = 12.5.sp,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = if (iconRes != null) 53.dp else 18.dp, end = 18.dp),
                thickness = 0.6.dp,
                color = ext.subtleDivider
            )
        }
    }
}

/**
 * Accessible checkbox row exposing a single merged [Role.Checkbox] semantics node containing the
 * row content and checked state (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun YICheckboxRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled
        )
        Spacer(Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f), content = content)
    }
}

/**
 * Compact [BasicTextField] wrapper that preserves a persistent programmatic accessibility label
 * before and during text entry while hiding the transient visual placeholder from TalkBack
 * (WCAG 2.2 SC 3.3.2 & SC 4.1.2).
 */
@Composable
fun YILabeledTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    accessibilityLabel: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = TextStyle.Default,
    placeholderColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
    placeholderFontSize: TextUnit = textStyle.fontSize,
    cursorBrush: Brush = SolidColor(MaterialTheme.colorScheme.primary),
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    enabled: Boolean = true
) {
    Box(modifier = modifier) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                fontSize = placeholderFontSize,
                color = placeholderColor,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            textStyle = textStyle,
            cursorBrush = cursorBrush,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = accessibilityLabel }
        )
    }
}

/** Expressive scalloped M3E badge + serene empty state card. */
@Composable
fun ExpressiveEmptyState(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    actionLabel: String,
    @DrawableRes actionIcon: Int,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = ext.cardSurface,
        border = BorderStroke(0.65.dp, ext.subtleDivider)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(68.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val path = Path()
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val baseR = size.minDimension * 0.43f
                    val amp = size.minDimension * 0.06f
                    val lobes = 9
                    val steps = 120
                    for (i in 0..steps) {
                        val theta = (i.toFloat() / steps) * (2f * PI).toFloat()
                        val r = baseR + amp * cos(lobes * theta)
                        val x = cx + r * cos(theta)
                        val y = cy + r * sin(theta)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    path.close()
                    drawPath(path, color = cs.primaryContainer.copy(alpha = if (ext.isDark) 0.65f else 0.9f))
                }
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onAction,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 11.dp)
            ) {
                Icon(
                    painter = painterResource(actionIcon),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(actionLabel, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

internal object ScheduleCardRecompositionProbe {
    @Volatile
    var onAccessibleScheduleCardComposed: ((String) -> Unit)? = null
}

private val DefaultScheduleCardShape = RoundedCornerShape(16.dp)
private val DefaultScheduleCardPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)

/**
 * Shared accessible schedule card used by both weekly grid cards and daily timeline rows.
 * Merges day, period, time range, title, location, teacher, and explicit live/conflict/done
 * states into a single focusable element with programmatic stateDescription.
 */
@Composable
fun AccessibleScheduleCard(
    item: Item,
    dayLabel: String,
    timeRangeLabel: String,
    periodLabel: String = "",
    live: Boolean = false,
    conflict: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pressedScale: Float = 0.97f,
    cardShape: Shape = DefaultScheduleCardShape,
    borderWidth: Dp = if (live) 1.5.dp else 0.85.dp,
    liveElevation: Dp = 0.dp,
    cardContentPadding: PaddingValues = DefaultScheduleCardPadding,
    cardModifier: Modifier = Modifier,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.(CourseTone, List<String>) -> Unit
) {
    ScheduleCardRecompositionProbe.onAccessibleScheduleCardComposed?.invoke(item.id)
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)
    val loc = remember(item.location) { YIFormat.cleanLocation(item.location) }
    val statusLabels = remember(live, conflict, item.done, item.type) {
        buildList {
            if (live) add(if (item.type == "EVENT") "进行中" else "正在上课")
            if (conflict) add("时间冲突")
            if (item.done) add("已完成")
        }
    }
    val stateDesc = remember(statusLabels) {
        if (statusLabels.isNotEmpty()) statusLabels.joinToString("，") else null
    }
    val mergedDescription = remember(
        dayLabel,
        periodLabel,
        timeRangeLabel,
        item.title,
        loc,
        item.teacher,
        statusLabels
    ) {
        val hasLoc = loc.isNotEmpty() && loc != "未排地点"
        buildList {
            if (dayLabel.isNotBlank()) add(dayLabel)
            if (periodLabel.isNotBlank()) add(periodLabel)
            if (timeRangeLabel.isNotBlank()) add(timeRangeLabel)
            add(item.title)
            if (hasLoc) add("地点：$loc")
            if (item.teacher.isNotBlank()) add("教师：${item.teacher}")
            if (statusLabels.isNotEmpty()) add("状态：${statusLabels.joinToString("、")}")
        }.joinToString("，")
    }
    val backgroundBrush = remember(tone.fillTop, tone.fillBottom) {
        Brush.verticalGradient(listOf(tone.fillTop, tone.fillBottom))
    }

    val semanticModifier = Modifier
        .semantics(mergeDescendants = true) {
            contentDescription = mergedDescription
            if (stateDesc != null) {
                stateDescription = stateDesc
            }
        }
        .springClickable(
            pressedScale = pressedScale,
            role = Role.Button,
            onClick = onClick
        )

    val cardBox: @Composable (Modifier) -> Unit = { boxModifier ->
        Box(
            modifier = boxModifier
                .let { m ->
                    if (live && liveElevation > 0.dp) {
                        m.shadow(liveElevation, cardShape, ambientColor = tone.accent.copy(alpha = 0.38f))
                    } else {
                        m
                    }
                }
                .clip(cardShape)
                .background(backgroundBrush)
                .border(
                    width = borderWidth,
                    color = if (live) tone.accent else tone.stroke,
                    shape = cardShape
                )
                .padding(cardContentPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                content(tone, statusLabels)
            }
        }
    }

    if (leadingContent != null) {
        Row(
            modifier = modifier
                .height(IntrinsicSize.Min)
                .then(semanticModifier)
        ) {
            leadingContent()
            cardBox(Modifier.weight(1f).then(cardModifier))
        }
    } else {
        cardBox(modifier.then(semanticModifier).then(cardModifier))
    }
}

object YIFormat {
    private val DAYS = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun dayName(isoDay: Int): String = DAYS[(isoDay - 1).coerceIn(0, 6)]

    fun cleanLocation(raw: String?): String =
        raw?.replace('_', ' ')?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()

    fun durationLabel(minutes: Int): String {
        if (minutes <= 0) return ""
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> "${h}小时${m}分"
            h > 0 -> "${h}小时"
            else -> "${m}分钟"
        }
    }

    fun periodBadge(startMin: Int, endMin: Int, starts: IntArray, ends: IntArray): String {
        if (starts.isEmpty() || ends.isEmpty()) return ""
        var first = -1
        var last = -1
        val n = minOf(starts.size, ends.size)
        for (i in 0 until n) {
            if (kotlin.math.abs(starts[i] - startMin) <= 10) first = i + 1
            if (kotlin.math.abs(ends[i] - endMin) <= 10) last = i + 1
        }
        return if (first > 0 && last >= first) {
            if (first == last) "第 $first 节" else "第 $first–$last 节"
        } else ""
    }

    fun minutePosition(minute: Int, starts: IntArray, ends: IntArray): Float {
        for (i in starts.indices) {
            if (minute <= starts[i]) return i.toFloat()
            if (minute <= ends[i]) return i + (minute - starts[i]).toFloat() / (ends[i] - starts[i]).coerceAtLeast(1)
        }
        return starts.size.toFloat()
    }
}
