@file:OptIn(ExperimentalMaterial3Api::class)

package com.ddyec.yiclass.ui.assistant

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddyec.yiclass.R
import com.ddyec.yiclass.ai.AssistantClient
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.ui.components.*
import com.ddyec.yiclass.ui.theme.LocalYIColors
import com.ddyec.yiclass.ui.theme.YIMotion
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

private val HISTORY_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Stable
internal class AssistantComposerState(initialText: String = "") {
    var text by mutableStateOf(initialText)

    fun clear() {
        text = ""
    }

    fun setDraft(value: String) {
        text = value
    }
}

internal object AssistantRecompositionProbe {
    var onOverlayComposed: (() -> Unit)? = null
    var onBackdropComposed: (() -> Unit)? = null
    var onMessageBubbleComposed: (() -> Unit)? = null
    var onComposerComposed: (() -> Unit)? = null
}

@Composable
fun AssistantOverlay(
    modelBadge: String,
    messages: List<AssistantHistoryStore.Message>,
    busy: Boolean,
    pendingAttachment: AssistantClient.Attachment?,
    pendingThumbnail: Bitmap?,
    lastUndoMessageIndex: Int,
    canUndo: Boolean,
    archive: AssistantHistoryStore.Archive,
    zone: ZoneId,
    onClose: () -> Unit,
    onOpenModelConfig: () -> Unit,
    onNewChat: () -> Unit,
    onOpenConversation: (AssistantHistoryStore.Conversation) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onRestoreRevision: (AssistantHistoryStore.Revision) -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onClearAttachment: () -> Unit,
    onSend: (String) -> Unit,
    onCancelBusy: () -> Unit,
    onUndoLastChange: () -> Unit,
    restoredDraft: String? = null,
    onDraftRestored: () -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    AssistantRecompositionProbe.onOverlayComposed?.invoke()
    val composerState = remember { AssistantComposerState() }
    LaunchedEffect(restoredDraft) {
        if (!restoredDraft.isNullOrEmpty()) {
            if (composerState.text.isBlank()) {
                composerState.setDraft(restoredDraft)
            }
            onDraftRestored()
        }
    }
    var showHistory by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, busy) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
        }
    }

    val glassBg = ext.cardSurface.copy(alpha = if (ext.isDark) 0.90f else 0.95f)
    val glassStroke = ext.dockBorder
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    val sheetOffsetY = remember { Animatable(0f) }
    val sheetOffsetState: State<Float> = sheetOffsetY.asState()
    val dragScope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics { isTraversalGroup = true }
    ) {
        // Layer 1: Scrim & full-screen touch/scroll shield — intercepts ALL stray pointer/drag
        // events so touches and vertical/horizontal swipes NEVER pass through to underlying screens.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.24f))
                .pointerInput(onClose) {
                    val slop = viewConfiguration.touchSlop
                    awaitPointerEventScope {
                        while (true) {
                            val ev0 = awaitPointerEvent()
                            val down = ev0.changes.firstOrNull { it.pressed } ?: continue
                            val startPos = down.position
                            ev0.changes.forEach { it.consume() }
                            var moved = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                ev.changes.forEach { it.consume() }
                                val active = ev.changes.firstOrNull { it.id == down.id }
                                if (active == null || !active.pressed) {
                                    if (!moved) onClose()
                                    break
                                }
                                if ((active.position - startPos).getDistance() > slop) {
                                    moved = true
                                }
                            }
                        }
                    }
                }
        )

        val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 18.dp)
                .graphicsLayer { translationY = sheetOffsetState.value.coerceAtLeast(0f) }
                .clip(sheetShape)
                .background(cs.surface)
        ) {
            // Sheet-level sibling touch/scroll absorber (sits BEHIND sheet children so interactive
            // controls & LazyColumn work undisturbed, while any unhit area absorbs every pointer event)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    }
            )

            // Ethereal Multi-Orb Ambient Aurora Backdrop (harmonizes with Dynamic Color)
            AssistantRecompositionProbe.onBackdropComposed?.invoke()
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ext.ambientPrimary.copy(alpha = if (ext.isDark) 0.18f else 0.10f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.2f, h * 0.12f),
                        radius = w * 0.9f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ext.ambientSecondary.copy(alpha = if (ext.isDark) 0.13f else 0.07f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.85f, h * 0.42f),
                        radius = w * 0.78f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            cs.primary.copy(alpha = if (ext.isDark) 0.08f else 0.04f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.25f, h * 0.88f),
                        radius = w * 0.75f
                    )
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Pull-down-to-dismiss header zone (grabber + top controls)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(onClose, dismissThresholdPx) {
                            var rawDragY = 0f
                            detectVerticalDragGestures(
                                onDragStart = {
                                    rawDragY = 0f
                                    dragScope.launch { sheetOffsetY.stop() }
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    rawDragY = (rawDragY + dragAmount).coerceAtLeast(0f)
                                    dragScope.launch { sheetOffsetY.snapTo(rawDragY) }
                                },
                                onDragEnd = {
                                    val shouldClose = rawDragY > dismissThresholdPx
                                    rawDragY = 0f
                                    if (shouldClose) {
                                        dragScope.launch { sheetOffsetY.snapTo(0f) }
                                        onClose()
                                    } else {
                                        dragScope.launch {
                                            sheetOffsetY.animateTo(
                                                0f,
                                                animationSpec = YIMotion.expressiveSpring()
                                            )
                                        }
                                    }
                                },
                                onDragCancel = {
                                    rawDragY = 0f
                                    dragScope.launch {
                                        sheetOffsetY.animateTo(
                                            0f,
                                            animationSpec = YIMotion.expressiveSpring()
                                        )
                                    }
                                }
                            )
                        }
                ) {
                    // Grabber pill with generous top breathing room
                    Box(
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(cs.onSurfaceVariant.copy(alpha = 0.34f))
                            .align(Alignment.CenterHorizontally)
                    )

                    // Frosted floating top controls
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                    Surface(
                        shape = CircleShape,
                        color = glassBg,
                        border = BorderStroke(0.9.dp, glassStroke),
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .size(42.dp)
                            .springClickable(
                                pressedScale = 0.91f,
                                description = "关闭助手",
                                onClick = onClose
                            )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        TouchTargetBox(
                            onClick = onOpenModelConfig,
                            pressedScale = 0.95f,
                            role = Role.Button,
                            description = "切换 AI 模型"
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = glassBg,
                                border = BorderStroke(0.9.dp, glassStroke),
                                shadowElevation = 1.5.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_auto_awesome),
                                        contentDescription = null,
                                        tint = cs.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = modelBadge,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = glassBg,
                        border = BorderStroke(0.9.dp, glassStroke),
                        shadowElevation = 2.dp,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TouchTargetBox(
                                onClick = {
                                    composerState.clear()
                                    onNewChat()
                                },
                                pressedScale = 0.90f,
                                role = Role.Button,
                                description = "新对话"
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_new_chat),
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            TouchTargetBox(
                                onClick = { showHistory = true },
                                enabled = !busy,
                                pressedScale = 0.90f,
                                role = Role.Button,
                                description = "历史记录",
                                modifier = Modifier.alpha(if (busy) 0.35f else 1f)
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_history),
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
                }

                // Main Content Stage
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    if (messages.isEmpty() && !busy) {
                        AssistantEmptyStage(
                            glassBg = glassBg,
                            glassStroke = glassStroke,
                            onPickSuggestion = { prompt ->
                                if (prompt == "__PICK_IMAGE__") onPickImage()
                                else composerState.setDraft(prompt)
                            }
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            itemsIndexed(
                                items = messages,
                                key = { idx, msg ->
                                    "${idx}_${msg.role.orEmpty()}_${msg.content.orEmpty().hashCode()}_${msg.attachmentLabel.orEmpty().hashCode()}"
                                }
                            ) { idx, msg ->
                                MessageBubble(
                                    msg = msg,
                                    glassBg = glassBg,
                                    glassStroke = glassStroke,
                                    showUndo = canUndo && idx == lastUndoMessageIndex,
                                    onUndo = onUndoLastChange
                                )
                            }
                            if (busy) {
                                item(key = "busy") {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = glassBg,
                                        border = BorderStroke(0.9.dp, glassStroke),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.5.dp
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Text(
                                                text = "正在整理课表方案…",
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = cs.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(
                                                onClick = onCancelBusy,
                                                modifier = Modifier.defaultMinSize(
                                                    minWidth = MinTouchTargetSize,
                                                    minHeight = MinTouchTargetSize
                                                ),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                            ) {
                                                Text(
                                                    text = "取消",
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = cs.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Floating Frosted Glass Composer
                AssistantComposerBar(
                    composerState = composerState,
                    glassBg = glassBg,
                    glassStroke = glassStroke,
                    busy = busy,
                    pendingAttachment = pendingAttachment,
                    pendingThumbnail = pendingThumbnail,
                    onPickImage = onPickImage,
                    onPickFile = onPickFile,
                    onClearAttachment = onClearAttachment,
                    onSend = onSend
                )
            }
        }
    }

    if (showHistory) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showHistory = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = cs.surface
        ) {
            AssistantHistorySheetContent(
                archive = archive,
                zone = zone,
                onNewChat = {
                    showHistory = false
                    composerState.clear()
                    onNewChat()
                },
                onOpenConversation = { conv ->
                    showHistory = false
                    onOpenConversation(conv)
                },
                onDeleteConversation = onDeleteConversation,
                onRestoreRevision = { rev ->
                    showHistory = false
                    onRestoreRevision(rev)
                }
            )
        }
    }
}

@Composable
private fun AssistantComposerBar(
    composerState: AssistantComposerState,
    glassBg: Color,
    glassStroke: Color,
    busy: Boolean,
    pendingAttachment: AssistantClient.Attachment?,
    pendingThumbnail: Bitmap?,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onClearAttachment: () -> Unit,
    onSend: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    AssistantRecompositionProbe.onComposerComposed?.invoke()
    val inputText = composerState.text

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = glassBg,
        border = BorderStroke(0.95.dp, glassStroke),
        shadowElevation = if (ext.isDark) 4.dp else 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 6.dp, bottom = 14.dp)
    ) {
        Column(
            modifier = Modifier.padding(
                start = 16.dp,
                end = 12.dp,
                top = 13.dp,
                bottom = 10.dp
            )
        ) {
            if (pendingAttachment != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surfaceContainerLow)
                        .border(0.75.dp, cs.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pendingThumbnail != null) {
                        Image(
                            bitmap = pendingThumbnail.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                        )
                    } else {
                        Icon(
                            painterResource(R.drawable.ic_document),
                            null,
                            tint = cs.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val lbl = if (pendingAttachment.base64Image() != null) {
                        "已附截图 · ${pendingAttachment.name()}"
                    } else pendingAttachment.name()
                    Text(
                        text = lbl,
                        fontSize = 12.5.sp,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onClearAttachment,
                        modifier = Modifier.defaultMinSize(
                            minWidth = MinTouchTargetSize,
                            minHeight = MinTouchTargetSize
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "移除",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                if (inputText.isEmpty()) {
                    Text(
                        text = "说说你的安排...",
                        fontSize = 15.5.sp,
                        color = cs.onSurfaceVariant.copy(alpha = 0.62f)
                    )
                }
                BasicTextField(
                    value = inputText,
                    onValueChange = { composerState.text = it },
                    textStyle = TextStyle(color = cs.onSurface, fontSize = 15.5.sp, lineHeight = 22.sp),
                    cursorBrush = SolidColor(cs.primary),
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ComposerChip(
                    iconRes = R.drawable.ic_photo,
                    label = "截图",
                    enabled = !busy,
                    onClick = onPickImage
                )
                Spacer(Modifier.width(12.dp))
                ComposerChip(
                    iconRes = R.drawable.ic_document,
                    label = "文件",
                    enabled = !busy,
                    onClick = onPickFile
                )
                Spacer(Modifier.weight(1f))

                val canSend = !busy && (inputText.isNotBlank() || pendingAttachment != null)
                TouchTargetBox(
                    onClick = {
                        val toSend = inputText.trim()
                        composerState.clear()
                        onSend(toSend)
                    },
                    enabled = canSend,
                    pressedScale = 0.88f,
                    role = Role.Button,
                    description = "发送",
                    modifier = Modifier.alpha(if (canSend) 1f else if (ext.isDark) 0.34f else 0.24f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(cs.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_up),
                            contentDescription = null,
                            tint = cs.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantEmptyStage(
    glassBg: Color,
    glassStroke: Color,
    onPickSuggestion: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Pure, frameless YIClass AI mark sitting directly over the soft aurora backdrop
        Icon(
            painter = painterResource(R.drawable.ic_book),
            contentDescription = "YIClass AI",
            tint = cs.primary,
            modifier = Modifier.size(58.dp)
        )

        Spacer(Modifier.height(22.dp))
        Text(
            text = "我们应该安排什么？",
            fontSize = 23.sp,
            fontWeight = FontWeight.ExtraBold,
            color = cs.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "自然语言查课调课，或附带课表截图 / PDF 智能整理",
            fontSize = 13.sp,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(26.dp))

        val prompts = listOf(
            Triple(R.drawable.ic_today, "查看明日课程", "明天有什么课？帮我按时间列出来"),
            Triple(R.drawable.ic_event_available, "检查时间冲突", "帮我检查本周课表有没有时间冲突"),
            Triple(R.drawable.ic_edit_calendar, "快速添加自习", "帮我在周五晚上 19:00-21:00 加一节自习日程"),
            Triple(R.drawable.ic_photo, "识别课表截图", "__PICK_IMAGE__")
        )
        for (r in 0 until 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (c in 0 until 2) {
                    val (iconRes, label, prompt) = prompts[r * 2 + c]
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = glassBg,
                        border = BorderStroke(0.9.dp, glassStroke),
                        shadowElevation = if (ext.isDark) 1.dp else 2.dp,
                        modifier = Modifier
                            .weight(1f)
                            .springClickable(pressedScale = 0.95f) { onPickSuggestion(prompt) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painterResource(iconRes),
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(
    msg: AssistantHistoryStore.Message,
    glassBg: Color,
    glassStroke: Color,
    showUndo: Boolean,
    onUndo: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ext = LocalYIColors.current
    AssistantRecompositionProbe.onMessageBubbleComposed?.invoke()
    val isUser = msg.role == "user"

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        val bubbleShape = if (isUser) {
            RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)
        } else {
            RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
        }
        val bg = if (isUser) {
            if (ext.isDark) cs.primaryContainer else cs.primary
        } else glassBg
        val fg = if (isUser) {
            if (ext.isDark) cs.onPrimaryContainer else cs.onPrimary
        } else cs.onSurface

        Surface(
            shape = bubbleShape,
            color = bg,
            border = if (isUser) null else BorderStroke(0.9.dp, glassStroke),
            shadowElevation = if (isUser) 2.dp else 1.dp,
            modifier = Modifier.padding(
                start = if (isUser) 44.dp else 0.dp,
                end = if (isUser) 0.dp else 22.dp
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                if (!msg.attachmentLabel.isNullOrEmpty()) {
                    Text(
                        text = msg.attachmentLabel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isUser) fg.copy(alpha = 0.85f) else cs.primary
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = msg.content,
                    fontSize = 14.5.sp,
                    lineHeight = 21.sp,
                    color = fg
                )

                if (!isUser && !msg.summaryLines.isNullOrEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(cs.surfaceContainerLow)
                            .border(0.75.dp, ext.gridHairline, RoundedCornerShape(14.dp))
                            .padding(horizontal = 11.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "已应用课表变更",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary
                        )
                        Spacer(Modifier.height(4.dp))
                        msg.summaryLines.forEach { line ->
                            Text(
                                text = "• $line",
                                fontSize = 12.5.sp,
                                color = cs.onSurface,
                                modifier = Modifier.padding(vertical = 1.5.dp)
                            )
                        }
                    }

                    if (!msg.conflicts.isNullOrEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        val suffix = if (msg.conflicts.size >= com.ddyec.yiclass.core.Schedule.MAX_CONFLICTS) {
                            "\n… 冲突较多，仅显示前 ${com.ddyec.yiclass.core.Schedule.MAX_CONFLICTS} 条"
                        } else {
                            ""
                        }
                        Text(
                            text = "时间冲突：\n" + msg.conflicts.joinToString("\n") + suffix,
                            fontSize = 12.5.sp,
                            color = cs.onErrorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(cs.errorContainer)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }

                    if (showUndo) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = CircleShape,
                            color = cs.surfaceContainerLow,
                            border = BorderStroke(0.85.dp, cs.outlineVariant),
                            modifier = Modifier.springClickable(pressedScale = 0.94f, onClick = onUndo)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_restore),
                                    null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "撤销本次修改",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerChip(
    iconRes: Int,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    TouchTargetBox(
        onClick = onClick,
        enabled = enabled,
        pressedScale = 0.94f,
        role = Role.Button
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = cs.primary
            )
        }
    }
}

@Composable
private fun AssistantHistorySheetContent(
    archive: AssistantHistoryStore.Archive,
    zone: ZoneId,
    onNewChat: () -> Unit,
    onOpenConversation: (AssistantHistoryStore.Conversation) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onRestoreRevision: (AssistantHistoryStore.Revision) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var confirmRev by remember { mutableStateOf<AssistantHistoryStore.Revision?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp)
            .padding(bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "历史记录",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                modifier = Modifier.weight(1f)
            )
            CompactPillButton("新对话", primary = false, onClick = onNewChat)
        }
        Spacer(Modifier.height(12.dp))

        Text("对话记录", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        if (archive.conversations.isEmpty()) {
            Text("暂无历史对话", fontSize = 13.5.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
        } else {
            SettingsGroupCard {
                archive.conversations.forEachIndexed { idx, c ->
                    val time = Instant.ofEpochMilli(c.updatedAt).atZone(zone).format(HISTORY_FMT)
                    CleanSettingRow(
                        iconRes = R.drawable.ic_book,
                        title = if (c.title.isNullOrEmpty()) "新对话" else c.title,
                        subtitle = time,
                        showDivider = idx < archive.conversations.lastIndex,
                        onClick = { onOpenConversation(c) }
                    ) {
                        IconButton(onClick = { onDeleteConversation(c.id) }) {
                            Icon(
                                painterResource(R.drawable.ic_delete),
                                "删除对话",
                                tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text("课表恢复点", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        if (archive.revisions.isEmpty()) {
            Text("暂无恢复记录", fontSize = 13.5.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
        } else {
            SettingsGroupCard {
                archive.revisions.forEachIndexed { idx, rev ->
                    val sub = Instant.ofEpochMilli(rev.createdAt).atZone(zone).format(HISTORY_FMT) +
                        " · ${rev.items.size} 项安排"
                    CleanSettingRow(
                        iconRes = R.drawable.ic_restore,
                        title = "${rev.title} · 更改前",
                        subtitle = sub,
                        showDivider = idx < archive.revisions.lastIndex,
                        onClick = { confirmRev = rev }
                    ) {
                        Text(
                            text = "恢复",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary
                        )
                    }
                }
            }
        }
    }

    confirmRev?.let { rev ->
        AlertDialog(
            onDismissRequest = { confirmRev = null },
            title = { Text("恢复课表？") },
            text = { Text("将恢复到此操作前的 ${rev.items.size} 项安排。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRev = null
                    onRestoreRevision(rev)
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { confirmRev = null }) { Text("取消") } }
        )
    }
}
