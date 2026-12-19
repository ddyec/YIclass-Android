package com.ddyec.yiclass.ui.agenda

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.ui.components.*
import com.ddyec.yiclass.ui.theme.LocalYIColors
import com.ddyec.yiclass.ui.theme.YICategory
import com.ddyec.yiclass.ui.theme.YIMotion
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@Composable
fun AgendaScreen(
    items: List<Item>,
    zone: ZoneId,
    notificationsEnabled: Boolean,
    exactAlarmEnabled: Boolean,
    onRequestPermission: () -> Unit,
    onAddEvent: () -> Unit,
    onToggleDone: (Item) -> Unit,
    onOpenDetail: (Item) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val density = LocalDensity.current
    val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val today = remember(zone) { LocalDate.now(zone) }

    val events = remember(items) {
        items.filter { it.type == "EVENT" }
            .sortedWith(compareBy<Item> { it.date }.thenBy { it.start })
    }
    val open = remember(events) { events.filter { !it.done } }
    val done = remember(events) { events.filter { it.done } }
    var filter by remember { mutableIntStateOf(0) } // 0=全部, 1=待完成, 2=已完成

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 32.dp,
            bottom = navBottomDp + 92.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Generous editorial header with calm top breathing room
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "日程",
                        style = MaterialTheme.typography.displaySmall,
                        color = cs.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = when {
                            events.isEmpty() -> "集中管理考试、自习与重要待办"
                            done.isEmpty() -> "${open.size} 项待完成"
                            else -> "${open.size} 项待完成 · ${done.size} 项已完成"
                        },
                        fontSize = 13.sp,
                        color = cs.onSurfaceVariant
                    )
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(cs.primary)
                        .springClickable(
                            pressedScale = 0.90f,
                            role = Role.Button,
                            description = "新建日程",
                            onClick = onAddEvent
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                        tint = cs.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Focus Progress Dashboard Hero Card
        if (events.isNotEmpty()) {
            item(key = "hero") {
                FocusProgressCard(
                    total = events.size,
                    completed = done.size,
                    nextEvent = open.firstOrNull(),
                    onAddEvent = onAddEvent
                )
            }
        }

        // Quiet box-free permission nudge
        if (!notificationsEnabled || !exactAlarmEnabled) {
            item(key = "perm") {
                PermissionNudgeCard(
                    notificationsEnabled = notificationsEnabled,
                    onEnable = onRequestPermission
                )
            }
        }

        if (events.isEmpty()) {
            item(key = "empty") {
                ExpressiveEmptyState(
                    iconRes = R.drawable.ic_edit_calendar,
                    title = "暂无日程安排",
                    subtitle = "添加考试、自习、会议或待办事项，与课表共用冲突检测与准点提醒。",
                    actionLabel = "新建日程",
                    actionIcon = R.drawable.ic_add,
                    onAction = onAddEvent
                )
            }
        } else {
            // Animated Filter Chips
            item(key = "filters") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    val labels = listOf(
                        "全部 ${events.size}",
                        "待完成 ${open.size}",
                        "已完成 ${done.size}"
                    )
                    labels.forEachIndexed { idx, label ->
                        val on = filter == idx
                        Surface(
                            shape = CircleShape,
                            color = if (on) cs.primary else ext.cardSurface,
                            border = if (on) null else BorderStroke(0.65.dp, ext.subtleDivider),
                            modifier = Modifier.springClickable(pressedScale = 0.94f) { filter = idx }
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                color = if (on) cs.onPrimary else cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            if ((filter == 0 || filter == 1) && open.isNotEmpty()) {
                item(key = "hdr_open") {
                    Text(
                        text = "待完成 · ${open.size}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, top = 4.dp)
                    )
                }
                item(key = "grp_open") {
                    SettingsGroupCard {
                        open.forEachIndexed { idx, item ->
                            AgendaTaskRow(
                                item = item,
                                today = today,
                                showDivider = idx < open.lastIndex,
                                onToggle = { onToggleDone(item) },
                                onClick = { onOpenDetail(item) }
                            )
                        }
                    }
                }
            }

            if ((filter == 0 || filter == 2) && done.isNotEmpty()) {
                item(key = "hdr_done") {
                    Text(
                        text = "已完成 · ${done.size}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, top = 6.dp)
                    )
                }
                item(key = "grp_done") {
                    SettingsGroupCard {
                        done.forEachIndexed { idx, item ->
                            AgendaTaskRow(
                                item = item,
                                today = today,
                                showDivider = idx < done.lastIndex,
                                onToggle = { onToggleDone(item) },
                                onClick = { onOpenDetail(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusProgressCard(
    total: Int,
    completed: Int,
    nextEvent: Item?,
    onAddEvent: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val ratio = if (total == 0) 0f else completed.toFloat() / total.toFloat()
    val animatedSweep by animateFloatAsState(
        targetValue = (ratio * 360f).coerceIn(0f, 360f),
        animationSpec = YIMotion.expressiveSpring(),
        label = "ringSweep"
    )
    val shape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        cs.primaryContainer.copy(alpha = if (ext.isDark) 0.45f else 0.55f),
                        ext.cardSurface
                    )
                )
            )
            .border(0.65.dp, ext.subtleDivider, shape)
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Animated Circular Progress Ring drawn via Canvas
            Box(
                modifier = Modifier.size(62.dp),
                contentAlignment = Alignment.Center
            ) {
                val trackColor = cs.primary.copy(alpha = if (ext.isDark) 0.20f else 0.14f)
                val arcColor = cs.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 6.dp.toPx()
                    val inset = strokePx / 2f
                    val arcSize = Size(size.width - strokePx, size.height - strokePx)
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                    if (animatedSweep > 0.5f) {
                        drawArc(
                            color = arcColor,
                            startAngle = -90f,
                            sweepAngle = animatedSweep,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$completed/$total",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = "已完成",
                        fontSize = 9.5.sp,
                        color = cs.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (completed == total) "全部日程已搞定" else "日程专注概览",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (nextEvent != null) {
                        "下一项：${Schedule.time(nextEvent.start)} ${nextEvent.title}"
                    } else {
                        "保持高效节奏，可随时新增计划"
                    },
                    fontSize = 12.5.sp,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(9.dp))
                CompactPillButton(
                    text = "＋ 快速新建日程",
                    primary = false,
                    onClick = onAddEvent
                )
            }
        }
    }
}

@Composable
private fun PermissionNudgeCard(
    notificationsEnabled: Boolean,
    onEnable: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ext.cardSurface,
        border = BorderStroke(0.65.dp, ext.subtleDivider),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEnable)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(
                    if (!notificationsEnabled) R.drawable.ic_notifications else R.drawable.ic_alarm
                ),
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (!notificationsEnabled) "通知权限未开启" else "精确提醒权限待开启",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (!notificationsEnabled) "课前与日程到点发送提醒" else "锁屏与省电模式下准点唤醒",
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = "去开启",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = cs.primary.copy(alpha = 0.72f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun AgendaTaskRow(
    item: Item,
    today: LocalDate,
    showDivider: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)

    val checkBg by animateColorAsState(
        targetValue = if (item.done) tone.accent else tone.accent.copy(alpha = 0.08f),
        label = "checkBg"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .springClickable(
                        pressedScale = 0.84f,
                        role = Role.Checkbox,
                        description = "标记完成：${item.title}",
                        onClick = onToggle
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(checkBg)
                        .border(1.8.dp, tone.accent, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.done) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = tone.onAccent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface.copy(alpha = if (item.done) 0.50f else 1f),
                        textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    RelativeDatePill(item = item, today = today)
                }

                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_schedule),
                        contentDescription = null,
                        tint = if (item.done) cs.onSurfaceVariant.copy(alpha = 0.55f) else tone.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${Schedule.time(item.start)}–${Schedule.time(item.end)}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (item.done) cs.onSurfaceVariant else tone.accent,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    val loc = YIFormat.cleanLocation(item.location)
                    val hasLoc = loc.isNotEmpty() && loc != "未排地点"
                    if (hasLoc) {
                        Text(
                            text = " · $loc",
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    } else if (item.reminder >= 0) {
                        Text(
                            text = " · 提前${item.reminder}分钟",
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 58.dp, end = 16.dp),
                thickness = 0.6.dp,
                color = ext.subtleDivider
            )
        }
    }
}

@Composable
private fun RelativeDatePill(item: Item, today: LocalDate) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val dateStr = item.date
    if (dateStr.isNullOrEmpty()) return
    val parsed = remember(dateStr) { runCatching { LocalDate.parse(dateStr) }.getOrNull() } ?: return
    val diff = ChronoUnit.DAYS.between(today, parsed)
    val (label, bg, fg) = when {
        item.done -> Triple("${parsed.monthValue}月${parsed.dayOfMonth}日", cs.surfaceContainer, cs.onSurfaceVariant)
        diff < 0 -> Triple("已过期", cs.errorContainer, cs.onErrorContainer)
        diff == 0L -> Triple("今天", cs.primaryContainer, cs.onPrimaryContainer)
        diff == 1L -> {
            val em = ext.category(YICategory.EMERALD)
            Triple("明天", em.bg, em.fg)
        }
        else -> Triple("${parsed.monthValue}月${parsed.dayOfMonth}日", cs.surfaceContainer, cs.onSurfaceVariant)
    }
    PillBadge(
        text = label,
        containerColor = bg,
        contentColor = fg,
        fontSize = 11.sp,
        horizontalPadding = 9.dp,
        verticalPadding = 3.dp
    )
}
