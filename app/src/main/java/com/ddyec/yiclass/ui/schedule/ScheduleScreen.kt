package com.ddyec.yiclass.ui.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.ui.components.*
import com.ddyec.yiclass.ui.theme.LocalYIColors
import com.ddyec.yiclass.ui.theme.YICategory
import com.ddyec.yiclass.ui.theme.YIMotion
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.floor

internal object ScheduleVirtualizationProbe {
    @Volatile
    var onCatalogRowComposed: ((String) -> Unit)? = null

    @Volatile
    var onOverlapGroupsCalled: (() -> Unit)? = null
}

internal object WeekGridRecompositionProbe {
    @Volatile
    var onGridContentComposed: (() -> Unit)? = null

    @Volatile
    var onBreakBandComposed: (() -> Unit)? = null

    @Volatile
    var onGridCourseCardComposed: ((String) -> Unit)? = null

    @Volatile
    var onStackedConflictCardComposed: ((String) -> Unit)? = null
}

private val WeekSheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
private val GridCardShape = RoundedCornerShape(11.dp)
private val GridLocationPillShape = RoundedCornerShape(6.5.dp)
private val CompactStatusChipShape = RoundedCornerShape(4.dp)
private val BreakBandDashEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 6f), 0f)
private val TnumTextStyle = TextStyle(fontFeatureSettings = "tnum")

internal enum class GridCardHeightTier {
    COMPACT,
    STANDARD,
    MEDIUM,
    TALL;

    val isCompact: Boolean get() = this == COMPACT
    val isMedium: Boolean get() = this == MEDIUM || this == TALL
    val isTall: Boolean get() = this == TALL

    companion object {
        fun fromHeight(cardHeight: Dp): GridCardHeightTier = when {
            cardHeight < 58.dp -> COMPACT
            cardHeight >= 128.dp -> TALL
            cardHeight >= 92.dp -> MEDIUM
            else -> STANDARD
        }
    }
}

@Immutable
internal data class GridCourseCardModel(
    val cleanLocation: String,
    val hasLocation: Boolean,
    val timeRange: String,
    val periodLabel: String
)

@Immutable
internal data class StackedConflictCardModel(
    val primaryId: String,
    val primaryTitle: String,
    val primaryColor: Int,
    val secondaryColor: Int,
    val groupSize: Int,
    val extraCount: Int,
    val minStart: Int,
    val maxEnd: Int,
    val timeRange: String,
    val cleanLocation: String,
    val hasLocation: Boolean
)

@Composable
fun ScheduleScreen(
    tableTitle: String,
    items: List<Item>,
    termMonday: LocalDate,
    zone: ZoneId,
    starts: IntArray,
    ends: IntArray,
    mode: Int,
    selectedDate: LocalDate,
    monday: LocalDate,
    eveningOverride: Boolean?,
    onModeChange: (Int) -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onShiftWeek: (Int) -> Unit,
    onMoveDay: (Int) -> Unit,
    onJumpToday: () -> Unit,
    onToggleEvening: (Boolean) -> Unit,
    onOpenTools: () -> Unit,
    onOpenWeekPicker: () -> Unit,
    onAddCourse: () -> Unit,
    onAddEventForDay: (LocalDate) -> Unit,
    onOpenDetail: (Item, LocalDate?) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        ScheduleTopBar(
            tableTitle = tableTitle,
            mode = mode,
            onOpenTools = onOpenTools,
            onJumpToday = onJumpToday,
            onAddCourse = onAddCourse
        )

        ScheduleNavigatorRow(
            mode = mode,
            monday = monday,
            selectedDate = selectedDate,
            termMonday = termMonday,
            zone = zone,
            onModeChange = onModeChange,
            onStep = { delta -> if (mode == 1) onMoveDay(delta) else onShiftWeek(delta) },
            onOpenWeekPicker = onOpenWeekPicker
        )

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 90.dp)
            ) {
                ExpressiveEmptyState(
                    iconRes = R.drawable.ic_school,
                    title = "当前课表为空",
                    subtitle = "支持一键解析教务系统 PDF 课表，或手动添加第一门课程。",
                    actionLabel = "导入课表",
                    actionIcon = R.drawable.ic_upload_file,
                    onAction = onOpenTools
                )
            }
            return
        }

        AnimatedContent(
            targetState = mode,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "scheduleMode",
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { targetMode ->
            when (targetMode) {
                0 -> WeekGridStage(
                    items = items,
                    termMonday = termMonday,
                    zone = zone,
                    starts = starts,
                    ends = ends,
                    monday = monday,
                    selectedDate = selectedDate,
                    eveningOverride = eveningOverride,
                    onSelectDate = { date ->
                        if (date != selectedDate) onSelectDate(date) else onModeChange(1)
                    },
                    onShiftWeek = onShiftWeek,
                    onToggleEvening = onToggleEvening,
                    onOpenDetail = onOpenDetail
                )
                1 -> DayTimelineStage(
                    items = items,
                    termMonday = termMonday,
                    zone = zone,
                    starts = starts,
                    ends = ends,
                    monday = monday,
                    selectedDate = selectedDate,
                    onSelectDate = onSelectDate,
                    onMoveDay = onMoveDay,
                    onAddEvent = { onAddEventForDay(selectedDate) },
                    onOpenDetail = onOpenDetail
                )
                else -> CatalogListStage(
                    items = items,
                    termMonday = termMonday,
                    monday = monday,
                    onOpenDetail = { item -> onOpenDetail(item, null) }
                )
            }
        }
    }
}

