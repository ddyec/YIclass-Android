package com.ddyec.yiclass.ui.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.ui.components.*
import com.ddyec.yiclass.ui.theme.LocalYIColors
import com.ddyec.yiclass.ui.theme.YICategory
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.floor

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
            onModeChange = onModeChange,
            onStep = { delta -> if (mode == 1) onMoveDay(delta) else onShiftWeek(delta) },
            onOpenWeekPicker = onOpenWeekPicker
        )

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Frosted schedule selector pill
        Surface(
            shape = CircleShape,
            color = cs.surfaceContainerLowest,
            border = BorderStroke(0.85.dp, cs.outlineVariant.copy(alpha = 0.75f)),
            shadowElevation = if (ext.isDark) 0.dp else 1.5.dp,
            modifier = Modifier
                .height(38.dp)
                .springClickable(
                    pressedScale = 0.95f,
                    role = Role.Button,
                    description = "课表与导入",
                    onClick = onOpenTools
                )
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_layers),
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = tableTitle,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp)
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(Modifier.weight(1f))

        CompactPillButton(
            text = if (mode == 1) "本日" else "本周",
            primary = false,
            onClick = onJumpToday,
            modifier = Modifier.height(36.dp)
        )

        Spacer(Modifier.width(8.dp))

        // Expressive primary squircle add button
        val addShape = RoundedCornerShape(13.dp)
        Box(
            modifier = Modifier
                .size(38.dp)
                .shadow(
                    elevation = if (ext.isDark) 3.dp else 4.dp,
                    shape = addShape,
                    ambientColor = cs.primary.copy(alpha = 0.35f),
                    spotColor = cs.primary.copy(alpha = 0.3f)
                )
                .clip(addShape)
                .background(
                    Brush.linearGradient(
                        listOf(lerpColor(cs.primary, Color.White, 0.14f), cs.primary)
                    )
                )
                .springClickable(
                    pressedScale = 0.90f,
                    role = Role.Button,
                    description = "添加课程",
                    onClick = onAddCourse
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = null,
                tint = cs.onPrimary,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
private fun ScheduleNavigatorRow(
    mode: Int,
    monday: LocalDate,
    selectedDate: LocalDate,
    termMonday: LocalDate,
    onModeChange: (Int) -> Unit,
    onStep: (Int) -> Unit,
    onOpenWeekPicker: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val weekNum = Schedule.week(monday, termMonday)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .springClickable(
                    pressedScale = 0.88f,
                    description = if (mode == 1) "前一天" else "上一周",
                    onClick = { onStep(-1) }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_left),
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .springClickable(
                    pressedScale = 0.97f,
                    description = "跳转周次",
                    onClick = onOpenWeekPicker
                )
                .padding(horizontal = 4.dp, vertical = 4.dp),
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
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = cs.onSurface,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "${monday.monthValue}月${monday.dayOfMonth}日",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurfaceVariant,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .springClickable(
                    pressedScale = 0.88f,
                    description = if (mode == 1) "后一天" else "下一周",
                    onClick = { onStep(1) }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        ExpressiveSegmentedControl(
            labels = listOf("周", "日", "列表"),
            selectedIndex = mode,
            onSelect = onModeChange,
            height = 34.dp,
            fontSize = 12.5.sp,
            modifier = Modifier.width(126.dp)
        )
    }
}

/** Compact live context strip directly above the Week Grid: shows live class, next class, or day pulse. */
@Composable
private fun LivePulseRibbon(
    items: List<Item>,
    selectedDate: LocalDate,
    termMonday: LocalDate,
    zone: ZoneId,
    onOpenDetail: (Item, LocalDate) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val now = ZonedDateTime.now(zone)
    val today = now.toLocalDate()
    val nowMin = now.hour * 60 + now.minute

    val todayItems = remember(items, today, termMonday) {
        Schedule.on(items, today, termMonday).filter { !it.done }
    }
    val activeNow = todayItems.firstOrNull { it.start <= nowMin && nowMin < it.end }
    val nextToday = todayItems.firstOrNull { it.start > nowMin }
    val selectedDayItems = remember(items, selectedDate, termMonday) {
        Schedule.on(items, selectedDate, termMonday)
    }

    val targetItem = activeNow ?: nextToday ?: selectedDayItems.firstOrNull()
    val targetDate = if (activeNow != null || nextToday != null) today else selectedDate

    val dotColor: Color
    val badgeLabel: String
    val summary: String
    val rightTag: String

    when {
        activeNow != null -> {
            val tone = ext.course(activeNow.color)
            dotColor = tone.accent
            badgeLabel = "进行中"
            val loc = YIFormat.cleanLocation(activeNow.location)
            summary = activeNow.title + if (loc.isNotEmpty() && loc != "未排地点") " · $loc" else ""
            rightTag = "剩 ${activeNow.end - nowMin}分"
        }
        nextToday != null -> {
            val tone = ext.course(nextToday.color)
            dotColor = tone.accent
            badgeLabel = "下一节"
            val loc = YIFormat.cleanLocation(nextToday.location)
            summary = "${Schedule.time(nextToday.start)} ${nextToday.title}" +
                if (loc.isNotEmpty() && loc != "未排地点") " · $loc" else ""
            rightTag = YIFormat.durationLabel(nextToday.start - nowMin) + "后"
        }
        else -> {
            val courses = selectedDayItems.count { it.type != "EVENT" }
            val events = selectedDayItems.size - courses
            dotColor = cs.primary
            badgeLabel = YIFormat.dayName(selectedDate.dayOfWeek.value)
            summary = when {
                selectedDayItems.isEmpty() -> "当天暂无排课，自由安排学习节奏"
                courses > 0 && events > 0 -> "共 $courses 节课程 · $events 项日程"
                courses > 0 -> "共 $courses 节课程 · 首节 ${Schedule.time(selectedDayItems.first().start)}"
                else -> "共 $events 项日程"
            }
            rightTag = if (selectedDayItems.isEmpty()) "空闲" else "${selectedDayItems.size} 项"
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .padding(bottom = 8.dp)
            .let { m ->
                if (targetItem != null) {
                    m.springClickable(pressedScale = 0.98f) { onOpenDetail(targetItem, targetDate) }
                } else m
            },
        shape = RoundedCornerShape(14.dp),
        color = cs.surfaceContainerLowest.copy(alpha = if (ext.isDark) 0.92f else 0.96f),
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = badgeLabel,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = dotColor,
                maxLines = 1
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = summary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            PillBadge(
                text = rightTag,
                containerColor = dotColor.copy(alpha = if (ext.isDark) 0.20f else 0.12f),
                contentColor = dotColor,
                fontSize = 10.5.sp,
                horizontalPadding = 8.dp,
                verticalPadding = 2.5.dp
            )
        }
    }
}

@Composable
private fun WeekGridStage(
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
    val today = remember(zone) { LocalDate.now(zone) }
    val nowZdt = ZonedDateTime.now(zone)
    val nowMin = nowZdt.hour * 60 + nowZdt.minute
    val axisW = 38.dp
    val nightStart = if (starts.size > 8) starts[8] else 1140

    val hasNight = remember(items, selectedDate, termMonday, nightStart) {
        Schedule.on(items, selectedDate, termMonday).any { !it.done && it.start >= nightStart }
    }
    val showEvening = eveningOverride == true
    val count = if (showEvening) 10 else 8

    var dragAccum by remember { mutableFloatStateOf(0f) }

    Column(modifier = Modifier.fillMaxSize()) {
        LivePulseRibbon(
            items = items,
            selectedDate = selectedDate,
            termMonday = termMonday,
            zone = zone,
            onOpenDetail = onOpenDetail
        )

        // Elevated editorial sheet hosting weekday bar + custom Canvas timetable
        val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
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
            shape = sheetShape,
            color = cs.surfaceContainerLowest,
            border = BorderStroke(0.75.dp, ext.gridHairline)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Weekday Header Strip with squircle active pill & colored workload dots
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(axisW)
                            .height(50.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${monday.monthValue}月",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurfaceVariant,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }

                    for (d in 0 until 7) {
                        val date = monday.plusDays(d.toLong())
                        val isSelected = date == selectedDate
                        val isToday = date == today
                        val dayItems = remember(items, date, termMonday) {
                            Schedule.on(items, date, termMonday)
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectDate(date) }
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
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(9.dp))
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
                                    fontSize = 13.sp,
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
                                modifier = Modifier.height(4.dp)
                            ) {
                                val dots = dayItems.take(3)
                                dots.forEach { it ->
                                    Box(
                                        modifier = Modifier
                                            .size(3.5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isSelected) ext.course(it.color).accent
                                                else ext.course(it.color).accent.copy(alpha = 0.72f)
                                            )
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.75.dp, color = ext.gridHairline)

                // Exact viewport-measured timetable grid (ZERO overlap on any screen size!)
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    val capsuleReserve = 46.dp
                    val breakH = 18.dp
                    val availFor8 = (maxHeight - capsuleReserve - breakH).coerceAtLeast(380.dp)
                    val rowH = (availFor8 / 8f).coerceIn(48.dp, 72.dp)
                    val totalH = totalGridHeight(count, rowH, breakH)
                    val scrollState = rememberScrollState()

                    LaunchedEffect(showEvening) {
                        if (showEvening) {
                            scrollState.animateScrollTo(scrollState.maxValue)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(end = 4.dp, bottom = if (showEvening) 54.dp else 46.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(totalH)
                        ) {
                            // 1. Custom Canvas: column washes, crisp hairlines, vertical day dividers
                            val selectedDayIndex = (0 until 7).firstOrNull {
                                monday.plusDays(it.toLong()) == selectedDate
                            } ?: -1
                            val hairlineColor = ext.gridHairline
                            val activeColTint = cs.primary.copy(alpha = if (ext.isDark) 0.065f else 0.042f)

                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val axisPx = axisW.toPx()
                                val colW = (size.width - axisPx) / 7f

                                if (selectedDayIndex >= 0) {
                                    drawRect(
                                        color = activeColTint,
                                        topLeft = Offset(axisPx + selectedDayIndex * colW, 0f),
                                        size = androidx.compose.ui.geometry.Size(colW, size.height)
                                    )
                                }

                                // Subtle vertical column hairlines
                                for (c in 1 until 7) {
                                    val x = axisPx + c * colW
                                    drawLine(
                                        color = hairlineColor.copy(alpha = 0.42f),
                                        start = Offset(x, 0f),
                                        end = Offset(x, size.height),
                                        strokeWidth = 0.75.dp.toPx()
                                    )
                                }

                                // Horizontal period hairlines
                                for (i in 1 until count) {
                                    if (i == 4 || i == 8) continue
                                    val y = periodTopDp(i, rowH, breakH).toPx()
                                    drawLine(
                                        color = hairlineColor.copy(alpha = 0.6f),
                                        start = Offset(axisPx, y),
                                        end = Offset(size.width, y),
                                        strokeWidth = 0.75.dp.toPx()
                                    )
                                }
                            }

                            // 2. Break bands (4 + 4 + 2 academic rhythm)
                            if (count > 4) {
                                BreakBand(
                                    label = "午 休",
                                    topOffset = rowH * 4,
                                    height = breakH,
                                    axisW = axisW
                                )
                            }
                            if (count > 8) {
                                BreakBand(
                                    label = "晚 间",
                                    topOffset = rowH * 8 + breakH,
                                    height = breakH,
                                    axisW = axisW
                                )
                            }

                            // 3. Left period axis column
                            for (i in 0 until count) {
                                val y = periodTopDp(i, rowH, breakH)
                                Column(
                                    modifier = Modifier
                                        .offset(y = y)
                                        .width(axisW)
                                        .height(rowH),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = "${i + 1}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = cs.onSurface,
                                        style = TextStyle(fontFeatureSettings = "tnum")
                                    )
                                    if (i < starts.size && i < ends.size) {
                                        Text(
                                            text = Schedule.time(starts[i]),
                                            fontSize = 8.sp,
                                            color = cs.onSurfaceVariant,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            lineHeight = 10.sp
                                        )
                                        Text(
                                            text = Schedule.time(ends[i]),
                                            fontSize = 8.sp,
                                            color = cs.onSurfaceVariant.copy(alpha = 0.65f),
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            lineHeight = 10.sp
                                        )
                                    }
                                }
                            }

                            // 4. 7 Day Columns with Editorial Course Cards
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = axisW)
                            ) {
                                for (d in 0 until 7) {
                                    val date = monday.plusDays(d.toLong())
                                    val dayItems = remember(items, date, termMonday, showEvening) {
                                        Schedule.on(items, date, termMonday).filter { item ->
                                            (showEvening || item.start < nightStart) &&
                                                YIFormat.minutePosition(item.start, starts, ends) < count
                                        }
                                    }
                                    val groups = remember(dayItems) { overlapGroups(dayItems) }

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    ) {
                                        groups.forEach { group ->
                                            if (group.size == 1) {
                                                val item = group[0]
                                                val topDp = minuteToYDp(item.start, starts, ends, count, rowH, breakH)
                                                val bottomDp = minuteToYDp(item.end, starts, ends, count, rowH, breakH)
                                                val cardH = (bottomDp - topDp - 4.dp).coerceAtLeast(42.dp)
                                                val live = date == today && !item.done && item.start <= nowMin && nowMin < item.end
                                                GridCourseCard(
                                                    item = item,
                                                    conflict = false,
                                                    live = live,
                                                    compact = cardH < 58.dp,
                                                    modifier = Modifier
                                                        .offset(y = topDp + 2.dp)
                                                        .fillMaxWidth()
                                                        .height(cardH)
                                                        .padding(horizontal = 2.dp),
                                                    onClick = { onOpenDetail(item, date) }
                                                )
                                            } else {
                                                val gStart = group.minOf { it.start }
                                                val gEnd = group.maxOf { it.end }
                                                val topDp = minuteToYDp(gStart, starts, ends, count, rowH, breakH)
                                                val bottomDp = minuteToYDp(gEnd, starts, ends, count, rowH, breakH)
                                                val cardH = (bottomDp - topDp - 4.dp).coerceAtLeast(42.dp)
                                                Row(
                                                    modifier = Modifier
                                                        .offset(y = topDp + 2.dp)
                                                        .fillMaxWidth()
                                                        .height(cardH)
                                                        .padding(horizontal = 1.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    group.forEach { item ->
                                                        val live = date == today && !item.done && item.start <= nowMin && nowMin < item.end
                                                        GridCourseCard(
                                                            item = item,
                                                            conflict = true,
                                                            live = live,
                                                            compact = cardH < 58.dp,
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .fillMaxHeight(),
                                                            onClick = { onOpenDetail(item, date) }
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        // Live glowing current-time indicator on today's column
                                        if (date == today && starts.isNotEmpty() &&
                                            nowMin >= starts[0] &&
                                            nowMin <= ends[(count - 1).coerceAtMost(ends.lastIndex)]
                                        ) {
                                            val nowY = minuteToYDp(nowMin, starts, ends, count, rowH, breakH)
                                            Row(
                                                modifier = Modifier
                                                    .offset(y = (nowY - 3.dp).coerceAtLeast(0.dp))
                                                    .fillMaxWidth(),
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
                    }

                    // Anchored Evening Toggle Capsule
                    val highlightCapsule = hasNight || showEvening
                    val capLabel = when {
                        showEvening -> (if (hasNight) "夜间有课" else "夜间无课") + " · 点击收起"
                        hasNight -> "夜间有课 · 点击展开"
                        else -> "夜间无课"
                    }
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp)
                            .springClickable(pressedScale = 0.94f) { onToggleEvening(!showEvening) },
                        shape = CircleShape,
                        color = if (highlightCapsule) cs.primaryContainer else cs.surfaceContainerLow,
                        border = BorderStroke(
                            0.9.dp,
                            if (highlightCapsule) cs.primary.copy(alpha = 0.45f) else cs.outlineVariant
                        ),
                        shadowElevation = if (highlightCapsule) 3.dp else 1.5.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val capTint = if (highlightCapsule) cs.onPrimaryContainer else cs.onSurfaceVariant
                            Icon(
                                painter = painterResource(
                                    if (showEvening) R.drawable.ic_expand_less else R.drawable.ic_bedtime
                                ),
                                contentDescription = null,
                                tint = capTint,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = capLabel,
                                fontSize = 11.5.sp,
                                fontWeight = if (highlightCapsule) FontWeight.Bold else FontWeight.SemiBold,
                                color = capTint
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BreakBand(label: String, topOffset: Dp, height: Dp, axisW: Dp) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Box(
        modifier = Modifier
            .offset(y = topOffset)
            .fillMaxWidth()
            .height(height)
            .background(ext.breakBandBg)
    ) {
        val dashColor = ext.gridHairline
        Canvas(modifier = Modifier.fillMaxSize().padding(start = axisW)) {
            val cy = size.height / 2f
            val effect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            drawLine(
                color = dashColor.copy(alpha = 0.72f),
                start = Offset(8f, cy),
                end = Offset(size.width * 0.42f, cy),
                strokeWidth = 1f,
                pathEffect = effect
            )
            drawLine(
                color = dashColor.copy(alpha = 0.72f),
                start = Offset(size.width * 0.58f, cy),
                end = Offset(size.width - 8f, cy),
                strokeWidth = 1f,
                pathEffect = effect
            )
        }
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(start = axisW)
        )
    }
}

@Composable
private fun GridCourseCard(
    item: Item,
    conflict: Boolean,
    live: Boolean,
    compact: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)
    val shape = RoundedCornerShape(11.dp)

    Box(
        modifier = modifier
            .let { m ->
                if (live) m.shadow(4.dp, shape, ambientColor = tone.accent.copy(alpha = 0.4f))
                else m
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(tone.fillTop, tone.fillBottom)))
            .border(
                width = if (live) 1.5.dp else 0.85.dp,
                color = if (live) tone.accent else tone.stroke,
                shape = shape
            )
            .springClickable(pressedScale = 0.95f, onClick = onClick)
            .padding(
                horizontal = if (conflict) 3.dp else 4.5.dp,
                vertical = if (compact) 3.dp else 4.5.dp
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Sleek top edge accent pill cap
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 1.dp)
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(tone.accent)
            )
            Spacer(Modifier.height(if (compact) 2.5.dp else 3.5.dp))

            Text(
                text = item.title,
                fontSize = if (conflict) 9.sp else 10.sp,
                lineHeight = if (conflict) 11.sp else 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = tone.ink.copy(alpha = if (item.done) 0.58f else 1f),
                textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
                maxLines = if (compact) 2 else 3,
                overflow = TextOverflow.Ellipsis
            )

            val loc = YIFormat.cleanLocation(item.location)
            val hideEventPlaceholder = item.type == "EVENT" && loc == "未排地点"
            if (!compact && loc.isNotEmpty() && !hideEventPlaceholder) {
                Spacer(Modifier.weight(1f, fill = true))
                val isUnset = loc == "未排地点"
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (isUnset) Color.Transparent else tone.chipBg)
                        .padding(
                            horizontal = if (isUnset) 0.dp else 3.dp,
                            vertical = if (isUnset) 0.dp else 2.dp
                        )
                ) {
                    Text(
                        text = loc,
                        fontSize = if (conflict) 8.sp else 8.5.sp,
                        lineHeight = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = tone.ink.copy(alpha = if (isUnset) 0.48f else 0.84f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DayTimelineStage(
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
    val today = remember(zone) { LocalDate.now(zone) }
    val nowZdt = ZonedDateTime.now(zone)
    val nowMin = nowZdt.hour * 60 + nowZdt.minute
    val dayItems = remember(items, selectedDate, termMonday) {
        Schedule.on(items, selectedDate, termMonday)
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
            color = cs.surfaceContainerLowest,
            border = BorderStroke(0.75.dp, ext.gridHairline)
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
                    val listForDay = remember(items, date, termMonday) {
                        Schedule.on(items, date, termMonday)
                    }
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Daily Rhythm Hero Card
            item {
                val courses = dayItems.count { it.type != "EVENT" }
                val events = dayItems.size - courses
                val morningCount = dayItems.count { it.start < 780 }
                val afternoonCount = dayItems.count { it.start in 780..1079 }
                val eveningCount = dayItems.count { it.start >= 1080 }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLowest,
                    border = BorderStroke(0.75.dp, ext.gridHairline),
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
                            starts = starts,
                            ends = ends,
                            isLast = idx == dayItems.lastIndex,
                            live = live,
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
                .height(5.dp)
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
private fun TimelineEntryRow(
    item: Item,
    starts: IntArray,
    ends: IntArray,
    isLast: Boolean,
    live: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {
        // Left tabular time column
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

        // Continuous timeline spine
        Column(
            modifier = Modifier
                .width(18.dp)
                .fillMaxHeight()
                .padding(top = 10.dp),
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

        // Editorial gradient card
        val shape = RoundedCornerShape(18.dp)
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(tone.fillTop, tone.fillBottom)))
                .border(if (live) 1.5.dp else 0.9.dp, if (live) tone.accent else tone.stroke, shape)
                .springClickable(pressedScale = 0.98f, onClick = onClick)
                .padding(horizontal = 15.dp, vertical = 13.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val isEvent = item.type == "EVENT"
                    val periodTag = if (isEvent) "日程" else YIFormat.periodBadge(item.start, item.end, starts, ends).ifEmpty { "课程" }
                    PillBadge(
                        text = periodTag,
                        containerColor = tone.accent.copy(alpha = 0.14f),
                        contentColor = tone.accent,
                        fontSize = 11.sp,
                        horizontalPadding = 8.dp,
                        verticalPadding = 2.5.dp
                    )
                    Spacer(Modifier.weight(1f))
                    if (live) {
                        PillBadge(
                            text = "正在上课",
                            containerColor = tone.accent,
                            contentColor = tone.onAccent,
                            fontSize = 10.5.sp,
                            horizontalPadding = 8.dp,
                            verticalPadding = 2.5.dp
                        )
                    } else if (item.reminder >= 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_notifications),
                                contentDescription = null,
                                tint = tone.ink.copy(alpha = 0.65f),
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = if (item.reminder == 0) "准点提醒" else "${item.reminder}分前",
                                fontSize = 11.sp,
                                color = tone.ink.copy(alpha = 0.7f)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(7.dp))
                Text(
                    text = (if (item.done) "✓ " else "") + item.title,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = tone.ink.copy(alpha = if (item.done) 0.62f else 1f),
                    textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None
                )

                val loc = YIFormat.cleanLocation(item.location)
                val showLoc = loc.isNotEmpty() && !(item.type == "EVENT" && loc == "未排地点")
                val showTeacher = item.teacher.isNotEmpty()
                if (showLoc || showTeacher) {
                    Spacer(Modifier.height(7.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showLoc) {
                            Icon(
                                painter = painterResource(R.drawable.ic_location),
                                contentDescription = null,
                                tint = tone.ink.copy(alpha = 0.7f),
                                modifier = Modifier.size(13.5.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = loc,
                                fontSize = 12.5.sp,
                                color = tone.ink.copy(alpha = 0.84f),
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
                                tint = tone.ink.copy(alpha = 0.7f),
                                modifier = Modifier.size(13.5.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = item.teacher,
                                fontSize = 12.5.sp,
                                color = tone.ink.copy(alpha = 0.84f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogListStage(
    items: List<Item>,
    termMonday: LocalDate,
    monday: LocalDate,
    onOpenDetail: (Item) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    var query by remember { mutableStateOf("") }
    var filterTab by remember { mutableIntStateOf(0) } // 0=全部, 1=课程, 2=日程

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
    val courseCount = items.count { it.type != "EVENT" }
    val eventCount = items.size - courseCount

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 24.dp)
    ) {
        // Compact search + filter bar
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cs.surfaceContainerLowest,
                border = BorderStroke(0.75.dp, ext.gridHairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_school),
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(9.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "搜索课程、教室或教师…",
                                fontSize = 13.5.sp,
                                color = cs.onSurfaceVariant.copy(alpha = 0.72f)
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = cs.onSurface, fontSize = 13.5.sp),
                            cursorBrush = SolidColor(cs.primary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    AnimatedVisibility(visible = query.isNotEmpty()) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = "清空搜索",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { query = "" }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val chips = listOf(
                    "全部 ${items.size}",
                    "课程 $courseCount",
                    "日程 $eventCount"
                )
                chips.forEachIndexed { idx, label ->
                    val on = filterTab == idx
                    Surface(
                        shape = CircleShape,
                        color = if (on) cs.primary else cs.surfaceContainerLowest,
                        border = if (on) null else BorderStroke(0.75.dp, ext.gridHairline),
                        modifier = Modifier.springClickable(pressedScale = 0.94f) { filterTab = idx }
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
                Spacer(Modifier.weight(1f))
                val wk = Schedule.week(monday, termMonday)
                if (wk in 1..30) {
                    Text(
                        text = "当前第 $wk 周",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary
                    )
                }
            }
        }

        grouped.forEach { (day, list) ->
            item(key = "hdr_$day") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = YIFormat.dayName(day),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = cs.primary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${list.size} 项",
                        fontSize = 12.sp,
                        color = cs.onSurfaceVariant
                    )
                }
            }
            itemsIndexed(list, key = { idx, it -> "cat_${day}_${it.id}_$idx" }) { idx, item ->
                val tone = ext.course(item.color)
                val shape = segmentedShape(idx, list.size)
                Surface(
                    shape = shape,
                    color = cs.surfaceContainerLowest,
                    border = BorderStroke(0.6.dp, ext.gridHairline.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (idx == list.lastIndex) 0.dp else 2.dp),
                    onClick = { onOpenDetail(item) }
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
                                .height(40.dp)
                                .clip(CircleShape)
                                .background(tone.accent)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.width(48.dp)) {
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
                            val loc = YIFormat.cleanLocation(item.location)
                            val meta = listOfNotNull(
                                loc.takeIf { it.isNotEmpty() },
                                item.teacher.takeIf { it.isNotEmpty() }
                            ).joinToString(" · ")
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
                        PillBadge(
                            text = badge,
                            containerColor = tone.fillBottom,
                            contentColor = tone.accent,
                            fontSize = 11.sp,
                            horizontalPadding = 9.dp,
                            verticalPadding = 3.5.dp
                        )
                    }
                }
            }
        }
    }
}

private fun overlapGroups(items: List<Item>): List<List<Item>> {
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
