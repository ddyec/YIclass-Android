@file:OptIn(ExperimentalMaterial3Api::class)

package com.ddyec.yiclass.ui.sheets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.PdfTableParser
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.core.Weeks
import com.ddyec.yiclass.data.Backup
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.importer.PdfImporter
import com.ddyec.yiclass.ui.components.*
import com.ddyec.yiclass.ui.theme.LocalYIColors
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val COURSE_COLOR_NAMES = listOf("玫瑰", "鸢尾", "翡翠", "琥珀", "紫藤", "霁蓝")

private fun findSlotValidationError(starts: List<Int>, ends: List<Int>): Pair<Int, String>? {
    if (starts.size != 10 || ends.size != 10) {
        return 0 to "需要 10 节课的作息时间"
    }
    var previous = 0
    for (i in 0 until 10) {
        val start = starts[i]
        val end = ends[i]
        if (start < 0 || end > 1440 || end <= start) {
            return i to "第 ${i + 1} 节结束时间必须晚于开始时间（${Schedule.time(start)}–${Schedule.time(end)}）"
        }
        if (i > 0 && start < previous) {
            return i to "第 ${i + 1} 节开始时间（${Schedule.time(start)}）与第 $i 节结束时间（${Schedule.time(previous)}）重叠"
        }
        previous = end
    }
    return null
}

@Composable
fun YIModalSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 26.dp),
            content = content
        )
    }
}

@Composable
private fun DetailMetaRow(
    iconRes: Int,
    label: String,
    value: String,
    showDivider: Boolean
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(19.dp)
            )
            Spacer(Modifier.width(15.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = value,
                    fontSize = 15.sp,
                    lineHeight = 20.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 52.dp, end = 18.dp),
                thickness = 0.6.dp,
                color = ext.subtleDivider
            )
        }
    }
}