@Composable
private fun ScheduleTopBar(
    tableTitle: String,
    mode: Int,
    onOpenTools: () -> Unit,
    onJumpToday: () -> Unit,
    onAddCourse: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current

    // Generous top breathing room avoids cramping against status bar or window handles
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 9.dp, top = 16.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Airy borderless editorial table selector
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = MinTouchTargetSize)
                .clip(RoundedCornerShape(12.dp))
                .springClickable(
                    pressedScale = 0.96f,
                    role = Role.Button,
                    description = "课表与导入",
                    onClick = onOpenTools
                )
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tableTitle,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp)
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                painter = painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        CompactPillButton(
            text = if (mode == 1) "本日" else "本周",
            primary = false,
            onClick = onJumpToday,
            visualHeight = 34.dp
        )

        Spacer(Modifier.width(2.dp))

        TouchTargetBox(
            onClick = onAddCourse,
            pressedScale = 0.90f,
            role = Role.Button,
            description = "添加课程"
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(cs.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = null,
                    tint = cs.onPrimary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun ScheduleNavigatorRow(
    mode: Int,
    monday: LocalDate,
    selectedDate: LocalDate,
    termMonday: LocalDate,
    zone: ZoneId,
    onModeChange: (Int) -> Unit,
    onStep: (Int) -> Unit,
    onOpenWeekPicker: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val weekNum = Schedule.week(monday, termMonday)
    val today = remember(zone) { LocalDate.now(zone) }
    val isThisWeek = monday == today.with(DayOfWeek.MONDAY)
    val sunday = monday.plusDays(6)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 12.dp, top = 0.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TouchTargetBox(
            onClick = { onStep(-1) },
            pressedScale = 0.88f,
            role = Role.Button,
            description = if (mode == 1) "前一天" else "上一周"
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_left),
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = MinTouchTargetSize)
                .clip(RoundedCornerShape(10.dp))
                .springClickable(
                    pressedScale = 0.97f,
                    role = Role.Button,
                    description = "跳转周次",
                    onClick = onOpenWeekPicker
                )
                .padding(horizontal = 2.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (mode == 1) {
                Text(
                    text = "${selectedDate.monthValue}月${selectedDate.dayOfMonth}日 ${YIFormat.dayName(selectedDate.dayOfWeek.value)}",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                val wkLabel = when {
                    weekNum < 1 -> "学期前"
                    weekNum > 30 -> "学期后"
                    else -> "第 $weekNum 周"
                }
                Text(
                    text = wkLabel,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
                Spacer(Modifier.width(4.dp))
                val dateCaption = if (isThisWeek) {
                    "${today.monthValue}月${today.dayOfMonth}日"
                } else {
                    "${monday.monthValue}/${monday.dayOfMonth}–${sunday.monthValue}/${sunday.dayOfMonth}"
                }
                Text(
                    text = dateCaption,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurfaceVariant,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        TouchTargetBox(
            onClick = { onStep(1) },
            pressedScale = 0.88f,
            role = Role.Button,
            description = if (mode == 1) "后一天" else "下一周"
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }

        ExpressiveSegmentedControl(
            labels = listOf("周", "日", "列表"),
            selectedIndex = mode,
            onSelect = onModeChange,
            height = 33.dp,
            fontSize = 12.sp,
            modifier = Modifier.width(148.dp)
        )
    }
}

@Composable
private fun rememberWeekItems(
    items: List<Item>,
    monday: LocalDate,
    termMonday: LocalDate
): List<List<Item>> = remember(items, monday, termMonday) {
    Schedule.onRange(items, monday, 7, termMonday)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekGridStage(
    items: List<Item>,
    termMonday: LocalDate,
    zone: ZoneId,
    starts: IntArray,
    ends: IntArray,
    monday: LocalDate,
    selectedDate: LocalDate,
    eveningOverride: Boolean?,
    onSelectDate: (LocalDate) -> Unit,
    onShiftWeek: (Int) -> Unit,
    onToggleEvening: (Boolean) -> Unit,
    onOpenDetail: (Item, LocalDate) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val density = LocalDensity.current
    val today = remember(zone) { LocalDate.now(zone) }
    val nowMin = remember(zone) {
        val nowZdt = ZonedDateTime.now(zone)
        nowZdt.hour * 60 + nowZdt.minute
    }
    val axisW = 36.dp
    val nightStart = if (starts.size > 8) starts[8] else 1140

    val weekItems = rememberWeekItems(items, monday, termMonday)
    val selectedDayIndex = remember(monday, selectedDate) {
        (0 until 7).firstOrNull { monday.plusDays(it.toLong()) == selectedDate } ?: -1
    }
    val hasNight = remember(weekItems, selectedDayIndex, items, selectedDate, termMonday, nightStart) {
        val selectedItems = if (selectedDayIndex in 0 until 7) {
            weekItems[selectedDayIndex]
        } else {
            Schedule.on(items, selectedDate, termMonday)
        }
        selectedItems.any { !it.done && it.start >= nightStart }
    }
    val showEvening = eveningOverride == true
    val count = if (showEvening) 10 else 8
    val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val dockClearance = navBottomDp + 68.dp

    var dragAccum by remember { mutableFloatStateOf(0f) }
    var conflictSheetGroup by remember { mutableStateOf<Pair<List<Item>, LocalDate>?>(null) }

    // Edge-to-edge full-height timetable sheet flowing seamlessly behind the floating dock
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(monday) {
                detectHorizontalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount -> dragAccum += dragAmount },
                    onDragEnd = {
                        if (abs(dragAccum) > 90f) {
                            onShiftWeek(if (dragAccum < 0f) 1 else -1)
                        }
                        dragAccum = 0f
                    }
                )
            },
        shape = WeekSheetShape,
        color = ext.sheetSurface,
        border = BorderStroke(0.65.dp, ext.subtleDivider)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Weekday Header Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(axisW)
                        .height(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${monday.monthValue}月",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }

                for (d in 0 until 7) {
                    val date = monday.plusDays(d.toLong())
                    val isSelected = date == selectedDate
                    val isToday = date == today
                    val dayItems = weekItems[d]

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .semantics(mergeDescendants = true) {
                                selected = isSelected
                                contentDescription = "${YIFormat.dayName(d + 1)} ${date.monthValue}月${date.dayOfMonth}日，${dayItems.size} 项安排"
                            }
                            .clickable(role = Role.Tab) { onSelectDate(date) }
                            .padding(vertical = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = YIFormat.dayName(d + 1),
                            fontSize = 10.sp,
                            fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected || isToday) cs.primary else cs.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(25.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    when {
                                        isSelected -> cs.primary
                                        isToday -> cs.primaryContainer
                                        else -> Color.Transparent
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = date.dayOfMonth.toString(),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    isSelected -> cs.onPrimary
                                    isToday -> cs.onPrimaryContainer
                                    else -> cs.onSurface
                                },
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .height(3.5.dp)
                                .clearAndSetSemantics { hideFromAccessibility() }
                        ) {
                            dayItems.take(3).forEach { it ->
                                Box(
                                    modifier = Modifier
                                        .size(3.5.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) ext.course(it.color).accent
                                            else ext.course(it.color).accent.copy(alpha = 0.68f)
                                        )
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.65.dp, color = ext.subtleDivider)

            // Adaptive auto-fit / auto-shrink timetable grid:
            // - 8 periods expand generously to fill the exact viewport above the floating dock (0 overflow)
            // - 10 periods smoothly auto-shrink so evening classes also fit cleanly on standard phones
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val breakH = 18.dp
                val eveningStripH = 48.dp
                val safeGridH = (maxHeight - dockClearance - eveningStripH).coerceAtLeast(360.dp)
                val targetRowH = if (showEvening) {
                    ((safeGridH - breakH * 2) / 10f).coerceIn(44.dp, 64.dp)
                } else {
                    ((safeGridH - breakH) / 8f).coerceIn(48.dp, 82.dp)
                }
                val rowHState = animateDpAsState(
                    targetValue = targetRowH,
                    animationSpec = YIMotion.expressiveSpring(),
                    label = "gridRowH"
                )
                val rowHProvider: () -> Dp = remember(rowHState) { { rowHState.value } }
                val lunchOffsetProvider: () -> Dp = remember(rowHProvider) { { rowHProvider() * 4 } }
                val eveningOffsetProvider: () -> Dp = remember(rowHProvider, breakH) { { rowHProvider() * 8 + breakH } }
                val axisStartLabels = remember(starts) { List(starts.size) { i -> Schedule.time(starts[i]) } }
                val axisEndLabels = remember(ends) { List(ends.size) { i -> Schedule.time(ends[i]) } }
                val showAxisEndTimeState = remember(rowHState) {
                    derivedStateOf { rowHState.value >= 48.dp }
                }
                val scrollState = rememberScrollState()

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 4.dp)
                            .layout { measurable, constraints ->
                                val totalHPx = totalGridHeight(count, rowHProvider(), breakH).roundToPx()
                                val clampedH = totalHPx.coerceIn(constraints.minHeight, constraints.maxHeight)
                                val placeable = measurable.measure(
                                    constraints.copy(minHeight = clampedH, maxHeight = clampedH)
                                )
                                layout(placeable.width, placeable.height) {
                                    placeable.place(0, 0)
                                }
                            }
                    ) {
                        WeekGridRecompositionProbe.onGridContentComposed?.invoke()

                        // 1. Custom Canvas: column tint & whisper-faint architectural hairlines
                        val baseOutline = cs.outlineVariant
                        val vLineColor = baseOutline.copy(alpha = if (ext.isDark) 0.11f else 0.14f)
                        val hLineColor = baseOutline.copy(alpha = if (ext.isDark) 0.16f else 0.21f)
                        val activeColTint = cs.primary.copy(alpha = if (ext.isDark) 0.05f else 0.032f)

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .clearAndSetSemantics { hideFromAccessibility() }
                        ) {
                            val axisPx = axisW.toPx()
                            val colW = (size.width - axisPx) / 7f

                            if (selectedDayIndex >= 0) {
                                drawRect(
                                    color = activeColTint,
                                    topLeft = Offset(axisPx + selectedDayIndex * colW, 0f),
                                    size = androidx.compose.ui.geometry.Size(colW, size.height)
                                )
                            }

                            for (c in 1 until 7) {
                                val x = axisPx + c * colW
                                drawLine(
                                    color = vLineColor,
                                    start = Offset(x, 0f),
                                    end = Offset(x, size.height),
                                    strokeWidth = 0.5.dp.toPx()
                                )
                            }

                            val rowH = rowHProvider()
                            for (i in 1 until count) {
                                if (i == 4 || i == 8) continue
                                val y = periodTopDp(i, rowH, breakH).toPx()
                                drawLine(
                                    color = hLineColor,
                                    start = Offset(axisPx, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = 0.5.dp.toPx()
                                )
                            }
                        }

                        // 2. Seamless break bands harmonizing with both curated & dynamic color palettes
                        if (count > 4) {
                            BreakBand(
                                label = "午 休",
                                topOffsetProvider = lunchOffsetProvider,
                                height = breakH,
                                axisW = axisW
                            )
                        }
                        if (count > 8) {
                            BreakBand(
                                label = "晚 间",
                                topOffsetProvider = eveningOffsetProvider,
                                height = breakH,
                                axisW = axisW
                            )
                        }

                        // 3. Left period time axis (visual ruler; each course card merges its own period and time)
                        for (i in 0 until count) {
                            PeriodAxisRow(
                                periodIndex = i,
                                startTimeLabel = axisStartLabels.getOrNull(i),
                                endTimeLabel = axisEndLabels.getOrNull(i),
                                showEndTimeState = showAxisEndTimeState,
                                axisW = axisW,
                                breakH = breakH,
                                rowHProvider = rowHProvider
                            )
                        }

                        // 4. 7 Day Columns with Editorial Course Cards
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = axisW)
                        ) {
                            for (d in 0 until 7) {
                                val date = monday.plusDays(d.toLong())
                                val dayItems = remember(weekItems, d, showEvening, nightStart, starts, ends, count) {
                                    weekItems[d].filter { item ->
                                        (showEvening || item.start < nightStart) &&
                                            YIFormat.minutePosition(item.start, starts, ends) < count
                                    }
                                }
                                val groups = remember(dayItems) { overlapGroups(dayItems) }

                                val dayTitle = "${YIFormat.dayName(d + 1)} ${date.monthValue}月${date.dayOfMonth}日"
                                val dayHeadingLabel = if (dayItems.isEmpty()) {
                                    "$dayTitle，无课程"
                                } else {
                                    "$dayTitle，共 ${dayItems.size} 项安排"
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .semantics {
                                            isTraversalGroup = true
                                            traversalIndex = d.toFloat()
                                            testTag = "week_day_column_$d"
                                        }
                                ) {
                                    // Explicit semantic day heading for TalkBack section navigation
                                    Box(
                                        modifier = Modifier
                                            .size(1.dp)
                                            .semantics {
                                                heading()
                                                contentDescription = dayHeadingLabel
                                                traversalIndex = -1f
                                            }
                                    )

                                    var orderIdx = 0
                                    groups.forEach { group ->
                                        if (group.size == 1) {
                                            val item = group[0]
                                            val currentOrder = orderIdx++
                                            val live = date == today && !item.done && item.start <= nowMin && nowMin < item.end
                                            val displayModel = rememberGridCourseCardModel(item, starts, ends)
                                            val heightTierState = remember(
                                                item.start,
                                                item.end,
                                                starts,
                                                ends,
                                                count,
                                                breakH,
                                                rowHState
                                            ) {
                                                derivedStateOf {
                                                    GridCardHeightTier.fromHeight(
                                                        cardHeightDp(
                                                            startMin = item.start,
                                                            endMin = item.end,
                                                            starts = starts,
                                                            ends = ends,
                                                            count = count,
                                                            rowH = rowHState.value,
                                                            breakH = breakH
                                                        )
                                                    )
                                                }
                                            }
                                            val onCardClick = remember(onOpenDetail, item, date) {
                                                { onOpenDetail(item, date) }
                                            }
                                            GridCourseCardSlot(
                                                item = item,
                                                dayLabel = dayTitle,
                                                displayModel = displayModel,
                                                conflict = false,
                                                live = live,
                                                heightTierState = heightTierState,
                                                modifier = Modifier
                                                    .scheduleCardSlotLayout(
                                                        startMin = item.start,
                                                        endMin = item.end,
                                                        starts = starts,
                                                        ends = ends,
                                                        count = count,
                                                        breakH = breakH,
                                                        rowHProvider = rowHProvider
                                                    )
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 2.dp)
                                                    .semantics { traversalIndex = currentOrder.toFloat() },
                                                onClick = onCardClick
                                            )
                                        } else {
                                            val displayModel = rememberStackedConflictCardModel(group)
                                            val currentOrder = orderIdx++
                                            val anyLive = date == today && group.any {
                                                !it.done && it.start <= nowMin && nowMin < it.end
                                            }
                                            val conflictHeightTierState = remember(
                                                displayModel.minStart,
                                                displayModel.maxEnd,
                                                starts,
                                                ends,
                                                count,
                                                breakH,
                                                rowHState
                                            ) {
                                                derivedStateOf {
                                                    GridCardHeightTier.fromHeight(
                                                        cardHeightDp(
                                                            startMin = displayModel.minStart,
                                                            endMin = displayModel.maxEnd,
                                                            starts = starts,
                                                            ends = ends,
                                                            count = count,
                                                            rowH = rowHState.value,
                                                            breakH = breakH
                                                        ).coerceAtLeast(MinTouchTargetSize)
                                                    )
                                                }
                                            }
                                            val onConflictClick = remember(group, date) {
                                                { conflictSheetGroup = group to date }
                                            }
                                            StackedConflictCourseCardSlot(
                                                displayModel = displayModel,
                                                dayLabel = dayTitle,
                                                live = anyLive,
                                                heightTierState = conflictHeightTierState,
                                                modifier = Modifier
                                                    .scheduleCardSlotLayout(
                                                        startMin = displayModel.minStart,
                                                        endMin = displayModel.maxEnd,
                                                        starts = starts,
                                                        ends = ends,
                                                        count = count,
                                                        breakH = breakH,
                                                        rowHProvider = rowHProvider
                                                    )
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 2.dp)
                                                    .semantics { traversalIndex = currentOrder.toFloat() },
                                                onClick = onConflictClick
                                            )
                                        }
                                    }

                                    // Live current-time indicator on today's column
                                    if (date == today && starts.isNotEmpty() &&
                                        nowMin >= starts[0] &&
                                        nowMin <= ends[(count - 1).coerceAtMost(ends.lastIndex)]
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .offset {
                                                    val nowY = minuteToYDp(nowMin, starts, ends, count, rowHProvider(), breakH)
                                                    IntOffset(0, (nowY - 3.dp).coerceAtLeast(0.dp).roundToPx())
                                                }
                                                .fillMaxWidth()
                                                .clearAndSetSemantics { hideFromAccessibility() },
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(cs.error)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(1.5.dp)
                                                    .background(cs.error)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Quiet inline evening strip nestled cleanly below the grid (never overlaps Period 8)
                    val highlightCapsule = hasNight || showEvening
                    val capLabel = when {
                        showEvening -> (if (hasNight) "夜间有课" else "夜间无课") + " · 点击收起"
                        hasNight -> "夜间有课 · 点击展开"
                        else -> "夜间无课"
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(eveningStripH),
                        contentAlignment = Alignment.Center
                    ) {
                        val capTint = if (highlightCapsule) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.78f)
                        TouchTargetBox(
                            onClick = { onToggleEvening(!showEvening) },
                            pressedScale = 0.94f,
                            role = Role.Button
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (highlightCapsule) cs.primaryContainer.copy(alpha = if (ext.isDark) 0.52f else 0.72f)
                                        else Color.Transparent
                                    )
                                    .padding(horizontal = 13.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (showEvening) R.drawable.ic_expand_less else R.drawable.ic_bedtime
                                    ),
                                    contentDescription = null,
                                    tint = capTint,
                                    modifier = Modifier.size(13.5.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = capLabel,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (highlightCapsule) FontWeight.SemiBold else FontWeight.Medium,
                                    color = capTint
                                )
                            }
                        }
                    }

                    // Smooth bottom clearance so scrolled evening content stays clear above floating dock
                    Spacer(Modifier.height(dockClearance))
                }
            }
        }
    }

    conflictSheetGroup?.let { (group, sheetDate) ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { conflictSheetGroup = null },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = cs.surface
        ) {
            ConflictGroupSheetContent(
                group = group,
                date = sheetDate,
                today = today,
                nowMin = nowMin,
                starts = starts,
                ends = ends,
                onSelectCourse = { selected ->
                    conflictSheetGroup = null
                    onOpenDetail(selected, sheetDate)
                }
            )
        }
    }
}

