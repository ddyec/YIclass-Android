package com.ddyec.yiclass.ui.settings

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.ui.components.*
import com.ddyec.yiclass.ui.theme.LocalYIColors
import com.ddyec.yiclass.ui.theme.YIAccentPresets
import com.ddyec.yiclass.ui.theme.YICategory
import com.google.android.material.color.DynamicColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun SettingsScreen(
    tableTitle: String,
    items: List<Item>,
    termMonday: LocalDate,
    zone: ZoneId,
    themeMode: Int,
    dynamicColor: Boolean,
    accentPreset: Int,
    modelTierLabel: String,
    notificationsEnabled: Boolean,
    exactAlarmEnabled: Boolean,
    widgetDebugTomorrow: Boolean,
    liveNotificationCard: Boolean,
    onRenameTable: () -> Unit,
    onEditTerm: () -> Unit,
    onEditSlots: () -> Unit,
    onEditZone: () -> Unit,
    onChangeThemeMode: (Int) -> Unit,
    onChangeAccentPreset: (Int) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onRequestNotification: () -> Unit,
    onRequestExactAlarm: () -> Unit,
    onPinWidget: () -> Unit,
    onToggleDebugTomorrow: (Boolean) -> Unit,
    onToggleLiveCard: (Boolean) -> Unit,
    onShowPermissionGuide: () -> Unit,
    onConfigureAi: () -> Unit,
    onImportPdf: () -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onViewPdf: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    val courseCount = items.count { it.type != "EVENT" }
    val eventCount = items.size - courseCount
    val currentWeek = Schedule.week(LocalDate.now(zone).with(DayOfWeek.MONDAY), termMonday)
    val dynamicAvailable = DynamicColors.isDynamicColorAvailable()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineMedium,
                color = cs.onSurface
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)
        ) {
            // Sculptural Brand Hero Card
            item(key = "brand") {
                val shape = RoundedCornerShape(24.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(
                            Brush.linearGradient(
                                listOf(cs.primaryContainer, cs.surfaceContainerLowest)
                            )
                        )
                        .border(
                            0.85.dp,
                            cs.primary.copy(alpha = if (ext.isDark) 0.30f else 0.18f),
                            shape
                        )
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.brand_logo),
                            contentDescription = "YIClass",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(54.dp)
                                .shadow(3.dp, RoundedCornerShape(15.dp))
                                .clip(RoundedCornerShape(15.dp))
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "YIClass",
                                    fontSize = 19.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = cs.onPrimaryContainer
                                )
                                if (currentWeek in 1..30) {
                                    Spacer(Modifier.width(8.dp))
                                    PillBadge(
                                        text = "第 $currentWeek 周",
                                        containerColor = cs.primary.copy(alpha = if (ext.isDark) 0.28f else 0.14f),
                                        contentColor = cs.onPrimaryContainer,
                                        fontSize = 11.sp,
                                        horizontalPadding = 8.dp,
                                        verticalPadding = 2.5.dp
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "$tableTitle · $courseCount 项课程" +
                                    if (eventCount > 0) " · $eventCount 项日程" else "",
                                fontSize = 13.sp,
                                color = cs.onPrimaryContainer.copy(alpha = 0.82f)
                            )
                        }
                    }
                }
            }

            // Inline Expressive Theme & Palette Studio
            item(key = "theme_studio") {
                SectionLabel("外观与主题色")
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = cs.surfaceContainerLowest,
                    border = BorderStroke(0.7.dp, ext.gridHairline.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        val themeIdx = when (themeMode) {
                            1 -> 1
                            2 -> 2
                            else -> 0
                        }
                        ExpressiveSegmentedControl(
                            labels = listOf("跟随系统", "浅色", "深色"),
                            selectedIndex = themeIdx,
                            onSelect = { idx ->
                                val mode = when (idx) {
                                    1 -> 1
                                    2 -> 2
                                    else -> -1
                                }
                                onChangeThemeMode(mode)
                            },
                            height = 38.dp,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            YIAccentPresets.forEach { preset ->
                                val selected = !dynamicColor && accentPreset == preset.id
                                val swatchColor = if (ext.isDark) preset.swatchDark else preset.swatchLight
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .weight(1f)
                                        .springClickable(pressedScale = 0.92f) {
                                            if (dynamicColor) onToggleDynamicColor(false)
                                            onChangeAccentPreset(preset.id)
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .let { m ->
                                                if (selected) m.border(2.dp, swatchColor, CircleShape) else m
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (selected) 30.dp else 32.dp)
                                                .clip(CircleShape)
                                                .background(swatchColor),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_check),
                                                    contentDescription = preset.name,
                                                    tint = if (ext.isDark) preset.onPrimaryDark else preset.onPrimaryLight,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = preset.name,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) swatchColor else cs.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        if (dynamicAvailable) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp),
                                thickness = 0.7.dp,
                                color = ext.gridHairline.copy(alpha = 0.6f)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .springClickable(pressedScale = 0.98f) {
                                        onToggleDynamicColor(!dynamicColor)
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SquircleIconBadge(
                                    iconRes = R.drawable.ic_palette,
                                    category = YICategory.INDIGO,
                                    size = 32.dp,
                                    iconSize = 17.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "动态配色",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = dynamicColor,
                                    onCheckedChange = onToggleDynamicColor
                                )
                            }
                        }
                    }
                }
            }

            // Schedule & Time
            item(key = "sec_schedule") {
                SectionLabel("课表与时间")
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_edit,
                    category = YICategory.BLUE,
                    title = "课表名称",
                    index = 0,
                    count = 4,
                    onClick = onRenameTable
                ) { ValueChevron(tableTitle) }
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_school,
                    category = YICategory.BLUE,
                    title = "学期首周",
                    index = 1,
                    count = 4,
                    onClick = onEditTerm
                ) { ValueChevron(termMonday.toString()) }
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_schedule,
                    category = YICategory.BLUE,
                    title = "作息时间",
                    index = 2,
                    count = 4,
                    onClick = onEditSlots
                ) { ValueChevron("10 节") }
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_public,
                    category = YICategory.TEAL,
                    title = "时区",
                    index = 3,
                    count = 4,
                    onClick = onEditZone
                ) { ValueChevron(zone.id) }
            }

            // Reminders & Widgets
            item(key = "sec_reminders") {
                SectionLabel("提醒与小组件")
                val hasExactRow = Build.VERSION.SDK_INT >= 31
                val total = if (hasExactRow) 6 else 5
                var pos = 0

                SegmentedSettingRow(
                    iconRes = R.drawable.ic_notifications,
                    category = YICategory.EMERALD,
                    title = "课程与日程通知",
                    index = pos++,
                    count = total,
                    onClick = onRequestNotification
                ) {
                    if (notificationsEnabled) {
                        PillBadge("已开启", ext.successBg, ext.successFg, fontSize = 12.sp)
                    } else {
                        CompactPillButton("开启", primary = true, onClick = onRequestNotification)
                    }
                }

                if (hasExactRow) {
                    SegmentedSettingRow(
                        iconRes = R.drawable.ic_alarm,
                        category = YICategory.AMBER,
                        title = "精确时间唤醒",
                        index = pos++,
                        count = total,
                        onClick = onRequestExactAlarm
                    ) {
                        if (exactAlarmEnabled) {
                            PillBadge("已开启", ext.successBg, ext.successFg, fontSize = 12.sp)
                        } else {
                            CompactPillButton("开启", primary = true, onClick = onRequestExactAlarm)
                        }
                    }
                }

                SegmentedSettingRow(
                    iconRes = R.drawable.ic_widgets,
                    category = YICategory.BLUE,
                    title = "桌面课表小组件",
                    index = pos++,
                    count = total,
                    onClick = onPinWidget
                ) { CompactPillButton("添加", primary = false, onClick = onPinWidget) }

                SegmentedSettingRow(
                    iconRes = R.drawable.ic_auto_awesome,
                    category = YICategory.AMBER,
                    title = "小组件调试：明日课程",
                    index = pos++,
                    count = total,
                    onClick = { onToggleDebugTomorrow(!widgetDebugTomorrow) }
                ) { Switch(checked = widgetDebugTomorrow, onCheckedChange = onToggleDebugTomorrow) }

                SegmentedSettingRow(
                    iconRes = R.drawable.ic_event_available,
                    category = YICategory.EMERALD,
                    title = "锁屏常驻课表卡片",
                    index = pos++,
                    count = total,
                    onClick = { onToggleLiveCard(!liveNotificationCard) }
                ) { Switch(checked = liveNotificationCard, onCheckedChange = onToggleLiveCard) }

                SegmentedSettingRow(
                    iconRes = R.drawable.ic_privacy_tip,
                    category = YICategory.TEAL,
                    title = "权限与隐私说明",
                    index = pos,
                    count = total,
                    onClick = onShowPermissionGuide
                ) { ChevronIcon() }
            }

            // AI Assistant
            item(key = "sec_ai") {
                SectionLabel("AI 助手")
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_book,
                    category = YICategory.BLUE,
                    title = "DeepSeek AI 助手",
                    index = 0,
                    count = 1,
                    onClick = onConfigureAi
                ) { ValueChevron(modelTierLabel) }
            }

            // Data & Backup
            item(key = "sec_data") {
                SectionLabel("数据与备份")
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_upload_file,
                    category = YICategory.TEAL,
                    title = "从本地 PDF 导入",
                    index = 0,
                    count = 4,
                    onClick = onImportPdf
                ) { ChevronIcon() }
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_download,
                    category = YICategory.TEAL,
                    title = "导出 JSON 备份",
                    index = 1,
                    count = 4,
                    onClick = onExportBackup
                ) { ChevronIcon() }
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_restore,
                    category = YICategory.TEAL,
                    title = "恢复 JSON 备份",
                    index = 2,
                    count = 4,
                    onClick = onRestoreBackup
                ) { ChevronIcon() }
                SegmentedSettingRow(
                    iconRes = R.drawable.ic_pdf,
                    category = YICategory.ROSE,
                    title = "阅读本地 PDF",
                    index = 3,
                    count = 4,
                    onClick = onViewPdf
                ) { ChevronIcon() }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 16.dp, bottom = 7.dp)
    )
}

@Composable
private fun ValueChevron(value: String) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = value,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp)
        )
        Spacer(Modifier.width(4.dp))
        ChevronIcon()
    }
}

@Composable
private fun ChevronIcon() {
    Icon(
        painter = painterResource(R.drawable.ic_chevron_right),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.size(18.dp)
    )
}
