package com.ddyec.yiclass.ui.settings

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
    val density = LocalDensity.current
    val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val courseCount = items.count { it.type != "EVENT" }
    val eventCount = items.size - courseCount
    val currentWeek = Schedule.week(LocalDate.now(zone).with(DayOfWeek.MONDAY), termMonday)
    val dynamicAvailable = DynamicColors.isDynamicColorAvailable()
    val activePreset = YIAccentPresets.getOrElse(accentPreset) { YIAccentPresets[0] }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 32.dp,
            bottom = navBottomDp + 92.dp
        )
    ) {
        // Generous editorial page header with calm top breathing room
        item(key = "header") {
            Text(
                text = "设置",
                style = MaterialTheme.typography.displaySmall,
                color = cs.onSurface,
                modifier = Modifier.padding(start = 6.dp, bottom = 18.dp)
            )
        }

        // Understated, architectural Brand Card
        item(key = "brand") {
            SettingsGroupCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(R.drawable.brand_logo),
                        contentDescription = "YIClass",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(13.dp))
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "YIClass",
                            fontSize = 17.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "$tableTitle · $courseCount 项课程" +
                                if (eventCount > 0) " · $eventCount 项日程" else "",
                            fontSize = 12.5.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (currentWeek in 1..30) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "第 $currentWeek 周",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary
                        )
                    }
                }
            }
        }

        // Restrained, high-craft Appearance & Color Studio
        item(key = "theme_studio") {
            SectionLabel("外观")
            SettingsGroupCard {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val themeIdx = when (themeMode) {
                        1 -> 1
                        2 -> 2
                        else -> 0
                    }
                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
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
                            height = 36.dp,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 18.dp),
                        thickness = 0.6.dp,
                        color = ext.subtleDivider
                    )

                    // Sleek pigment swatch bar with 48dp x 48dp non-overlapping touch targets
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "主题色调",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (dynamicColor) "跟随系统壁纸" else activePreset.name,
                                fontSize = 12.sp,
                                color = cs.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (dynamicColor) 0.45f else 1f)
                        ) {
                            YIAccentPresets.forEach { preset ->
                                val isSelected = !dynamicColor && accentPreset == preset.id
                                val swatchColor = if (ext.isDark) preset.swatchDark else preset.swatchLight
                                TouchTargetBox(
                                    onClick = {
                                        if (dynamicColor) onToggleDynamicColor(false)
                                        onChangeAccentPreset(preset.id)
                                    },
                                    pressedScale = 0.88f,
                                    role = Role.RadioButton,
                                    description = preset.name,
                                    modifier = Modifier.semantics {
                                        selected = isSelected
                                    }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .let { m ->
                                                if (isSelected) m.border(1.75.dp, swatchColor, CircleShape) else m
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (isSelected) 20.dp else 22.dp)
                                                .clip(CircleShape)
                                                .background(swatchColor)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (dynamicAvailable) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 18.dp),
                            thickness = 0.6.dp,
                            color = ext.subtleDivider
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleDynamicColor(!dynamicColor) }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "动态配色",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "自动适配 Material You 系统壁纸色系",
                                    fontSize = 12.sp,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = dynamicColor,
                                onCheckedChange = onToggleDynamicColor
                            )
                        }
                    }
                }
            }
        }

        // Schedule & Time — single unified card with calm monochrome icons & inset dividers
        item(key = "sec_schedule") {
            SectionLabel("课表与时间")
            SettingsGroupCard {
                CleanSettingRow(
                    iconRes = R.drawable.ic_edit,
                    title = "课表名称",
                    showDivider = true,
                    onClick = onRenameTable
                ) { ValueChevron(tableTitle) }
                CleanSettingRow(
                    iconRes = R.drawable.ic_school,
                    title = "学期首周",
                    showDivider = true,
                    onClick = onEditTerm
                ) { ValueChevron(termMonday.toString()) }
                CleanSettingRow(
                    iconRes = R.drawable.ic_schedule,
                    title = "作息时间",
                    showDivider = true,
                    onClick = onEditSlots
                ) { ValueChevron("10 节") }
                CleanSettingRow(
                    iconRes = R.drawable.ic_public,
                    title = "时区",
                    showDivider = false,
                    onClick = onEditZone
                ) { ValueChevron(zone.id) }
            }
        }

        // Reminders & Widgets
        item(key = "sec_reminders") {
            SectionLabel("提醒与小组件")
            val hasExactRow = Build.VERSION.SDK_INT >= 31
            SettingsGroupCard {
                CleanSettingRow(
                    iconRes = R.drawable.ic_notifications,
                    title = "课程与日程通知",
                    showDivider = true,
                    onClick = onRequestNotification
                ) {
                    StatusTrailing(
                        active = notificationsEnabled,
                        activeLabel = "已开启",
                        actionLabel = "去开启"
                    )
                }

                if (hasExactRow) {
                    CleanSettingRow(
                        iconRes = R.drawable.ic_alarm,
                        title = "精确时间唤醒",
                        showDivider = true,
                        onClick = onRequestExactAlarm
                    ) {
                        StatusTrailing(
                            active = exactAlarmEnabled,
                            activeLabel = "已开启",
                            actionLabel = "去开启"
                        )
                    }
                }

                CleanSettingRow(
                    iconRes = R.drawable.ic_widgets,
                    title = "桌面课表小组件",
                    showDivider = true,
                    onClick = onPinWidget
                ) {
                    ActionChevron("添加")
                }

                CleanSettingRow(
                    iconRes = R.drawable.ic_auto_awesome,
                    title = "小组件调试：明日课程",
                    showDivider = true,
                    onClick = { onToggleDebugTomorrow(!widgetDebugTomorrow) }
                ) {
                    Switch(checked = widgetDebugTomorrow, onCheckedChange = onToggleDebugTomorrow)
                }

                CleanSettingRow(
                    iconRes = R.drawable.ic_event_available,
                    title = "锁屏常驻课表卡片",
                    showDivider = true,
                    onClick = { onToggleLiveCard(!liveNotificationCard) }
                ) {
                    Switch(checked = liveNotificationCard, onCheckedChange = onToggleLiveCard)
                }

                CleanSettingRow(
                    iconRes = R.drawable.ic_privacy_tip,
                    title = "权限与隐私说明",
                    showDivider = false,
                    onClick = onShowPermissionGuide
                ) { ChevronIcon() }
            }
        }

        // AI Assistant
        item(key = "sec_ai") {
            SectionLabel("AI 助手")
            SettingsGroupCard {
                CleanSettingRow(
                    iconRes = R.drawable.ic_book,
                    title = "DeepSeek AI 助手",
                    showDivider = false,
                    onClick = onConfigureAi
                ) { ValueChevron(modelTierLabel) }
            }
        }

        // Data & Backup
        item(key = "sec_data") {
            SectionLabel("数据与备份")
            SettingsGroupCard {
                CleanSettingRow(
                    iconRes = R.drawable.ic_upload_file,
                    title = "从本地 PDF 导入",
                    showDivider = true,
                    onClick = onImportPdf
                ) { ChevronIcon() }
                CleanSettingRow(
                    iconRes = R.drawable.ic_download,
                    title = "导出 JSON 备份",
                    showDivider = true,
                    onClick = onExportBackup
                ) { ChevronIcon() }
                CleanSettingRow(
                    iconRes = R.drawable.ic_restore,
                    title = "恢复 JSON 备份",
                    showDivider = true,
                    onClick = onRestoreBackup
                ) { ChevronIcon() }
                CleanSettingRow(
                    iconRes = R.drawable.ic_pdf,
                    title = "阅读本地 PDF",
                    showDivider = false,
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
        modifier = Modifier.padding(start = 8.dp, top = 22.dp, bottom = 8.dp)
    )
}

@Composable
private fun StatusTrailing(active: Boolean, activeLabel: String, actionLabel: String) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    if (active) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(ext.successFg)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = activeLabel,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = cs.onSurfaceVariant
            )
        }
    } else {
        ActionChevron(actionLabel)
    }
}

@Composable
private fun ActionChevron(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(2.dp))
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun ValueChevron(value: String) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = value,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Normal,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 148.dp)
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
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f),
        modifier = Modifier.size(17.dp)
    )
}
