package com.ddyec.yiclass.ui.agenda

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
    val today = remember(zone) { LocalDate.now(zone) }

    val events = remember(items) {
        items.filter { it.type == "EVENT" }
            .sortedWith(compareBy<Item> { it.date }.thenBy { it.start })
    }
    val open = remember(events) { events.filter { !it.done } }
    val done = remember(events) { events.filter { it.done } }
    var filter by remember { mutableIntStateOf(0) } // 0=全部, 1=待完成, 2=已完成

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Architectural Display Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "日程",
                    style = MaterialTheme.typography.headlineMedium,
                    color = cs.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        events.isEmpty() -> "集中管理考试、自习与重要待办"
                        done.isEmpty() -> "${open.size} 项待完成"
                        else -> "${open.size} 项待完成 · ${done.size} 项已完成"
                    },
                    fontSize = 12.5.sp,
                    color = cs.onSurfaceVariant
                )
            }
            val addShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .shadow(
                        elevation = if (ext.isDark) 3.dp else 4.dp,
                        shape = addShape,
                        ambientColor = cs.primary.copy(alpha = 0.35f)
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
                        description = "新建日程",
                        onClick = onAddEvent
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

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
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

            // Compact non-intrusive permission nudge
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
                                color = if (on) cs.primary else cs.surfaceContainerLowest,
                                border = if (on) null else BorderStroke(0.75.dp, ext.gridHairline),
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
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                        )
                    }
                    itemsIndexed(open, key = { _, it -> "open_${it.id}" }) { idx, item ->
                        AgendaTaskCard(
                            item = item,
                            today = today,
                            index = idx,
                            count = open.size,
                            onToggle = { onToggleDone(item) },
                            onClick = { onOpenDetail(item) }
                        )
                    }
                }

                if ((filter == 0 || filter == 2) && done.isNotEmpty()) {
                    item(key = "hdr_done") {
                        Text(
                            text = "已完成 · ${done.size}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                        )
                    }
                    itemsIndexed(done, key = { _, it -> "done_${it.id}" }) { idx, item ->
                        AgendaTaskCard(
                            item = item,
                            today = today,
                            index = idx,
                            count = done.size,
                            onToggle = { onToggleDone(item) },
                            onClick = { onOpenDetail(item) }
                        )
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
    val shape = RoundedCornerShape(24.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        cs.primaryContainer.copy(alpha = if (ext.isDark) 0.72f else 0.65f),
                        cs.surfaceContainerLowest
                    )
                )
            )
            .border(0.85.dp, cs.primary.copy(alpha = if (ext.isDark) 0.28f else 0.16f), shape)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Animated Circular Progress Ring drawn via Canvas
            Box(
                modifier = Modifier.size(64.dp),
                contentAlignment = Alignment.Center
            ) {
                val trackColor = cs.primary.copy(alpha = if (ext.isDark) 0.20f else 0.15f)
                val arcColor = cs.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 6.5.dp.toPx()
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
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = cs.onPrimaryContainer,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = "已完成",
                        fontSize = 9.5.sp,
                        color = cs.onPrimaryContainer.copy(alpha = 0.72f)
                    )
                }
            }

            Spacer(Modifier.width(15.dp))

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
                Spacer(Modifier.height(8.dp))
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
        shape = RoundedCornerShape(18.dp),
        color = cs.surfaceContainerLowest,
        border = BorderStroke(0.75.dp, ext.gridHairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SquircleIconBadge(
                iconRes = if (!notificationsEnabled) R.drawable.ic_notifications else R.drawable.ic_alarm,
                category = YICategory.AMBER,
                size = 38.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (!notificationsEnabled) "通知权限未开启" else "精确提醒权限待开启",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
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
            Spacer(Modifier.width(8.dp))
            CompactPillButton(text = "去开启", primary = false, onClick = onEnable)
        }
    }
}

@Composable
private fun AgendaTaskCard(
    item: Item,
    today: LocalDate,
    index: Int,
    count: Int,
    onToggle: () -> Unit,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)
    val shape = segmentedShape(index, count)

    val checkBg by animateColorAsState(
        targetValue = if (item.done) tone.accent else tone.accent.copy(alpha = 0.08f),
        label = "checkBg"
    )

    Surface(
        shape = shape,
        color = cs.surfaceContainerLowest,
        border = BorderStroke(0.7.dp, ext.gridHairline.copy(alpha = 0.75f)),
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // In-card tactile circular check button
            Box(
                modifier = Modifier
                    .size(32.dp)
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
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(checkBg)
                        .border(2.dp, tone.accent, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.done) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = tone.onAccent,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface.copy(alpha = if (item.done) 0.52f else 1f),
                        textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    RelativeDatePill(item = item, today = today)
                }

                Spacer(Modifier.height(5.dp))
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
                        fontWeight = FontWeight.SemiBold,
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
    }
}

@Composable
private fun RelativeDatePill(item: Item, today: LocalDate) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    if (item.date.isNullOrEmpty()) return
    val parsed = runCatching { LocalDate.parse(item.date) }.getOrNull() ?: return
    val diff = ChronoUnit.DAYS.between(today, parsed)
    val (label, bg, fg) = when {
        item.done -> Triple("${parsed.monthValue}月${parsed.dayOfMonth}日", cs.surfaceContainerLow, cs.onSurfaceVariant)
        diff < 0 -> Triple("已过期", cs.errorContainer, cs.onErrorContainer)
        diff == 0L -> Triple("今天", cs.primaryContainer, cs.onPrimaryContainer)
        diff == 1L -> {
            val em = ext.category(YICategory.EMERALD)
            Triple("明天", em.bg, em.fg)
        }
        else -> Triple("${parsed.monthValue}月${parsed.dayOfMonth}日", cs.surfaceContainerLow, cs.onSurfaceVariant)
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