@Composable
fun CourseDetailSheetContent(
    item: Item,
    occurrenceDate: LocalDate?,
    starts: IntArray,
    ends: IntArray,
    onToggleDone: () -> Unit,
    onEditOccurrence: () -> Unit,
    onEditSeries: () -> Unit,
    onDeleteOccurrence: () -> Unit,
    onDeleteSeries: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val tone = ext.course(item.color)
    val isEvent = item.type == "EVENT"
    var showEditScope by remember { mutableStateOf(false) }
    var showDeleteScope by remember { mutableStateOf(false) }

    // Hero editorial course card echoing week grid visual language
    val heroShape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(heroShape)
            .background(Brush.verticalGradient(listOf(tone.fillTop, tone.fillBottom)))
            .border(0.8.dp, tone.stroke, heroShape)
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(tone.accent)
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillBadge(
                    text = if (isEvent) "单次日程" else if (item.date.isEmpty()) "循环课程" else "单次课程",
                    containerColor = tone.accent.copy(alpha = 0.16f),
                    contentColor = tone.accent,
                    fontSize = 11.5.sp
                )
                val period = if (isEvent) "" else YIFormat.periodBadge(item.start, item.end, starts, ends)
                if (period.isNotEmpty()) {
                    PillBadge(
                        text = period,
                        containerColor = tone.chipBg,
                        contentColor = tone.ink,
                        fontSize = 11.5.sp
                    )
                }
                if (isEvent && item.done) {
                    PillBadge("已完成", tone.accent, tone.onAccent, fontSize = 11.5.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = item.title,
                fontSize = 21.5.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.ExtraBold,
                color = tone.ink
            )
            Spacer(Modifier.height(8.dp))
            val timeStr = (if (item.date.isEmpty()) YIFormat.dayName(item.day) else item.date) +
                " · ${Schedule.time(item.start)}–${Schedule.time(item.end)}" +
                " · ${YIFormat.durationLabel(item.end - item.start)}"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_schedule),
                    contentDescription = null,
                    tint = tone.accent,
                    modifier = Modifier.size(14.5.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = timeStr,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = tone.ink.copy(alpha = 0.86f),
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
        }
    }

    Spacer(Modifier.height(14.dp))

    // Clean monochrome grouped metadata card (label on top -> clear multi-line value below)
    data class RowSpec(val icon: Int, val value: String, val label: String)
    val rows = buildList {
        if (item.date.isEmpty() && item.weeks.isNotEmpty()) {
            add(RowSpec(R.drawable.ic_event, item.weeks, "上课周次"))
        }
        val loc = YIFormat.cleanLocation(item.location)
        if (loc.isNotEmpty()) {
            add(RowSpec(R.drawable.ic_location, loc, "地点"))
        }
        if (item.teacher.isNotEmpty()) {
            add(RowSpec(R.drawable.ic_person, item.teacher, if (isEvent) "联系人" else "任课教师"))
        }
        val remStr = when {
            item.reminder < 0 -> "未开启"
            item.reminder == 0 -> "准点提醒"
            else -> "提前 ${item.reminder} 分钟"
        }
        add(RowSpec(R.drawable.ic_notifications, remStr, "课前提醒"))
        val cleanNotes = item.notes?.trim().orEmpty().let {
            if (it.startsWith("由本地 PDF 导入") || it.startsWith("由本地PDF导入")) "" else it
        }
        if (cleanNotes.isNotEmpty()) {
            add(RowSpec(R.drawable.ic_document, cleanNotes, "备注"))
        }
        if (item.excludedDates.isNotEmpty()) {
            add(RowSpec(R.drawable.ic_event_available, item.excludedDates.joinToString("、"), "已跳过日期"))
        }
    }

    SettingsGroupCard {
        rows.forEachIndexed { i, r ->
            DetailMetaRow(
                iconRes = r.icon,
                label = r.label,
                value = r.value,
                showDivider = i < rows.lastIndex
            )
        }
    }

    Spacer(Modifier.height(18.dp))

    if (showEditScope && occurrenceDate != null && item.date.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("选择编辑范围", style = MaterialTheme.typography.titleMedium, color = cs.onSurface, modifier = Modifier.weight(1f))
            TextButton(onClick = { showEditScope = false }) { Text("返回") }
        }
        Spacer(Modifier.height(6.dp))
        SettingsGroupCard {
            CleanSettingRow(
                iconRes = R.drawable.ic_today,
                title = "仅修改本次（$occurrenceDate）",
                subtitle = "其他周次不受影响",
                showDivider = true,
                onClick = onEditOccurrence
            )
            CleanSettingRow(
                iconRes = R.drawable.ic_school,
                title = "修改整个循环课程",
                subtitle = "同步更新所有周次",
                showDivider = false,
                onClick = onEditSeries
            )
        }
    } else if (showDeleteScope) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("确认删除方式", style = MaterialTheme.typography.titleMedium, color = cs.error, modifier = Modifier.weight(1f))
            TextButton(onClick = { showDeleteScope = false }) { Text("返回") }
        }
        Spacer(Modifier.height(6.dp))
        val hasSingle = occurrenceDate != null && item.date.isEmpty()
        SettingsGroupCard {
            if (hasSingle) {
                CleanSettingRow(
                    iconRes = R.drawable.ic_today,
                    title = "仅删除本次（$occurrenceDate）",
                    subtitle = "仅跳过当天的这次课",
                    showDivider = true,
                    onClick = onDeleteOccurrence
                )
            }
            CleanSettingRow(
                iconRes = R.drawable.ic_delete,
                iconTint = cs.error,
                titleColor = cs.error,
                title = if (hasSingle) "删除整个循环课程" else "删除这项安排",
                subtitle = "删除后可通过已有的 JSON 备份恢复",
                showDivider = false,
                onClick = onDeleteSeries
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (isEvent) {
                FilledTonalButton(
                    onClick = onToggleDone,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (item.done) "标为待办" else "标为完成", fontWeight = FontWeight.SemiBold)
                }
            }
            Button(
                onClick = {
                    if (occurrenceDate != null && item.date.isEmpty()) showEditScope = true
                    else onEditSeries()
                },
                shape = CircleShape,
                modifier = Modifier.weight(1f).height(48.dp)
            ) {
                Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("编辑", fontWeight = FontWeight.SemiBold)
            }
            FilledTonalButton(
                onClick = { showDeleteScope = true },
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = cs.errorContainer.copy(alpha = if (ext.isDark) 0.55f else 0.72f),
                    contentColor = cs.onErrorContainer
                ),
                modifier = Modifier.height(48.dp),
                contentPadding = PaddingValues(horizontal = 18.dp)
            ) {
                Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("删除", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun CourseEditorSheetContent(
    original: Item?,
    occurrenceDate: LocalDate?,
    initialEvent: Boolean,
    selectedDate: LocalDate,
    starts: IntArray,
    ends: IntArray,
    onSave: (Item) -> Unit,
    onCancel: () -> Unit,
    onError: (String) -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current

    val initDraft = remember(original, occurrenceDate, initialEvent) {
        if (original == null) {
            Item().apply {
                type = if (initialEvent) "EVENT" else "COURSE"
                day = selectedDate.dayOfWeek.value
                if (initialEvent) date = (occurrenceDate ?: selectedDate).toString()
            }
        } else {
            Store.JSON.fromJson(Store.JSON.toJson(original), Item::class.java).apply {
                if (occurrenceDate != null) date = occurrenceDate.toString()
            }
        }
    }

    var typeIdx by remember { mutableIntStateOf(if (initDraft.type == "EVENT") 1 else 0) }
    var title by remember { mutableStateOf(initDraft.title.orEmpty()) }
    var location by remember { mutableStateOf(YIFormat.cleanLocation(initDraft.location)) }
    var teacher by remember { mutableStateOf(initDraft.teacher.orEmpty()) }
    var dateStr by remember { mutableStateOf(initDraft.date.orEmpty()) }
    var dayIdx by remember { mutableIntStateOf((initDraft.day - 1).coerceIn(0, 6)) }
    var weeks by remember { mutableStateOf(initDraft.weeks.orEmpty()) }
    var startStr by remember { mutableStateOf(Schedule.time(initDraft.start)) }
    var endStr by remember { mutableStateOf(Schedule.time(initDraft.end)) }
    var reminderStr by remember { mutableStateOf(initDraft.reminder.toString()) }
    var colorIdx by remember { mutableIntStateOf(Math.floorMod(initDraft.color, 6)) }
    var notes by remember { mutableStateOf(initDraft.notes.orEmpty()) }

    var showDatePicker by remember { mutableStateOf(false) }
    var timePickerTarget by remember { mutableStateOf<String?>(null) } // "start" or "end"

    var titleError by remember { mutableStateOf<String?>(null) }
    var locationError by remember { mutableStateOf<String?>(null) }
    var teacherError by remember { mutableStateOf<String?>(null) }
    var dateError by remember { mutableStateOf<String?>(null) }
    var weeksError by remember { mutableStateOf<String?>(null) }
    var startError by remember { mutableStateOf<String?>(null) }
    var endError by remember { mutableStateOf<String?>(null) }
    var reminderError by remember { mutableStateOf<String?>(null) }
    var notesError by remember { mutableStateOf<String?>(null) }

    val heading = when {
        original == null && initialEvent -> "新建日程"
        original == null -> "添加课程"
        occurrenceDate != null -> "编辑本次课程"
        else -> "编辑安排"
    }

    Text(heading, style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
    if (occurrenceDate != null && original != null) {
        Spacer(Modifier.height(4.dp))
        Text("仅修改 $occurrenceDate，其他周次不受影响。", fontSize = 13.sp, color = cs.onSurfaceVariant)
    }
    Spacer(Modifier.height(12.dp))

    ExpressiveSegmentedControl(
        labels = listOf("课程", "日程"),
        selectedIndex = typeIdx,
        onSelect = {
            typeIdx = it
            dateError = null
            weeksError = null
        },
        height = 40.dp,
        fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(14.dp))

    YIFormTextField(
        value = title,
        onValueChange = {
            title = it
            titleError = null
        },
        label = "名称",
        errorMessage = titleError,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(10.dp))

    YIFormTextField(
        value = location,
        onValueChange = {
            location = it
            locationError = null
        },
        label = "地点",
        errorMessage = locationError,
        leadingIcon = { Icon(painterResource(R.drawable.ic_location), null, Modifier.size(19.dp)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(10.dp))

    YIFormTextField(
        value = teacher,
        onValueChange = {
            teacher = it
            teacherError = null
        },
        label = "教师 / 联系人",
        errorMessage = teacherError,
        leadingIcon = { Icon(painterResource(R.drawable.ic_person), null, Modifier.size(19.dp)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(10.dp))

    YIFormTextField(
        value = dateStr,
        onValueChange = {
            dateStr = it
            dateError = null
        },
        label = "指定日期 YYYY-MM-DD（循环课留空）",
        errorMessage = dateError,
        trailingIcon = {
            IconButton(onClick = { showDatePicker = true }) {
                Icon(painterResource(R.drawable.ic_event), "选择日期", Modifier.size(20.dp))
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )

    if (typeIdx == 0) {
        Spacer(Modifier.height(12.dp))
        Text("上课星期", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEachIndexed { i, lbl ->
                val on = i == dayIdx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) cs.primary else ext.cardSurface)
                        .border(if (on) 0.dp else 0.7.dp, ext.subtleDivider, RoundedCornerShape(12.dp))
                        .springClickable(pressedScale = 0.92f) { dayIdx = i },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = lbl,
                        fontSize = 13.5.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) cs.onPrimary else cs.onSurface
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        YIFormTextField(
            value = weeks,
            onValueChange = {
                weeks = it
                weeksError = null
            },
            label = "循环周次，例如 1-16 或 1-15(单)",
            errorMessage = weeksError,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        Text("快捷节次", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(0 to 1, 2 to 3, 4 to 5, 6 to 7, 8 to 9).forEach { (s, e) ->
                if (e < starts.size && e < ends.size) {
                    val slotStart = Schedule.time(starts[s])
                    val slotEnd = Schedule.time(ends[e])
                    val on = startStr.trim() == slotStart && endStr.trim() == slotEnd
                    Surface(
                        shape = CircleShape,
                        color = if (on) cs.primary else ext.cardSurface,
                        border = if (on) null else BorderStroke(0.7.dp, ext.subtleDivider),
                        modifier = Modifier.springClickable(pressedScale = 0.94f) {
                            startStr = slotStart
                            endStr = slotEnd
                            startError = null
                            endError = null
                        }
                    ) {
                        Text(
                            text = "第 ${s + 1}–${e + 1} 节",
                            fontSize = 12.5.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on) cs.onPrimary else cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        YIFormTextField(
            value = startStr,
            onValueChange = {
                startStr = it
                startError = null
                if (endError == "结束时间必须晚于开始时间") endError = null
            },
            label = "开始 HH:mm",
            errorMessage = startError,
            trailingIcon = {
                IconButton(onClick = { timePickerTarget = "start" }) {
                    Icon(painterResource(R.drawable.ic_schedule), "选择开始时间", Modifier.size(19.dp))
                }
            },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        YIFormTextField(
            value = endStr,
            onValueChange = {
                endStr = it
                endError = null
            },
            label = "结束 HH:mm",
            errorMessage = endError,
            trailingIcon = {
                IconButton(onClick = { timePickerTarget = "end" }) {
                    Icon(painterResource(R.drawable.ic_schedule), "选择结束时间", Modifier.size(19.dp))
                }
            },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
    }

    Spacer(Modifier.height(12.dp))
    Text("提前提醒", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    val remPresets = listOf(-1 to "不提醒", 5 to "5分前", 10 to "10分前", 15 to "15分前", 30 to "30分前")
    val curRem = reminderStr.toIntOrNull()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        remPresets.forEach { (mins, lbl) ->
            val on = curRem == mins
            Surface(
                shape = CircleShape,
                color = if (on) cs.primary else ext.cardSurface,
                border = if (on) null else BorderStroke(0.7.dp, ext.subtleDivider),
                modifier = Modifier.springClickable(pressedScale = 0.94f) {
                    reminderStr = mins.toString()
                    reminderError = null
                }
            ) {
                Text(
                    text = lbl,
                    fontSize = 12.5.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) cs.onPrimary else cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    YIFormTextField(
        value = reminderStr,
        onValueChange = {
            reminderStr = it
            reminderError = null
        },
        label = "提前提醒（分钟，-1为关闭）",
        errorMessage = reminderError,
        leadingIcon = { Icon(painterResource(R.drawable.ic_notifications), null, Modifier.size(19.dp)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(Modifier.height(14.dp))
    Text("卡片配色", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    Row(modifier = Modifier.fillMaxWidth()) {
        for (i in 0 until 6) {
            val tone = ext.course(i)
            val on = i == colorIdx
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .springClickable(pressedScale = 0.90f) { colorIdx = i }
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .let { m ->
                            if (on) m.border(1.8.dp, tone.accent, CircleShape) else m
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (on) 24.dp else 26.dp)
                            .clip(CircleShape)
                            .background(tone.accent)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = COURSE_COLOR_NAMES[i],
                    fontSize = 10.5.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) tone.accent else cs.onSurfaceVariant
                )
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    YIFormTextField(
        value = notes,
        onValueChange = {
            notes = it
            notesError = null
        },
        label = "备注",
        errorMessage = notesError,
        singleLine = false,
        minLines = 2,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(Modifier.height(18.dp))
    Button(
        onClick = {
            val cleanTitle = PdfTableParser.cleanSymbols(title).trim()
            val cleanLocation = PdfTableParser.cleanSymbols(location).trim()
            val cleanTeacher = PdfTableParser.cleanSymbols(teacher).trim()
            val cleanNotes = PdfTableParser.cleanSymbols(notes).trim()
            val trimmedDate = dateStr.trim()
            val trimmedWeeks = weeks.trim()
            val trimmedStart = startStr.trim()
            val trimmedEnd = endStr.trim()
            val trimmedReminder = reminderStr.trim()

            var nextTitleErr: String? = null
            var nextLocationErr: String? = null
            var nextTeacherErr: String? = null
            var nextDateErr: String? = null
            var nextWeeksErr: String? = null
            var nextStartErr: String? = null
            var nextEndErr: String? = null
            var nextReminderErr: String? = null
            var nextNotesErr: String? = null

            if (cleanTitle.isEmpty()) {
                nextTitleErr = "请填写课程或日程名称"
            } else if (cleanTitle.length > Item.MAX_TITLE_LENGTH) {
                nextTitleErr = "名称过长（最多 ${Item.MAX_TITLE_LENGTH} 字）"
            }
            if (cleanLocation.length > Item.MAX_LOCATION_LENGTH) {
                nextLocationErr = "地点过长（最多 ${Item.MAX_LOCATION_LENGTH} 字）"
            }
            if (cleanTeacher.length > Item.MAX_TEACHER_LENGTH) {
                nextTeacherErr = "教师名称过长（最多 ${Item.MAX_TEACHER_LENGTH} 字）"
            }
            if (cleanNotes.length > Item.MAX_NOTES_LENGTH) {
                nextNotesErr = "备注过长（最多 ${Item.MAX_NOTES_LENGTH} 字）"
            }

            var parsedDate: LocalDate? = null
            if (typeIdx == 1 && trimmedDate.isEmpty()) {
                nextDateErr = "日程需要指定日期（YYYY-MM-DD）"
            } else if (trimmedDate.isNotEmpty()) {
                parsedDate = runCatching { LocalDate.parse(trimmedDate) }.getOrNull()
                if (parsedDate == null) {
                    nextDateErr = "日期格式无效，请输入 YYYY-MM-DD"
                } else if (!Item.isSupportedYear(parsedDate.year)) {
                    nextDateErr = "日期年份需在 ${Item.MIN_SUPPORTED_YEAR}–${Item.MAX_SUPPORTED_YEAR} 年内"
                }
            }

            if (typeIdx == 0 && trimmedDate.isEmpty()) {
                if (trimmedWeeks.length > Item.MAX_WEEKS_LENGTH) {
                    nextWeeksErr = "周次描述过长（最多 ${Item.MAX_WEEKS_LENGTH} 字）"
                } else {
                    try {
                        Weeks.parseMask(trimmedWeeks)
                    } catch (e: Exception) {
                        nextWeeksErr = e.message ?: "周次格式无效，例如 1-16"
                    }
                }
            }

            val parsedStart = runCatching { Schedule.minute(trimmedStart) }.getOrNull()
            if (parsedStart == null) {
                nextStartErr = "开始时间格式无效，请输入 HH:mm"
            } else if (parsedStart < 0 || parsedStart >= 1440) {
                nextStartErr = "开始时间需在 00:00–23:59 内"
            }

            val parsedEnd = runCatching { Schedule.minute(trimmedEnd) }.getOrNull()
            if (parsedEnd == null) {
                nextEndErr = "结束时间格式无效，请输入 HH:mm"
            } else if (parsedEnd <= 0 || parsedEnd > 1440) {
                nextEndErr = "结束时间需在 00:01–24:00 内"
            }

            if (nextStartErr == null && nextEndErr == null && parsedStart != null && parsedEnd != null && parsedStart >= parsedEnd) {
                nextEndErr = "结束时间必须晚于开始时间"
            }

            val parsedReminder = trimmedReminder.toIntOrNull()
            if (parsedReminder == null || parsedReminder < -1 || parsedReminder > 1440) {
                nextReminderErr = "提醒提前量应为 0–1440 分钟，-1 为关闭"
            }

            titleError = nextTitleErr
            locationError = nextLocationErr
            teacherError = nextTeacherErr
            dateError = nextDateErr
            weeksError = nextWeeksErr
            startError = nextStartErr
            endError = nextEndErr
            reminderError = nextReminderErr
            notesError = nextNotesErr

            val hasError = listOf(
                nextTitleErr,
                nextLocationErr,
                nextTeacherErr,
                nextDateErr,
                nextWeeksErr,
                nextStartErr,
                nextEndErr,
                nextReminderErr,
                nextNotesErr
            ).any { it != null }
            if (hasError) return@Button

            try {
                val out = Store.JSON.fromJson(Store.JSON.toJson(initDraft), Item::class.java)
                out.title = title
                out.location = location
                out.teacher = teacher
                out.notes = notes
                out.type = if (typeIdx == 0) "COURSE" else "EVENT"
                out.date = trimmedDate
                out.day = parsedDate?.dayOfWeek?.value ?: (dayIdx + 1)
                out.weeks = trimmedWeeks
                out.start = parsedStart!!
                out.end = parsedEnd!!
                out.reminder = parsedReminder!!
                out.color = colorIdx
                out.sanitize()
                out.validate()
                onSave(out)
            } catch (e: Exception) {
                titleError = e.message ?: "请检查输入格式"
            }
        },
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
    ) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(19.dp))
        Spacer(Modifier.width(6.dp))
        Text("保存", fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
    }
    TextButton(
        onClick = onCancel,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("取消")
    }

    if (showDatePicker) {
        val initialMillis = resolveDatePickerInitialMillis(dateStr, selectedDate)
        val dpState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    dpState.selectedDateMillis?.let { ms ->
                        dateStr = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        dateError = null
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) { DatePicker(state = dpState) }
    }

    timePickerTarget?.let { target ->
        val initMin = runCatching {
            Schedule.minute(if (target == "start") startStr else endStr)
        }.getOrDefault(510)
        val tpState = rememberTimePickerState(
            initialHour = initMin / 60,
            initialMinute = initMin % 60,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { timePickerTarget = null },
            title = { Text(if (target == "start") "开始时间" else "结束时间") },
            text = { TimePicker(state = tpState) },
            confirmButton = {
                TextButton(onClick = {
                    val formatted = Schedule.time(tpState.hour * 60 + tpState.minute)
                    if (target == "start") {
                        startStr = formatted
                        startError = null
                    } else {
                        endStr = formatted
                        endError = null
                    }
                    timePickerTarget = null
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { timePickerTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
fun WeekPickerSheetContent(
    currentViewing: Int,
    realCurrent: Int,
    onSelectWeek: (Int) -> Unit,
    onJumpThisWeek: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "快速跳转周次",
            style = MaterialTheme.typography.headlineSmall,
            color = cs.onSurface,
            modifier = Modifier.weight(1f)
        )
        CompactPillButton("回到本周", primary = false, onClick = onJumpThisWeek)
    }
    for (r in 0 until 4) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (c in 0 until 5) {
                val wk = r * 5 + c + 1
                val selected = wk == currentViewing
                val isThis = wk == realCurrent
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            when {
                                selected -> cs.primary
                                isThis -> cs.primaryContainer
                                else -> ext.cardSurface
                            }
                        )
                        .border(
                            width = if (selected) 0.dp else 0.8.dp,
                            color = if (isThis) cs.primary else ext.subtleDivider,
                            shape = RoundedCornerShape(14.dp)
                        )
                        .springClickable(pressedScale = 0.92f) { onSelectWeek(wk) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "$wk",
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            selected -> cs.onPrimary
                            isThis -> cs.onPrimaryContainer
                            else -> cs.onSurface
                        },
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = if (isThis) "本周" else "周",
                        fontSize = 10.sp,
                        color = when {
                            selected -> cs.onPrimary.copy(alpha = 0.85f)
                            isThis -> cs.onPrimaryContainer
                            else -> cs.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ScheduleToolsSheetContent(
    tableTitle: String,
    termMonday: LocalDate,
    onImportPdf: () -> Unit,
    onRenameTable: () -> Unit,
    onEditTerm: () -> Unit,
    onEditSlots: () -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onViewPdf: () -> Unit
) {
    Text(
        text = "课表与数据",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(bottom = 12.dp)
    )
    data class ToolItem(val icon: Int, val title: String, val sub: String, val act: () -> Unit)
    val list = listOf(
        ToolItem(R.drawable.ic_upload_file, "从本地 PDF 导入课表", "自动识别课程、星期、节次与单双周", onImportPdf),
        ToolItem(R.drawable.ic_edit, "修改课表名称", "当前名称：$tableTitle", onRenameTable),
        ToolItem(R.drawable.ic_school, "设置学期首周", "当前首周：$termMonday", onEditTerm),
        ToolItem(R.drawable.ic_schedule, "调整作息时间", "自定义 10 节课上下课钟点", onEditSlots),
        ToolItem(R.drawable.ic_download, "导出 JSON 备份", "保存当前课表与作息，不含 API Key", onExportBackup),
        ToolItem(R.drawable.ic_restore, "恢复 JSON 备份", "从本地备份文件还原课表", onRestoreBackup),
        ToolItem(R.drawable.ic_pdf, "阅读本地 PDF", "应用内分页查看原始教务课表", onViewPdf)
    )
    SettingsGroupCard {
        list.forEachIndexed { i, it ->
            CleanSettingRow(
                iconRes = it.icon,
                title = it.title,
                subtitle = it.sub,
                showDivider = i < list.lastIndex,
                onClick = it.act
            ) {
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
fun TermPickerSheetContent(
    currentTerm: LocalDate,
    onSave: (LocalDate) -> Unit,
    onCancel: () -> Unit,
    onError: (String) -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    var text by remember { mutableStateOf(currentTerm.toString()) }
    var termError by remember { mutableStateOf<String?>(null) }
    val aligned = remember(text) {
        runCatching { Schedule.parseTermMonday(text, currentTerm.year) }.getOrNull()
    }
    var showCalendar by remember { mutableStateOf(false) }

    Text("设置学期首周", style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
    Spacer(Modifier.height(12.dp))
    YIFormTextField(
        value = text,
        onValueChange = {
            text = it
            termError = null
        },
        label = "开学第 1 周日期（自动对齐周一）",
        errorMessage = termError,
        helperText = if (aligned != null) "当周周一：$aligned" else "请输入有效日期，例如 2026-08-31",
        helperColor = if (aligned != null) cs.primary else cs.onSurfaceVariant,
        trailingIcon = {
            IconButton(onClick = { showCalendar = true }) {
                Icon(painterResource(R.drawable.ic_event), "打开日历", Modifier.size(20.dp))
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(16.dp))
    Button(
        onClick = {
            try {
                val parsed = Schedule.parseTermMonday(text.trim(), currentTerm.year)
                termError = null
                onSave(parsed)
            } catch (e: Exception) {
                termError = e.message ?: "请输入有效日期，例如 2026-08-31"
            }
        },
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) {
        Text("保存", fontWeight = FontWeight.Bold)
    }
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }

    if (showCalendar) {
        val initMs = resolveDatePickerInitialMillis(aligned?.toString().orEmpty(), currentTerm)
        val state = rememberDatePickerState(initialSelectedDateMillis = initMs)
        DatePickerDialog(
            onDismissRequest = { showCalendar = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val picked = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        text = picked.with(DayOfWeek.MONDAY).toString()
                        termError = null
                    }
                    showCalendar = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showCalendar = false }) { Text("取消") } }
        ) { DatePicker(state = state) }
    }
}

@Composable
fun SlotsEditorSheetContent(
    initialStarts: IntArray,
    initialEnds: IntArray,
    onSave: (IntArray, IntArray) -> Unit,
    onCancel: () -> Unit,
    onError: (String) -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val starts = remember { mutableStateListOf(*initialStarts.toTypedArray()) }
    val ends = remember { mutableStateListOf(*initialEnds.toTypedArray()) }
    var editing by remember { mutableStateOf<Pair<Int, Boolean>?>(null) } // (index, isStart)
    var slotError by remember { mutableStateOf<Pair<Int, String>?>(null) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "学校作息时间",
            style = MaterialTheme.typography.headlineSmall,
            color = cs.onSurface,
            modifier = Modifier.weight(1f)
        )
        CompactPillButton("恢复默认", primary = false, onClick = {
            for (i in 0 until 10) {
                starts[i] = Schedule.STARTS[i]
                ends[i] = Schedule.ENDS[i]
            }
            slotError = null
        })
    }
    Spacer(Modifier.height(8.dp))

    val groups = listOf(
        Triple("上午 · 第 1–4 节", 0, 4),
        Triple("下午 · 第 5–8 节", 4, 8),
        Triple("晚间 · 第 9–10 节", 8, 10)
    )
    groups.forEach { (gName, from, to) ->
        Text(
            text = gName,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp, bottom = 6.dp, start = 4.dp)
        )
        SettingsGroupCard {
            for (i in from until to) {
                val isErrorRow = slotError?.first == i
                val startText = Schedule.time(starts[i])
                val endText = Schedule.time(ends[i])
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { m -> if (isErrorRow) m.background(cs.errorContainer.copy(alpha = 0.45f)) else m }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "第 ${i + 1} 节",
                        fontSize = 14.5.sp,
                        fontWeight = if (isErrorRow) FontWeight.Bold else FontWeight.Medium,
                        color = if (isErrorRow) cs.error else cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    CompactPillButton(
                        text = startText,
                        primary = false,
                        onClick = { editing = i to true },
                        contentDescription = "第 ${i + 1} 节开始时间 $startText"
                    )
                    Text(" – ", color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                    CompactPillButton(
                        text = endText,
                        primary = false,
                        onClick = { editing = i to false },
                        contentDescription = "第 ${i + 1} 节结束时间 $endText"
                    )
                }
                if (i < to - 1) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 0.6.dp,
                        color = ext.subtleDivider
                    )
                }
            }
        }
    }

    slotError?.let { (_, msg) ->
        Spacer(Modifier.height(12.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = cs.errorContainer,
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    error(msg)
                }
        ) {
            Text(
                text = msg,
                color = cs.onErrorContainer,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }

    Spacer(Modifier.height(16.dp))
    Button(
        onClick = {
            val inlineErr = findSlotValidationError(starts, ends)
            if (inlineErr != null) {
                slotError = inlineErr
                return@Button
            }
            try {
                val sArr = starts.toIntArray()
                val eArr = ends.toIntArray()
                Backup.validateSlots(sArr.joinToString(","), eArr.joinToString(","))
                slotError = null
                onSave(sArr, eArr)
            } catch (e: Exception) {
                slotError = 0 to (e.message ?: "作息时间顺序无效")
            }
        },
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) { Text("保存作息", fontWeight = FontWeight.Bold) }
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }

    editing?.let { (idx, isStart) ->
        val cur = if (isStart) starts[idx] else ends[idx]
        val tpState = rememberTimePickerState(cur / 60, cur % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("第 ${idx + 1} 节 · ${if (isStart) "开始" else "结束"}时间") },
            text = { TimePicker(state = tpState) },
            confirmButton = {
                TextButton(onClick = {
                    val m = tpState.hour * 60 + tpState.minute
                    if (isStart) {
                        val dur = (ends[idx] - starts[idx]).coerceAtLeast(30)
                        starts[idx] = m
                        if (ends[idx] <= m || dur == 45) ends[idx] = (m + dur).coerceAtMost(1439)
                    } else {
                        ends[idx] = m
                    }
                    slotError = null
                    editing = null
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } }
        )
    }
}

@Composable
fun AiConfigSheetContent(
    currentModel: String,
    currentThinking: Boolean,
    hasSavedKey: Boolean,
    onSave: (modelId: String, thinking: Boolean, newKey: String) -> Unit,
    onClearKey: () -> Unit,
    onCancel: () -> Unit,
    currentFallbackToAi: Boolean = true,
    currentPreferRawFile: Boolean = false,
    onSaveImportPrefs: (fallbackToAi: Boolean, preferRawFile: Boolean) -> Unit = { _, _ -> }
) {
    val cs = MaterialTheme.colorScheme
    var tierIdx by remember { mutableIntStateOf(if (currentModel == "deepseek-v4-pro") 1 else 0) }
    var keyText by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(currentThinking) }
    var fallbackToAi by remember { mutableStateOf(currentFallbackToAi) }
    var preferRawFile by remember { mutableStateOf(currentPreferRawFile) }

    Text("DeepSeek AI 助手", style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
    Spacer(Modifier.height(14.dp))

    ExpressiveSegmentedControl(
        labels = listOf("V4.1 Flash", "V4 Pro"),
        selectedIndex = tierIdx,
        onSelect = { tierIdx = it },
        height = 42.dp,
        fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(14.dp))

    YIFormTextField(
        value = keyText,
        onValueChange = { keyText = it },
        label = if (hasSavedKey) "API Key（已加密保存，留空不变）" else "DeepSeek API Key",
        leadingIcon = { Icon(painterResource(R.drawable.ic_key), null, Modifier.size(19.dp)) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(12.dp))

    SettingsGroupCard {
        YIToggleRow(
            iconRes = R.drawable.ic_auto_awesome,
            title = "深度思考",
            subtitle = "开启更深入的冲突检测与排课规划",
            checked = thinking,
            onCheckedChange = { thinking = it },
            showDivider = true
        )
        YIToggleRow(
            iconRes = R.drawable.ic_upload_file,
            title = "本地识别失败时直接交由 AI",
            subtitle = "支持表格（.xlsx/.xls/.csv）、PDF 与截图，本地无法完整解析时直接交付 AI 生成标准课表",
            checked = fallbackToAi,
            onCheckedChange = { fallbackToAi = it },
            showDivider = fallbackToAi
        )
        if (fallbackToAi) {
            YIToggleRow(
                iconRes = R.drawable.ic_document,
                title = "PDF 优先直传原始文件",
                subtitle = "优先以 file 格式直传原文件，接口不支持时自动回退为高清页图",
                checked = preferRawFile,
                onCheckedChange = { preferRawFile = it },
                showDivider = false
            )
        }
    }

    Spacer(Modifier.height(18.dp))
    Button(
        onClick = {
            val modelId = if (tierIdx == 1) "deepseek-v4-pro" else "deepseek-flash"
            onSaveImportPrefs(fallbackToAi, preferRawFile)
            onSave(modelId, thinking, keyText.trim())
        },
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("保存配置", fontWeight = FontWeight.Bold)
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        if (hasSavedKey) {
            TextButton(
                onClick = onClearKey,
                colors = ButtonDefaults.textButtonColors(contentColor = cs.error),
                modifier = Modifier.weight(1f)
            ) { Text("清除 Key") }
        }
        TextButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("取消") }
    }
}

@Composable
fun SingleTextSheetContent(
    title: String,
    label: String,
    initialValue: String,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
    validator: (String) -> String? = { null }
) {
    var value by remember { mutableStateOf(initialValue) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(12.dp))
    YIFormTextField(
        value = value,
        onValueChange = {
            value = it
            errorMsg = null
        },
        label = label,
        errorMessage = errorMsg,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(16.dp))
    Button(
        onClick = {
            val trimmed = value.trim()
            val err = validator(trimmed)
            if (err != null) {
                errorMsg = err
            } else {
                errorMsg = null
                onSave(trimmed)
            }
        },
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) { Text("保存", fontWeight = FontWeight.Bold) }
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
}

@Composable
fun WidgetPinSheetContent(onPickSize: (Int) -> Unit) {
    Text(
        text = "添加桌面小组件",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(bottom = 12.dp)
    )
    val sizes = listOf(
        "小号 (2×2)" to "正在上课独占卡片 · 紧凑预告",
        "中号 (4×2)" to "今日待上多节课程双行全宽卡片",
        "大号 (4×3)" to "全天课程完整列表 · 支持自由拉伸"
    )
    SettingsGroupCard {
        sizes.forEachIndexed { idx, (t, s) ->
            CleanSettingRow(
                iconRes = R.drawable.ic_widgets,
                title = t,
                subtitle = s,
                showDivider = idx < sizes.lastIndex,
                onClick = { onPickSize(idx) }
            ) {
                Icon(
                    painterResource(R.drawable.ic_add),
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
fun PermissionGuideSheetContent(
    notifications: Boolean,
    exact: Boolean,
    onManageNotifications: () -> Unit,
    onClose: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Text("权限与隐私说明", style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
    Spacer(Modifier.height(10.dp))
    Text(
        text = "• 通知权限（${if (notifications) "已开启" else "未开启"}）：用于课前与日程到点横幅提醒。\n" +
            "• 精确提醒权限（${if (exact) "已开启" else "近似模式"}）：用于锁屏与省电模式下准点唤醒。\n" +
            "• 开机广播恢复：重启或修改时区后自动重排提醒。\n" +
            "• 本地文件访问：通过系统文件选择器单次读取所选 PDF 或备份文件。",
        style = MaterialTheme.typography.bodyMedium,
        color = cs.onSurfaceVariant,
        lineHeight = 22.sp
    )
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        FilledTonalButton(
            onClick = onManageNotifications,
            shape = CircleShape,
            modifier = Modifier.weight(1f)
        ) { Text(if (notifications) "管理通知" else "开启通知") }
        Button(
            onClick = onClose,
            shape = CircleShape,
            modifier = Modifier.weight(1f)
        ) { Text("知道了") }
    }
}

@Composable
fun PdfImportReviewSheetContent(
    result: PdfTableParser.Result,
    fresh: List<Item>,
    initialTerm: LocalDate,
    onViewOriginal: () -> Unit,
    onConfirmImport: (LocalDate, List<Item>) -> Unit,
    onCancel: () -> Unit,
    onError: (String) -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    var termStr by remember { mutableStateOf(initialTerm.toString()) }
    var termError by remember { mutableStateOf<String?>(null) }
    var selectionError by remember { mutableStateOf<String?>(null) }
    val checked = remember(fresh) { mutableStateListOf(*Array(fresh.size) { true }) }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "核对导入结果",
            style = MaterialTheme.typography.headlineSmall,
            color = cs.onSurface,
            modifier = Modifier.weight(1f)
        )
        CompactPillButton("查看原 PDF", primary = false, onClick = onViewOriginal)
    }
    Spacer(Modifier.height(6.dp))
    val summary = "识别 ${result.items().size} 条安排，跳过 ${result.items().size - fresh.size} 条重复项。" +
        if (result.warnings().isNotEmpty()) "\n" + result.warnings().joinToString("\n") else ""
    Text(summary, fontSize = 13.sp, color = cs.onSurfaceVariant)
    Spacer(Modifier.height(10.dp))

    YIFormTextField(
        value = termStr,
        onValueChange = {
            termStr = it
            termError = null
        },
        label = "学期第 1 周日期（自动对齐周一）",
        errorMessage = termError,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(12.dp))

    SettingsGroupCard {
        fresh.forEachIndexed { idx, item ->
            YICheckboxRow(
                checked = checked[idx],
                onCheckedChange = {
                    checked[idx] = it
                    selectionError = null
                }
            ) {
                Text(item.title, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                Text(
                    text = "${YIFormat.dayName(item.day)} · ${item.weeks} · ${Schedule.time(item.start)}–${Schedule.time(item.end)}",
                    fontSize = 12.sp,
                    color = cs.primary
                )
                val meta = listOfNotNull(
                    YIFormat.cleanLocation(item.location).takeIf { it.isNotEmpty() },
                    item.teacher.takeIf { it.isNotEmpty() }
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
            }
            if (idx < fresh.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.6.dp,
                    color = ext.subtleDivider
                )
            }
        }
    }

    selectionError?.let { msg ->
        Spacer(Modifier.height(12.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = cs.errorContainer,
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    error(msg)
                }
        ) {
            Text(
                text = msg,
                color = cs.onErrorContainer,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }

    Spacer(Modifier.height(16.dp))
    Button(
        onClick = {
            val first = try {
                Schedule.parseTermMonday(termStr.trim(), initialTerm.year)
            } catch (e: Exception) {
                termError = e.message ?: "请输入有效日期，例如 2026-08-31"
                null
            }
            val chosen = fresh.filterIndexed { i, _ -> checked[i] }
            if (chosen.isEmpty()) {
                selectionError = "请至少选择一条要导入的课程"
            } else {
                selectionError = null
            }
            if (first == null || chosen.isEmpty()) return@Button
            termError = null
            onConfirmImport(first, chosen)
        },
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) { Text("导入所选课程", fontWeight = FontWeight.Bold) }
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
}

internal class PdfReaderSession internal constructor(
    val pageCount: Int,
    private val temp: File,
    private val renderPageBlock: (Int) -> Bitmap?,
    private val closeRendererBlock: () -> Unit,
    private val extractStructuredBlock: (Context, File, () -> Boolean) -> PdfImporter.PageContent
) {
    constructor(
        renderer: PdfRenderer,
        fd: ParcelFileDescriptor,
        temp: File
    ) : this(
        pageCount = renderer.pageCount,
        temp = temp,
        renderPageBlock = { safeIdx ->
            var bmp: Bitmap? = null
            try {
                renderer.openPage(safeIdx).use { p ->
                    val scale = minOf(1400f / p.width, 2000f / p.height)
                    bmp = Bitmap.createBitmap(
                        (p.width * scale).toInt().coerceAtLeast(1),
                        (p.height * scale).toInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    bmp!!.eraseColor(AndroidColor.WHITE)
                    p.render(bmp!!, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                bmp
            } catch (t: Throwable) {
                bmp?.recycle()
                throw t
            }
        },
        closeRendererBlock = {
            kotlin.runCatching { renderer.close() }
            kotlin.runCatching { fd.close() }
        },
        extractStructuredBlock = { ctx, file, isCancelled ->
            PdfImporter().extractStructuredPages(ctx, file, isCancelled)
        }
    )

    private val renderMutex = Mutex()
    private val extractMutex = Mutex()
    private val tempCleanupLock = Any()

    @Volatile
    private var closed = false
    private var activeExtractions = 0
    private var tempDeleted = false

    private var cachedStructured: PdfImporter.PageContent? = null

    suspend fun loadStructuredContent(context: Context): PdfImporter.PageContent? = withContext(Dispatchers.IO) {
        extractMutex.withLock {
            if (closed || !isActive) return@withContext null
            cachedStructured?.let { return@withContext it }
            val acquired = synchronized(tempCleanupLock) {
                if (closed || tempDeleted) {
                    false
                } else {
                    activeExtractions++
                    true
                }
            }
            if (!acquired) return@withContext null
            try {
                if (closed || !isActive) return@withContext null
                val extracted = extractStructuredBlock(context, temp) { closed || !isActive }
                if (closed || !isActive) return@withContext null
                cachedStructured = extracted
                extracted
            } catch (e: CancellationException) {
                if (closed) {
                    null
                } else {
                    throw e
                }
            } finally {
                val shouldDeleteTemp = synchronized(tempCleanupLock) {
                    activeExtractions--
                    if (closed && activeExtractions == 0 && !tempDeleted) {
                        tempDeleted = true
                        true
                    } else {
                        false
                    }
                }
                if (shouldDeleteTemp) {
                    runCatching { temp.delete() }
                }
            }
        }
    }

    suspend fun renderPage(pageIdx: Int): Bitmap? = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            if (closed || !isActive) return@withContext null
            val safeIdx = pageIdx.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            var bmp: Bitmap? = null
            try {
                bmp = renderPageBlock(safeIdx)
                if (closed || !isActive) {
                    bmp?.recycle()
                    null
                } else {
                    bmp
                }
            } catch (e: CancellationException) {
                bmp?.recycle()
                throw e
            } catch (t: Throwable) {
                bmp?.recycle()
                throw t
            }
        }
    }

    suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            val shouldDeleteTemp = renderMutex.withLock {
                val alreadyClosed = synchronized(tempCleanupLock) {
                    if (closed) {
                        true
                    } else {
                        closed = true
                        false
                    }
                }
                if (alreadyClosed) return@withLock false
                closeRendererBlock()
                synchronized(tempCleanupLock) {
                    if (activeExtractions == 0 && !tempDeleted) {
                        tempDeleted = true
                        true
                    } else {
                        false
                    }
                }
            }
            if (shouldDeleteTemp) {
                runCatching { temp.delete() }
            }
        }
    }
}

@Composable
fun PdfReaderSheetContent(uri: Uri, onClose: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val currentOnError by rememberUpdatedState(onError)
    var pageIdx by remember(uri) { mutableIntStateOf(0) }
    var pageCount by remember(uri) { mutableIntStateOf(0) }
    var viewMode by remember(uri) { mutableIntStateOf(0) } // 0 = 图片预览, 1 = 结构化文本
    var session by remember(uri) { mutableStateOf<PdfReaderSession?>(null) }
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(uri) { mutableStateOf(true) }
    var structuredContent by remember(uri) { mutableStateOf<PdfImporter.PageContent?>(null) }
    var isExtractingText by remember(uri) { mutableStateOf(false) }
    var textExtractError by remember(uri) { mutableStateOf<String?>(null) }

    DisposableEffect(bitmap) {
        val currentBitmap = bitmap
        onDispose {
            if (currentBitmap != null && !currentBitmap.isRecycled) {
                currentBitmap.recycle()
            }
        }
    }

    LaunchedEffect(uri) {
        isLoading = true
        var openedSession: PdfReaderSession? = null
        try {
            withContext(Dispatchers.IO) {
                var temp: File? = null
                var fd: ParcelFileDescriptor? = null
                var renderer: PdfRenderer? = null
                try {
                    temp = File.createTempFile("preview-", ".pdf", context.cacheDir)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(temp).use { out ->
                            val buf = ByteArray(8192)
                            var n: Int
                            var total = 0
                            while (input.read(buf).also { n = it } != -1) {
                                ensureActive()
                                total += n
                                if (total > 20 * 1024 * 1024) throw IOException("PDF 超过 20MB")
                                out.write(buf, 0, n)
                            }
                        }
                    } ?: throw IOException("无法打开 PDF")
                    ensureActive()
                    fd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
                    renderer = PdfRenderer(fd)
                    if (renderer.pageCount <= 0) throw IOException("无法预览 PDF")
                    openedSession = PdfReaderSession(renderer, fd, temp)
                } catch (t: Throwable) {
                    runCatching { renderer?.close() }
                    runCatching { fd?.close() }
                    runCatching { temp?.delete() }
                    throw t
                }
            }
            val active = openedSession ?: return@LaunchedEffect
            ensureActive()
            pageCount = active.pageCount
            session = active
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            isLoading = false
            currentOnError(e.message ?: "无法预览 PDF")
        } finally {
            if (session === openedSession) {
                session = null
            }
            openedSession?.close()
        }
    }

    LaunchedEffect(session, pageIdx) {
        val activeSession = session ?: return@LaunchedEffect
        isLoading = true
        try {
            val rendered = activeSession.renderPage(pageIdx)
            if (rendered != null) {
                if (isActive) {
                    bitmap = rendered
                } else {
                    rendered.recycle()
                }
            }
            if (isActive) {
                isLoading = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isActive) {
                isLoading = false
            }
            currentOnError(e.message ?: "无法预览 PDF")
        }
    }

    LaunchedEffect(session, viewMode) {
        val activeSession = session ?: return@LaunchedEffect
        if (viewMode != 1 || structuredContent != null) return@LaunchedEffect
        isExtractingText = true
        textExtractError = null
        try {
            val extracted = activeSession.loadStructuredContent(context)
            if (isActive) {
                structuredContent = extracted
                isExtractingText = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isActive) {
                isExtractingText = false
                textExtractError = e.message ?: "无法提取 PDF 文本"
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("原始课表 PDF", style = MaterialTheme.typography.headlineSmall, color = cs.onSurface, modifier = Modifier.weight(1f))
        if (pageCount > 0) {
            val pageAnnouncement = "当前显示第 ${pageIdx + 1} 页，共 $pageCount 页"
            Text(
                text = "第 ${pageIdx + 1} / $pageCount 页",
                fontSize = 13.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .liveStatus()
                    .semantics {
                        contentDescription = pageAnnouncement
                    }
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    ExpressiveSegmentedControl(
        labels = listOf("图片预览", "结构化文本"),
        selectedIndex = viewMode,
        onSelect = { viewMode = it },
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        FilledTonalButton(
            onClick = { if (pageIdx > 0) pageIdx-- },
            enabled = pageIdx > 0,
            modifier = Modifier.weight(1f)
        ) { Text("上一页") }
        FilledTonalButton(
            onClick = { if (pageIdx + 1 < pageCount) pageIdx++ },
            enabled = pageIdx + 1 < pageCount,
            modifier = Modifier.weight(1f)
        ) { Text("下一页") }
    }
    Spacer(Modifier.height(12.dp))
    if (viewMode == 0) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 200.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            val activeBitmap = bitmap?.takeUnless { it.isRecycled }
            if (activeBitmap != null) {
                val pageDesc = if (pageCount > 0) {
                    "PDF 页面，第 ${pageIdx + 1} 页，共 $pageCount 页"
                } else {
                    "PDF 页面"
                }
                Image(
                    bitmap = activeBitmap.asImageBitmap(),
                    contentDescription = pageDesc,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (isLoading) {
                CircularProgressIndicator()
            }
        }
    } else {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 200.dp, max = 380.dp),
            shape = RoundedCornerShape(16.dp),
            color = ext.cardSurface,
            border = BorderStroke(0.65.dp, ext.subtleDivider)
        ) {
            val textScroll = rememberScrollState()
            val pageText = structuredContent?.pageTexts()?.getOrNull(pageIdx).orEmpty().trim()
            val parsedItems = structuredContent?.parsedItems().orEmpty()
            when {
                isExtractingText || (structuredContent == null && textExtractError == null && session != null) -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 200.dp)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "正在提取页面文本…",
                                fontSize = 13.sp,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.liveStatus()
                            )
                        }
                    }
                }
                textExtractError != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 200.dp)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = textExtractError ?: "无法提取 PDF 文本",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.error
                        )
                    }
                }
                pageText.isEmpty() && parsedItems.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 200.dp)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "当前页面未检测到可提取文本，可能是扫描图片型 PDF，暂不支持图片文字识别，请切换至「图片预览」查看。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(textScroll)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (parsedItems.isNotEmpty()) {
                                Text(
                                    text = "已解析课程条目（共 ${parsedItems.size} 项）",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.primary,
                                    modifier = Modifier.semantics { heading() }
                                )
                                parsedItems.forEach { course ->
                                    val loc = YIFormat.cleanLocation(course.location)
                                    val meta = buildList {
                                        add(YIFormat.dayName(course.day))
                                        add("${Schedule.time(course.start)}-${Schedule.time(course.end)}")
                                        if (course.weeks.isNotBlank()) add("${course.weeks}周")
                                        if (loc.isNotBlank() && loc != "未排地点") add(loc)
                                        if (course.teacher.isNotBlank()) add(course.teacher)
                                    }.joinToString(" · ")
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = cs.surfaceContainerLow,
                                        border = BorderStroke(0.5.dp, ext.subtleDivider),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                            Text(
                                                text = course.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = cs.onSurface
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = meta,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                            if (pageText.isNotEmpty()) {
                                Text(
                                    text = "第 ${pageIdx + 1} 页文本内容",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Text(
                                    text = pageText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface
                                )
                            } else {
                                Text(
                                    text = "第 ${pageIdx + 1} 页未检测到可提取文本，可能是扫描图片页。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Button(onClick = onClose, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text("关闭") }
}

internal fun resolveDatePickerInitialMillis(rawDate: String, fallback: LocalDate): Long {
    val parsedMillis = runCatching {
        val parsed = LocalDate.parse(rawDate.trim())
        if (!Item.isSupportedYear(parsed.year)) return@runCatching null
        parsed.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }.getOrNull()
    if (parsedMillis != null) return parsedMillis
    return runCatching {
        fallback.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }.getOrElse {
        LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
}