@Composable
private fun rememberStackedConflictCardModel(
    group: List<Item>
): StackedConflictCardModel = remember(group) {
    val primary = group.first()
    val secondary = group.getOrNull(1)
    val minStart = group.minOf { it.start }
    val maxEnd = group.maxOf { it.end }
    val loc = YIFormat.cleanLocation(primary.location)
    StackedConflictCardModel(
        primaryId = primary.id,
        primaryTitle = primary.title,
        primaryColor = primary.color,
        secondaryColor = secondary?.color ?: primary.color,
        groupSize = group.size,
        extraCount = (group.size - 1).coerceAtLeast(1),
        minStart = minStart,
        maxEnd = maxEnd,
        timeRange = "${Schedule.time(minStart)}-${Schedule.time(maxEnd)}",
        cleanLocation = loc,
        hasLocation = loc.isNotEmpty() && loc != "未排地点"
    )
}

@Composable
private fun StackedConflictCourseCardSlot(
    displayModel: StackedConflictCardModel,
    dayLabel: String,
    live: Boolean,
    heightTierState: State<GridCardHeightTier>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    StackedConflictCourseCard(
        displayModel = displayModel,
        dayLabel = dayLabel,
        live = live,
        heightTier = heightTierState.value,
        modifier = modifier,
        onClick = onClick
    )
}

@Composable
private fun StackedConflictCourseCard(
    displayModel: StackedConflictCardModel,
    dayLabel: String,
    live: Boolean,
    heightTier: GridCardHeightTier,
    modifier: Modifier,
    onClick: () -> Unit
) {
    WeekGridRecompositionProbe.onStackedConflictCardComposed?.invoke(displayModel.primaryId)
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val tone = ext.course(displayModel.primaryColor)
    val backTone = ext.course(displayModel.secondaryColor)
    val shape = GridCardShape
    val compact = heightTier.isCompact
    val medium = heightTier.isMedium

    val stateDesc = remember(live, displayModel.groupSize) {
        buildList {
            if (live) add("正在上课")
            add("时间冲突，共 ${displayModel.groupSize} 门课程")
        }.joinToString("，")
    }

    val mergedDescription = remember(
        dayLabel,
        displayModel.timeRange,
        displayModel.primaryTitle,
        displayModel.extraCount,
        displayModel.groupSize
    ) {
        buildList {
            if (dayLabel.isNotBlank()) add(dayLabel)
            add(displayModel.timeRange)
            add(displayModel.primaryTitle)
            add("另有 ${displayModel.extraCount} 门冲突课程")
            add("点击查看全部 ${displayModel.groupSize} 门冲突课程")
        }.joinToString("，")
    }

    val backgroundBrush = remember(tone.fillTop, tone.fillBottom) {
        Brush.verticalGradient(listOf(tone.fillTop, tone.fillBottom))
    }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                contentDescription = mergedDescription
                stateDescription = stateDesc
            }
            .springClickable(
                pressedScale = 0.95f,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        // Subtle stacked card layer peeking beneath to signal overlapping courses
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 3.dp, start = 2.dp)
                .clip(shape)
                .background(backTone.fillBottom.copy(alpha = if (ext.isDark) 0.72f else 0.85f))
                .border(0.75.dp, backTone.stroke, shape)
        )

        // Primary full-column card on top
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 3.dp, end = 2.dp)
                .let { m ->
                    if (live) m.shadow(4.dp, shape, ambientColor = tone.accent.copy(alpha = 0.38f))
                    else m
                }
                .clip(shape)
                .background(backgroundBrush)
                .border(
                    width = if (live) 1.4.dp else 0.9.dp,
                    color = if (live) tone.accent else cs.error.copy(alpha = 0.65f),
                    shape = shape
                )
                .padding(horizontal = 4.dp, vertical = if (compact) 2.5.dp else 4.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 1.dp)
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(tone.accent)
                )
                Spacer(Modifier.height(if (compact) 2.dp else 3.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CompactGridStatusChip(
                        label = "+${displayModel.extraCount}",
                        containerColor = cs.error,
                        contentColor = cs.onError,
                        narrow = false
                    )
                    if (live) {
                        CompactGridStatusChip(
                            label = "上课",
                            containerColor = tone.accent,
                            contentColor = tone.onAccent,
                            narrow = true
                        )
                    } else {
                        CompactGridStatusChip(
                            label = "冲突",
                            containerColor = cs.errorContainer,
                            contentColor = cs.onErrorContainer,
                            narrow = true
                        )
                    }
                }
                Spacer(Modifier.height(if (compact) 1.5.dp else 2.5.dp))

                Text(
                    text = displayModel.primaryTitle,
                    fontSize = if (compact) 9.sp else 10.sp,
                    lineHeight = if (compact) 10.8.sp else 12.2.sp,
                    fontWeight = FontWeight.Bold,
                    color = tone.ink,
                    maxLines = if (compact) 2 else 3,
                    overflow = TextOverflow.Ellipsis
                )

                if (!compact && displayModel.hasLocation && medium) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = displayModel.cleanLocation,
                        fontSize = 8.2.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = tone.ink.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ConflictGroupSheetContent(
    group: List<Item>,
    date: LocalDate,
    today: LocalDate,
    nowMin: Int,
    starts: IntArray,
    ends: IntArray,
    onSelectCourse: (Item) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val dayTitle = "${YIFormat.dayName(date.dayOfWeek.value)} ${date.monthValue}月${date.dayOfMonth}日"
    val gStart = group.minOf { it.start }
    val gEnd = group.maxOf { it.end }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "时间冲突 · 共 ${group.size} 门课程",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$dayTitle · ${Schedule.time(gStart)}–${Schedule.time(gEnd)}",
                    fontSize = 13.sp,
                    color = cs.onSurfaceVariant,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            PillBadge(
                text = "冲突 +${group.size - 1}",
                containerColor = cs.errorContainer,
                contentColor = cs.onErrorContainer
            )
        }

        Spacer(Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            group.forEach { item ->
                val tone = ext.course(item.color)
                val loc = YIFormat.cleanLocation(item.location)
                val hasLoc = loc.isNotEmpty() && loc != "未排地点"
                val live = date == today && !item.done && item.start <= nowMin && nowMin < item.end
                val period = if (item.type == "EVENT") "日程" else YIFormat.periodBadge(item.start, item.end, starts, ends)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ext.cardSurface,
                    border = BorderStroke(if (live) 1.3.dp else 0.75.dp, if (live) tone.accent else ext.subtleDivider),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .springClickable(
                            pressedScale = 0.98f,
                            role = Role.Button,
                            onClick = { onSelectCourse(item) }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(36.dp)
                                .clip(CircleShape)
                                .background(tone.accent)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (live) {
                                    PillBadge(
                                        text = "上课中",
                                        containerColor = tone.accent,
                                        contentColor = tone.onAccent,
                                        fontSize = 10.sp,
                                        horizontalPadding = 7.dp,
                                        verticalPadding = 2.dp
                                    )
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            val meta = buildList {
                                add("${Schedule.time(item.start)}–${Schedule.time(item.end)}")
                                if (period.isNotBlank()) add(period)
                                if (hasLoc) add(loc)
                                if (item.teacher.isNotBlank()) add(item.teacher)
                            }.joinToString(" · ")
                            Text(
                                text = meta,
                                fontSize = 12.5.sp,
                                color = cs.onSurfaceVariant,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_right),
                            contentDescription = null,
                            tint = cs.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodAxisRow(
    periodIndex: Int,
    startTimeLabel: String?,
    endTimeLabel: String?,
    showEndTimeState: State<Boolean>,
    axisW: Dp,
    breakH: Dp,
    rowHProvider: () -> Dp
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .layout { measurable, constraints ->
                val rowH = rowHProvider()
                val hPx = rowH.roundToPx().coerceIn(constraints.minHeight, constraints.maxHeight)
                val yPx = periodTopDp(periodIndex, rowH, breakH).roundToPx()
                val placeable = measurable.measure(constraints.copy(minHeight = hPx, maxHeight = hPx))
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, yPx)
                }
            }
            .width(axisW)
            .clearAndSetSemantics { hideFromAccessibility() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "${periodIndex + 1}",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = cs.onSurface,
            style = TnumTextStyle
        )
        if (startTimeLabel != null && endTimeLabel != null) {
            Text(
                text = startTimeLabel,
                fontSize = 7.8.sp,
                color = cs.onSurfaceVariant,
                style = TnumTextStyle,
                lineHeight = 9.5.sp
            )
            if (showEndTimeState.value) {
                Text(
                    text = endTimeLabel,
                    fontSize = 7.8.sp,
                    color = cs.onSurfaceVariant.copy(alpha = 0.62f),
                    style = TnumTextStyle,
                    lineHeight = 9.5.sp
                )
            }
        }
    }
}

@Composable
private fun BreakBand(label: String, topOffsetProvider: () -> Dp, height: Dp, axisW: Dp) {
    WeekGridRecompositionProbe.onBreakBandComposed?.invoke()
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Box(
        modifier = Modifier
            .offset { IntOffset(0, topOffsetProvider().roundToPx()) }
            .fillMaxWidth()
            .height(height)
            .background(ext.breakBandBg)
            .clearAndSetSemantics { hideFromAccessibility() }
    ) {
        val dashColor = cs.outlineVariant.copy(alpha = if (ext.isDark) 0.22f else 0.28f)
        Canvas(modifier = Modifier.fillMaxSize().padding(start = axisW)) {
            val cy = size.height / 2f
            drawLine(
                color = dashColor,
                start = Offset(10f, cy),
                end = Offset(size.width * 0.42f, cy),
                strokeWidth = 0.75f,
                pathEffect = BreakBandDashEffect
            )
            drawLine(
                color = dashColor,
                start = Offset(size.width * 0.58f, cy),
                end = Offset(size.width - 10f, cy),
                strokeWidth = 0.75f,
                pathEffect = BreakBandDashEffect
            )
        }
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.sp,
            color = cs.onSurfaceVariant.copy(alpha = 0.62f),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(start = axisW)
        )
    }
}

@Composable
private fun rememberGridCourseCardModel(
    item: Item,
    starts: IntArray,
    ends: IntArray
): GridCourseCardModel = remember(item.location, item.start, item.end, item.type, starts, ends) {
    val loc = YIFormat.cleanLocation(item.location)
    GridCourseCardModel(
        cleanLocation = loc,
        hasLocation = loc.isNotEmpty() && loc != "未排地点",
        timeRange = "${Schedule.time(item.start)}-${Schedule.time(item.end)}",
        periodLabel = if (item.type == "EVENT") "日程" else YIFormat.periodBadge(item.start, item.end, starts, ends)
    )
}

@Composable
private fun GridCourseCardSlot(
    item: Item,
    dayLabel: String,
    displayModel: GridCourseCardModel,
    conflict: Boolean,
    live: Boolean,
    heightTierState: State<GridCardHeightTier>,
    modifier: Modifier,
    onClick: () -> Unit
) {
    GridCourseCard(
        item = item,
        dayLabel = dayLabel,
        displayModel = displayModel,
        conflict = conflict,
        live = live,
        heightTier = heightTierState.value,
        modifier = modifier,
        onClick = onClick
    )
}

@Composable
internal fun GridCourseCard(
    item: Item,
    dayLabel: String,
    starts: IntArray,
    ends: IntArray,
    conflict: Boolean,
    live: Boolean,
    cardHeight: Dp,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val displayModel = rememberGridCourseCardModel(item, starts, ends)
    GridCourseCard(
        item = item,
        dayLabel = dayLabel,
        displayModel = displayModel,
        conflict = conflict,
        live = live,
        heightTier = GridCardHeightTier.fromHeight(cardHeight),
        modifier = modifier,
        onClick = onClick
    )
}

@Composable
internal fun GridCourseCard(
    item: Item,
    dayLabel: String,
    displayModel: GridCourseCardModel,
    conflict: Boolean,
    live: Boolean,
    heightTier: GridCardHeightTier,
    modifier: Modifier,
    onClick: () -> Unit
) {
    WeekGridRecompositionProbe.onGridCourseCardComposed?.invoke(item.id)
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val compact = heightTier.isCompact
    val tall = heightTier.isTall
    val medium = heightTier.isMedium
    val loc = displayModel.cleanLocation
    val hasLoc = displayModel.hasLocation

    AccessibleScheduleCard(
        item = item,
        dayLabel = dayLabel,
        timeRangeLabel = displayModel.timeRange,
        periodLabel = displayModel.periodLabel,
        live = live,
        conflict = conflict,
        onClick = onClick,
        modifier = modifier,
        pressedScale = 0.95f,
        cardShape = GridCardShape,
        borderWidth = if (live) 1.4.dp else 0.75.dp,
        liveElevation = if (live) 4.dp else 0.dp,
        cardContentPadding = PaddingValues(
            horizontal = if (conflict) 3.dp else 4.5.dp,
            vertical = if (compact) 3.dp else 4.5.dp
        )
    ) { tone, _ ->
        // Sleek top edge accent bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 1.dp)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(tone.accent)
        )
        Spacer(Modifier.height(if (compact) 2.dp else 3.5.dp))

        // Explicit compact status indicators so live/conflict/done are not visual-only
        if (live || conflict || item.done) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (live) {
                    CompactGridStatusChip(
                        label = if (conflict) "上课" else "上课中",
                        containerColor = tone.accent,
                        contentColor = tone.onAccent,
                        narrow = conflict
                    )
                }
                if (conflict) {
                    CompactGridStatusChip(
                        label = "冲突",
                        containerColor = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                        narrow = true
                    )
                }
                if (item.done) {
                    CompactGridStatusChip(
                        label = if (conflict) "已完" else "已完成",
                        containerColor = cs.surfaceContainerHighest,
                        contentColor = cs.onSurfaceVariant,
                        narrow = conflict
                    )
                }
            }
            Spacer(Modifier.height(if (compact) 1.5.dp else 2.5.dp))
        }

        // Crisp course title (gets extra lines when no location pill is needed)
        Text(
            text = item.title,
            fontSize = when {
                conflict -> 8.8.sp
                compact -> 9.2.sp
                else -> 10.5.sp
            },
            lineHeight = when {
                conflict -> 10.5.sp
                compact -> 11.sp
                else -> 13.sp
            },
            fontWeight = FontWeight.Bold,
            color = tone.ink.copy(alpha = if (item.done) 0.56f else 1f),
            textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
            maxLines = when {
                compact -> 2
                !hasLoc && tall -> 4
                else -> 3
            },
            overflow = TextOverflow.Ellipsis
        )

        // High-anchored translucent location card: starts right beneath the title and expands
        // smoothly into the taller card space so long building/room names stay fully legible
        if (!compact && hasLoc) {
            Spacer(Modifier.height(if (tall) 5.dp else 4.dp))
            val locMaxLines = when {
                conflict -> 2
                tall -> 5
                medium -> 3
                else -> 2
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(GridLocationPillShape)
                    .background(tone.chipBg)
                    .border(
                        width = 0.5.dp,
                        color = if (ext.isDark) Color.White.copy(alpha = 0.08f) else tone.stroke.copy(alpha = 0.45f),
                        shape = GridLocationPillShape
                    )
                    .padding(
                        horizontal = if (conflict) 2.5.dp else 4.dp,
                        vertical = if (tall) 3.dp else 2.dp
                    )
            ) {
                Text(
                    text = loc,
                    fontSize = if (conflict) 7.5.sp else 8.8.sp,
                    lineHeight = if (conflict) 9.5.sp else 11.2.sp,
                    fontWeight = FontWeight.Medium,
                    color = tone.ink.copy(alpha = if (ext.isDark) 0.92f else 0.88f),
                    maxLines = locMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CompactGridStatusChip(
    label: String,
    containerColor: Color,
    contentColor: Color,
    narrow: Boolean
) {
    Box(
        modifier = Modifier
            .clip(CompactStatusChipShape)
            .background(containerColor)
            .padding(horizontal = if (narrow) 2.dp else 3.5.dp, vertical = 0.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = if (narrow) 6.8.sp else 7.5.sp,
            lineHeight = if (narrow) 8.5.sp else 9.5.sp,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun DayTimelineStage(
    items: List<Item>,
    termMonday: LocalDate,
    zone: ZoneId,
    starts: IntArray,
    ends: IntArray,
    monday: LocalDate,
    selectedDate: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
    onMoveDay: (Int) -> Unit,
    onAddEvent: () -> Unit,
    onOpenDetail: (Item, LocalDate) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val density = LocalDensity.current
    val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val today = remember(zone) { LocalDate.now(zone) }
    val nowMin = remember(zone) {
        val nowZdt = ZonedDateTime.now(zone)
        nowZdt.hour * 60 + nowZdt.minute
    }
    val weekItems = rememberWeekItems(items, monday, termMonday)
    val dayItems = remember(weekItems, items, monday, selectedDate, termMonday) {
        val selectedIndex = (0 until 7).firstOrNull {
            monday.plusDays(it.toLong()) == selectedDate
        }
        if (selectedIndex != null) weekItems[selectedIndex]
        else Schedule.on(items, selectedDate, termMonday)
    }
    val conflictIds = remember(dayItems) {
        if (dayItems.size <= 1) emptySet()
        else overlapGroups(dayItems)
            .filter { it.size > 1 }
            .flatten()
            .map { it.id }
            .toSet()
    }
    var dragAccum by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(selectedDate) {
                detectHorizontalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount -> dragAccum += dragAmount },
                    onDragEnd = {
                        if (abs(dragAccum) > 90f) onMoveDay(if (dragAccum < 0f) 1 else -1)
                        dragAccum = 0f
                    }
                )
            }
    ) {
        // Elevated 7-day selector strip with multi-colored workload dots
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 10.dp),
            shape = RoundedCornerShape(20.dp),
            color = ext.cardSurface,
            border = BorderStroke(0.65.dp, ext.subtleDivider)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 7.dp)
            ) {
                for (d in 0 until 7) {
                    val date = monday.plusDays(d.toLong())
                    val active = date == selectedDate
                    val isToday = date == today
                    val listForDay = weekItems[d]
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                when {
                                    active -> cs.primary
                                    isToday -> cs.primaryContainer
                                    else -> Color.Transparent
                                }
                            )
                            .clickable { onSelectDate(date) }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = YIFormat.dayName(d + 1),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = when {
                                active -> cs.onPrimary.copy(alpha = 0.88f)
                                isToday -> cs.onPrimaryContainer
                                else -> cs.onSurfaceVariant
                            }
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = date.dayOfMonth.toString(),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                active -> cs.onPrimary
                                isToday -> cs.onPrimaryContainer
                                else -> cs.onSurface
                            },
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                            modifier = Modifier.height(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listForDay.take(3).forEach { item ->
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (active) cs.onPrimary.copy(alpha = 0.85f)
                                            else ext.course(item.color).accent
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = navBottomDp + 86.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Daily Rhythm Hero Card
            item {
                val courses = remember(dayItems) { dayItems.count { it.type != "EVENT" } }
                val events = dayItems.size - courses
                val (morningCount, afternoonCount, eveningCount) = remember(dayItems) {
                    Triple(
                        dayItems.count { it.start < 780 },
                        dayItems.count { it.start in 780..1079 },
                        dayItems.count { it.start >= 1080 }
                    )
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = ext.cardSurface,
                    border = BorderStroke(0.65.dp, ext.subtleDivider),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${selectedDate.monthValue}月${selectedDate.dayOfMonth}日 ${YIFormat.dayName(selectedDate.dayOfWeek.value)}",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = when {
                                        dayItems.isEmpty() -> "全天空闲，适合专注自习或休息"
                                        courses > 0 && events > 0 -> "$courses 节课程 · $events 项日程"
                                        courses > 0 -> "$courses 节课程"
                                        else -> "$events 项日程"
                                    },
                                    fontSize = 12.5.sp,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            PillBadge(
                                text = "${dayItems.size} 项安排",
                                containerColor = cs.primaryContainer,
                                contentColor = cs.onPrimaryContainer
                            )
                        }
                        if (dayItems.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DaySlotSegment("上午", morningCount, cs.primary, Modifier.weight(1f))
                                DaySlotSegment("下午", afternoonCount, ext.category(YICategory.EMERALD).fg, Modifier.weight(1f))
                                DaySlotSegment("晚间", eveningCount, ext.category(YICategory.INDIGO).fg, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (dayItems.isEmpty()) {
                item {
                    ExpressiveEmptyState(
                        iconRes = R.drawable.ic_event_available,
                        title = "当天暂无课程与日程",
                        subtitle = "点按下方按钮为当天快速添加自习、会议或待办事项。",
                        actionLabel = "添加日程",
                        actionIcon = R.drawable.ic_add,
                        onAction = onAddEvent
                    )
                }
            } else {
                val dayLabel = "${selectedDate.monthValue}月${selectedDate.dayOfMonth}日 ${YIFormat.dayName(selectedDate.dayOfWeek.value)}"
                itemsIndexed(dayItems, key = { idx, it -> "${it.id}_$idx" }) { idx, item ->
                    Column {
                        if (idx > 0) {
                            val gap = item.start - dayItems[idx - 1].end
                            if (gap >= 90) {
                                FreeGapCue(gap)
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                        val live = selectedDate == today && !item.done && item.start <= nowMin && nowMin < item.end
                        TimelineEntryRow(
                            item = item,
                            dayLabel = dayLabel,
                            starts = starts,
                            ends = ends,
                            isLast = idx == dayItems.lastIndex,
                            live = live,
                            conflict = item.id in conflictIds,
                            onClick = { onOpenDetail(item, selectedDate) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DaySlotSegment(label: String, count: Int, accent: Color, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, fontSize = 10.5.sp, color = cs.onSurfaceVariant)
            Text(
                text = if (count == 0) "空" else "${count}项",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (count > 0) accent else cs.onSurfaceVariant.copy(alpha = 0.5f)
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.5.dp)
                .clip(CircleShape)
                .background(if (count > 0) accent.copy(alpha = 0.82f) else cs.surfaceContainer)
        )
    }
}

@Composable
private fun FreeGapCue(gapMinutes: Int) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 66.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(18.dp)
                .height(1.dp)
                .background(ext.gridHairline)
        )
        Text(
            text = "  空闲 ${YIFormat.durationLabel(gapMinutes)}  ",
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = cs.onSurfaceVariant.copy(alpha = 0.78f)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(ext.gridHairline)
        )
    }
}

@Composable
internal fun TimelineEntryRow(
    item: Item,
    dayLabel: String,
    starts: IntArray,
    ends: IntArray,
    isLast: Boolean,
    live: Boolean,
    conflict: Boolean = false,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)
    val isEvent = item.type == "EVENT"
    val periodTag = if (isEvent) "日程" else YIFormat.periodBadge(item.start, item.end, starts, ends).ifEmpty { "课程" }
    val timeRange = "${Schedule.time(item.start)}-${Schedule.time(item.end)}"

    AccessibleScheduleCard(
        item = item,
        dayLabel = dayLabel,
        timeRangeLabel = timeRange,
        periodLabel = periodTag,
        live = live,
        conflict = conflict,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        pressedScale = 0.98f,
        cardShape = RoundedCornerShape(18.dp),
        borderWidth = if (live) 1.5.dp else 0.85.dp,
        cardContentPadding = PaddingValues(horizontal = 15.dp, vertical = 13.dp),
        leadingContent = {
            Column(
                modifier = Modifier
                    .width(52.dp)
                    .padding(top = 6.dp, end = 8.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = Schedule.time(item.start),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (live) tone.accent else cs.onSurface,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = Schedule.time(item.end),
                    fontSize = 11.sp,
                    color = cs.onSurfaceVariant,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }

            // Decorative timeline dot and vertical connector hidden from TalkBack
            Column(
                modifier = Modifier
                    .width(18.dp)
                    .fillMaxHeight()
                    .padding(top = 10.dp)
                    .clearAndSetSemantics { hideFromAccessibility() },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(if (live) 12.dp else 9.dp)
                        .clip(CircleShape)
                        .background(tone.accent)
                        .let { m ->
                            if (live) m.border(2.dp, tone.accent.copy(alpha = 0.3f), CircleShape) else m
                        }
                )
                if (!isLast) {
                    Box(
                        modifier = Modifier
                            .padding(top = 5.dp)
                            .width(1.5.dp)
                            .weight(1f)
                            .background(ext.gridHairline)
                    )
                }
            }

            Spacer(Modifier.width(8.dp))
        }
    ) { cardTone, _ ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            PillBadge(
                text = periodTag,
                containerColor = cardTone.accent.copy(alpha = 0.14f),
                contentColor = cardTone.accent,
                fontSize = 11.sp,
                horizontalPadding = 8.dp,
                verticalPadding = 2.5.dp
            )
            if (conflict) {
                PillBadge(
                    text = "时间冲突",
                    containerColor = cs.errorContainer,
                    contentColor = cs.onErrorContainer,
                    fontSize = 10.5.sp,
                    horizontalPadding = 8.dp,
                    verticalPadding = 2.5.dp
                )
            }
            if (item.done) {
                PillBadge(
                    text = "已完成",
                    containerColor = cs.surfaceContainerHighest,
                    contentColor = cs.onSurfaceVariant,
                    fontSize = 10.5.sp,
                    horizontalPadding = 8.dp,
                    verticalPadding = 2.5.dp
                )
            }
            Spacer(Modifier.weight(1f))
            if (live) {
                PillBadge(
                    text = if (isEvent) "进行中" else "正在上课",
                    containerColor = cardTone.accent,
                    contentColor = cardTone.onAccent,
                    fontSize = 10.5.sp,
                    horizontalPadding = 8.dp,
                    verticalPadding = 2.5.dp
                )
            } else if (item.reminder >= 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_notifications),
                        contentDescription = null,
                        tint = cardTone.ink.copy(alpha = 0.65f),
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = if (item.reminder == 0) "准点提醒" else "${item.reminder}分前",
                        fontSize = 11.sp,
                        color = cardTone.ink.copy(alpha = 0.7f)
                    )
                }
            }
        }

        Spacer(Modifier.height(7.dp))
        Text(
            text = (if (item.done) "✓ " else "") + item.title,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.Bold,
            color = cardTone.ink.copy(alpha = if (item.done) 0.62f else 1f),
            textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None
        )

        val loc = YIFormat.cleanLocation(item.location)
        val showLoc = loc.isNotEmpty() && loc != "未排地点"
        val showTeacher = item.teacher.isNotEmpty()
        if (showLoc || showTeacher) {
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showLoc) {
                    Icon(
                        painter = painterResource(R.drawable.ic_location),
                        contentDescription = null,
                        tint = cardTone.ink.copy(alpha = 0.7f),
                        modifier = Modifier.size(13.5.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = loc,
                        fontSize = 12.5.sp,
                        color = cardTone.ink.copy(alpha = 0.86f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = showTeacher)
                    )
                }
                if (showTeacher) {
                    if (showLoc) Spacer(Modifier.width(10.dp))
                    Icon(
                        painter = painterResource(R.drawable.ic_person),
                        contentDescription = null,
                        tint = cardTone.ink.copy(alpha = 0.7f),
                        modifier = Modifier.size(13.5.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = item.teacher,
                        fontSize = 12.5.sp,
                        color = cardTone.ink.copy(alpha = 0.86f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
internal fun CatalogListStage(
    items: List<Item>,
    termMonday: LocalDate,
    monday: LocalDate,
    onOpenDetail: (Item) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val density = LocalDensity.current
    val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    var query by remember { mutableStateOf("") }
    var filterTab by remember { mutableIntStateOf(0) }

    val filtered = remember(items, query, filterTab) {
        val q = query.trim().lowercase()
        items.filter { item ->
            val typeOk = when (filterTab) {
                1 -> item.type != "EVENT"
                2 -> item.type == "EVENT"
                else -> true
            }
            val qOk = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.location.lowercase().contains(q) ||
                item.teacher.lowercase().contains(q)
            typeOk && qOk
        }.sortedWith(compareBy<Item> { it.day }.thenBy { it.start })
    }

    val grouped = remember(filtered) { filtered.groupBy { it.day } }
    val courseCount = remember(items) { items.count { it.type != "EVENT" } }
    val eventCount = items.size - courseCount

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = navBottomDp + 86.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ext.cardSurface,
                border = BorderStroke(0.65.dp, ext.subtleDivider),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = MinTouchTargetSize)
                        .padding(start = 14.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_school),
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    YILabeledTextInput(
                        value = query,
                        onValueChange = { query = it },
                        accessibilityLabel = "搜索课程、教室或教师",
                        placeholder = "搜索课程、教室或教师…",
                        singleLine = true,
                        textStyle = TextStyle(color = cs.onSurface, fontSize = 13.5.sp),
                        placeholderColor = cs.onSurfaceVariant.copy(alpha = 0.72f),
                        cursorBrush = SolidColor(cs.primary),
                        modifier = Modifier.weight(1f)
                    )
                    AnimatedVisibility(visible = query.isNotEmpty()) {
                        TouchTargetBox(
                            onClick = { query = "" },
                            pressedScale = 0.88f,
                            role = Role.Button,
                            description = "清空搜索"
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val chips = listOf(
                    "全部 ${items.size}",
                    "课程 $courseCount",
                    "日程 $eventCount"
                )
                chips.forEachIndexed { idx, label ->
                    val on = filterTab == idx
                    TouchTargetBox(
                        onClick = { filterTab = idx },
                        pressedScale = 0.94f,
                        role = Role.Tab
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (on) cs.primary else ext.cardSurface,
                            border = if (on) null else BorderStroke(0.65.dp, ext.subtleDivider)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                color = if (on) cs.onPrimary else cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                val wk = Schedule.week(monday, termMonday)
                if (wk in 1..30) {
                    Text(
                        text = "第 $wk 周",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant
                    )
                }
            }
        }

        grouped.forEach { (day, list) ->
            item(key = "hdr_$day") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 6.dp, top = 14.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = YIFormat.dayName(day),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${list.size} 项",
                        fontSize = 11.5.sp,
                        color = cs.onSurfaceVariant.copy(alpha = 0.72f)
                    )
                }
            }
            groupedCardItems(
                items = list,
                key = { _, item -> "catalog_${day}_${item.id}" },
                contentType = { _, _ -> "catalog_row" }
            ) { _, item, position ->
                CatalogListRow(
                    item = item,
                    showDivider = position == GroupedCardPosition.TOP || position == GroupedCardPosition.MIDDLE,
                    onClick = { onOpenDetail(item) }
                )
            }
        }
    }
}

@Composable
private fun CatalogListRow(
    item: Item,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)
    ScheduleVirtualizationProbe.onCatalogRowComposed?.invoke(item.id)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(tone.accent)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.width(46.dp)) {
                Text(
                    text = Schedule.time(item.start),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Text(
                    text = Schedule.time(item.end),
                    fontSize = 11.sp,
                    color = cs.onSurfaceVariant,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = (if (item.done) "✓ " else "") + item.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface.copy(alpha = if (item.done) 0.6f else 1f),
                    textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val loc = YIFormat.cleanLocation(item.location).takeIf { it.isNotEmpty() && it != "未排地点" }
                val meta = listOfNotNull(loc, item.teacher.takeIf { it.isNotEmpty() }).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = meta,
                        fontSize = 12.sp,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            val badge = if (item.date.isEmpty()) item.weeks else item.date.takeLast(5)
            Text(
                text = badge,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = cs.onSurfaceVariant
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 32.dp, end = 16.dp),
                thickness = 0.6.dp,
                color = ext.subtleDivider
            )
        }
    }
}

private fun overlapGroups(items: List<Item>): List<List<Item>> {
    ScheduleVirtualizationProbe.onOverlapGroupsCalled?.invoke()
    val groups = mutableListOf<MutableList<Item>>()
    for (item in items) {
        val last = groups.lastOrNull()
        if (last != null && last.any { Schedule.overlaps(it, item) }) {
            last.add(item)
        } else {
            groups.add(mutableListOf(item))
        }
    }
    return groups
}

private fun periodTopDp(periodIndex: Int, rowH: Dp, breakH: Dp): Dp {
    val gaps = (if (periodIndex >= 4) 1 else 0) + (if (periodIndex >= 8) 1 else 0)
    return rowH * periodIndex + breakH * gaps
}

private fun totalGridHeight(count: Int, rowH: Dp, breakH: Dp): Dp {
    val gaps = (if (count > 4) 1 else 0) + (if (count > 8) 1 else 0)
    return rowH * count + breakH * gaps
}

private fun minuteToYDp(
    minute: Int,
    starts: IntArray,
    ends: IntArray,
    count: Int,
    rowH: Dp,
    breakH: Dp
): Dp {
    val pos = YIFormat.minutePosition(minute, starts, ends).coerceAtMost(count.toFloat())
    if (pos >= count) return totalGridHeight(count, rowH, breakH)
    val idx = floor(pos).toInt().coerceIn(0, count - 1)
    val frac = pos - idx
    if (frac == 0f && idx > 0 && (idx == 4 || idx == 8) && minute <= ends[idx - 1]) {
        return periodTopDp(idx - 1, rowH, breakH) + rowH
    }
    return periodTopDp(idx, rowH, breakH) + rowH * frac
}

private fun cardHeightDp(
    startMin: Int,
    endMin: Int,
    starts: IntArray,
    ends: IntArray,
    count: Int,
    rowH: Dp,
    breakH: Dp
): Dp {
    val topDp = minuteToYDp(startMin, starts, ends, count, rowH, breakH)
    val bottomDp = minuteToYDp(endMin, starts, ends, count, rowH, breakH)
    return (bottomDp - topDp - 4.dp).coerceAtLeast(40.dp)
}

private fun Modifier.scheduleCardSlotLayout(
    startMin: Int,
    endMin: Int,
    starts: IntArray,
    ends: IntArray,
    count: Int,
    breakH: Dp,
    rowHProvider: () -> Dp
): Modifier = this.layout { measurable, constraints ->
    val rowH = rowHProvider()
    val topDp = minuteToYDp(startMin, starts, ends, count, rowH, breakH)
    val bottomDp = minuteToYDp(endMin, starts, ends, count, rowH, breakH)
    val cardHDp = (bottomDp - topDp - 4.dp).coerceAtLeast(MinTouchTargetSize)
    val hPx = cardHDp.roundToPx().coerceIn(constraints.minHeight, constraints.maxHeight)
    val yPx = (topDp + 2.dp).roundToPx()
    val placeable = measurable.measure(constraints.copy(minHeight = hPx, maxHeight = hPx))
    layout(placeable.width, placeable.height) {
        placeable.placeRelative(0, yPx)
    }
}
