package com.ddyec.yiclass.ui

import android.Manifest
import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings as AndroidSettings
import android.util.Base64
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationManagerCompat
import com.ddyec.yiclass.YIApplication
import com.ddyec.yiclass.ai.AssistantClient
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.PdfTableParser
import com.ddyec.yiclass.core.Plan
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.core.SpreadsheetExtractor
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.data.Backup
import com.ddyec.yiclass.data.SecretStore
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.importer.PdfImporter
import com.ddyec.yiclass.reminder.Reminders
import com.ddyec.yiclass.ui.agenda.AgendaScreen
import com.ddyec.yiclass.ui.assistant.AssistantOverlay
import com.ddyec.yiclass.ui.components.AmbientCanvas
import com.ddyec.yiclass.ui.components.FloatingGlassDock
import com.ddyec.yiclass.ui.components.liveStatus
import com.ddyec.yiclass.ui.schedule.ScheduleScreen
import com.ddyec.yiclass.ui.settings.SettingsScreen
import com.ddyec.yiclass.ui.sheets.*
import com.ddyec.yiclass.ui.theme.YIClassTheme
import com.ddyec.yiclass.widget.AgendaLargeWidget
import com.ddyec.yiclass.widget.AgendaMediumWidget
import com.ddyec.yiclass.widget.AgendaWidget
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer

sealed interface ActiveSheet {
    data object None : ActiveSheet
    data object Tools : ActiveSheet
    data object WeekPicker : ActiveSheet
    data object RenameTable : ActiveSheet
    data object TermPicker : ActiveSheet
    data object SlotsEditor : ActiveSheet
    data object Timezone : ActiveSheet
    data object AiConfig : ActiveSheet
    data object WidgetPin : ActiveSheet
    data object PermissionGuide : ActiveSheet
    data class CourseDetail(val item: Item, val date: LocalDate?) : ActiveSheet
    data class Editor(val original: Item?, val occurrence: LocalDate?, val isEvent: Boolean) : ActiveSheet
    data class PdfReview(val uri: Uri, val result: PdfTableParser.Result, val fresh: List<Item>) : ActiveSheet
    data class PdfReader(val uri: Uri) : ActiveSheet
}

data class ReviewPrompt(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit = {},
    val exportItems: List<Item>? = null
)

class MainActivity : AppCompatActivity() {
    internal val worker = Executors.newSingleThreadExecutor()
    internal val aiExecutor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "yiclass-ai").apply { isDaemon = true }
    }
    internal val storageExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "yiclass-storage").apply { isDaemon = true }
    }
    internal lateinit var historyExecutor: ScheduledExecutorService
    internal lateinit var historyFlushExecutor: ScheduledExecutorService
    internal lateinit var reminderExecutor: ScheduledExecutorService
    internal var assistantClientFactory: () -> AssistantClient = { AssistantClient() }
    private val defaultPdfReader: (android.content.Context, Uri) -> PdfTableParser.Result = { ctx, uri ->
        PdfImporter().read(ctx, uri)
    }
    internal var pdfReader: (android.content.Context, Uri) -> PdfTableParser.Result = defaultPdfReader
    internal var pdfPageRenderer: (android.content.Context, ByteArray) -> List<AssistantClient.ChatImage> = { ctx, data ->
        PdfImporter().renderPagesToImages(ctx, data)
    }
    internal var pdfBase64Encoder: (ByteArray) -> String = { data ->
        Base64.encodeToString(data, Base64.NO_WRAP)
    }

    internal class PreloadedPdfPayload(
        val bytes: ByteArray,
        val fallbackText: String
    )
    internal lateinit var store: Store
    internal lateinit var settings: Settings
    internal lateinit var historyStore: AssistantHistoryStore

    private data class StorageState(
        val snapshot: Store.Snapshot,
        val tableTitle: String,
        val termMonday: LocalDate,
        val zone: ZoneId,
        val starts: IntArray,
        val ends: IntArray,
        val themeMode: Int,
        val dynamicColor: Boolean,
        val accentPreset: Int,
        val model: String,
        val thinking: Boolean,
        val fallbackToAi: Boolean,
        val preferRawFile: Boolean,
        val widgetDebugTomorrow: Boolean,
        val liveCard: Boolean,
        val notificationsEnabled: Boolean,
        val exactAlarmEnabled: Boolean
    )

    internal var snapshot: Store.Snapshot = Store.Snapshot(0, emptyList())
    private var initialSyncPending = false
    private var cachedSnapshot: Store.Snapshot? = null
    private var hasLoadedArchive = false
    private var cachedArchiveStamp: Long = Long.MIN_VALUE

    // Reactive Compose UI state (accessible to Robolectric visual QA tests)
    internal var pageState by mutableIntStateOf(0)
    internal var modeState by mutableIntStateOf(0)
    internal var selectedDateState by mutableStateOf(LocalDate.now())
    internal var mondayState by mutableStateOf(LocalDate.now().with(DayOfWeek.MONDAY))
    internal var eveningState by mutableStateOf<Boolean?>(null)
    internal var itemsState by mutableStateOf<List<Item>>(emptyList())
    internal var tableTitleState by mutableStateOf("青大")
    internal var termMondayState by mutableStateOf(LocalDate.now().with(DayOfWeek.MONDAY))
    internal var zoneState by mutableStateOf(ZoneId.of("Asia/Shanghai"))
    internal var startsState by mutableStateOf(Schedule.STARTS.clone())
    internal var endsState by mutableStateOf(Schedule.ENDS.clone())
    internal var themeModeState by mutableIntStateOf(-1)
    internal var dynamicColorState by mutableStateOf(false)
    internal var accentPresetState by mutableIntStateOf(0)
    internal var modelState by mutableStateOf("deepseek-flash")
    internal var thinkingState by mutableStateOf(false)
    internal var fallbackToAiState by mutableStateOf(true)
    internal var preferRawFileState by mutableStateOf(false)
    internal var widgetDebugTomorrowState by mutableStateOf(false)
    internal var liveCardState by mutableStateOf(false)
    internal var notificationsEnabledState by mutableStateOf(true)
    internal var exactAlarmEnabledState by mutableStateOf(true)
    internal var activeSheetState by mutableStateOf<ActiveSheet>(ActiveSheet.None)
    internal var showAssistantState by mutableStateOf(false)
    internal val dockCompactState = mutableStateOf(false)
    internal var onActiveScreenComposed: (() -> Unit)? = null

    // Dialog / Snackbar state
    internal var loadingMessageState by mutableStateOf<String?>(null)
    internal var errorMessageState by mutableStateOf<String?>(null)
    internal var reviewPromptState by mutableStateOf<ReviewPrompt?>(null)
    private var snackbarMessageState by mutableStateOf<String?>(null)

    // AI Assistant reactive state
    internal var conversationState by mutableStateOf(AssistantHistoryStore.Conversation())
    private var conversationMutationVersion: Long = 0L
    private var lastPersistedConversationRef: AssistantHistoryStore.Conversation? = null
    private var lastPersistedConversationVersion: Long = -1L
    private var messagesVersion by mutableIntStateOf(0)
    internal var assistantBusyState by mutableStateOf(false)
    @Volatile
    private var activeRequestId = ""
    private val activeAiClient = AtomicReference<AssistantClient?>(null)
    private val activeAiFuture = AtomicReference<Future<*>?>(null)
    internal var pendingAttachmentState by mutableStateOf<AssistantClient.Attachment?>(null)
    private var pendingThumbState by mutableStateOf<Bitmap?>(null)
    internal var lastUndoSnapshot: List<Item>? = null
    internal var lastUndoMsgIdxState by mutableIntStateOf(-1)
    internal var archiveState by mutableStateOf(AssistantHistoryStore.ArchiveSummary())
    private var conversationLoadSeq: Long = 0L
    private var lastTypedPrompt = ""
    private var restoredDraftState by mutableStateOf<String?>(null)
    private var pendingPlanExportItems: List<Item>? = null

    private val pdfPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPdf(uri)
    }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restoreBackup(uri)
    }
    private val pdfViewer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) activeSheetState = ActiveSheet.PdfReader(uri)
    }
    private val backupWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportBackup(uri)
    }
    private val planJsonExporter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val itemsToExport = pendingPlanExportItems
        pendingPlanExportItems = null
        if (uri != null && itemsToExport != null) {
            exportPlanItemsJson(uri, itemsToExport)
        }
    }
    private val assistantImagePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleAssistantImage(uri)
    }
    private val assistantFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleAssistantFile(uri)
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshAll()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        store = Store(this)
        historyExecutor = YIApplication.historyExecutor(this)
        historyFlushExecutor = YIApplication.historyFlushExecutor(this)
        reminderExecutor = YIApplication.reminderExecutor(this)
        historyStore = AssistantHistoryStore(this, historyFlushExecutor)

        val today = LocalDate.now(settings.zone())
        val intentDate = runCatching { intent?.getStringExtra("date") }.getOrNull()
        var initSelected = parseBoundedDate(intentDate, today)
        if (savedInstanceState != null) {
            initSelected = parseBoundedDate(
                runCatching { savedInstanceState.getString("selected") }.getOrNull(),
                initSelected
            )
            modeState = savedInstanceState.getInt("mode")
            pageState = savedInstanceState.getInt("page")
            if (savedInstanceState.containsKey("evening")) {
                eveningState = savedInstanceState.getBoolean("evening")
            }
        }
        selectedDateState = initSelected
        val defaultMonday = initSelected.with(DayOfWeek.MONDAY)
        mondayState = if (savedInstanceState != null) {
            parseBoundedDate(
                runCatching { savedInstanceState.getString("monday") }.getOrNull(),
                defaultMonday
            )
        } else {
            defaultMonday
        }

        initialSyncPending = true
        refreshAll()

        setContent {
            YIClassTheme(
                themeMode = themeModeState,
                dynamicColor = dynamicColorState,
                accentPresetId = accentPresetState
            ) {
                YIClassAppRoot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::store.isInitialized) return
        if (initialSyncPending) {
            initialSyncPending = false
            return
        }
        refreshAll()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("selected", selectedDateState.toString())
        outState.putString("monday", mondayState.toString())
        outState.putInt("mode", modeState)
        outState.putInt("page", pageState)
        eveningState?.let { outState.putBoolean("evening", it) }
    }

    override fun onStop() {
        super.onStop()
        flushHistoryAsync()
    }

    override fun onDestroy() {
        cancelAssistantRequest()
        aiExecutor.shutdownNow()
        worker.shutdown()
        if (::store.isInitialized) {
            val db = store
            try {
                storageExecutor.execute { db.close() }
            } catch (_: RejectedExecutionException) {
                db.close()
            }
        }
        storageExecutor.shutdown()
        flushHistoryAsync()
        super.onDestroy()
    }

    private fun submitAiTask(task: () -> Unit): Future<*>? {
        if (aiExecutor.isShutdown) return null
        return try {
            aiExecutor.submit(task)
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    private fun cancelAiHandle(client: AssistantClient?, future: Future<*>?) {
        future?.cancel(true)
        if (client != null) {
            Thread({ runCatching { client.cancel() } }, "yiclass-ai-cancel").apply {
                isDaemon = true
            }.start()
        }
    }

    private fun runOnStorage(task: () -> Unit) {
        if (storageExecutor.isShutdown) return
        try {
            storageExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun runOnHistory(task: () -> Unit) {
        if (!::historyExecutor.isInitialized || historyExecutor.isShutdown) return
        try {
            historyExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
        }
    }

    internal fun flushHistoryAsync() {
        if (!::historyStore.isInitialized || !::historyFlushExecutor.isInitialized) return
        val storeRef = historyStore
        val flushExec = historyFlushExecutor
        runOnHistory {
            if (flushExec.isShutdown) return@runOnHistory
            try {
                flushExec.execute { storeRef.flush() }
            } catch (_: RejectedExecutionException) {
            }
        }
    }

    internal fun refreshHistoryArchive() {
        runOnHistory {
            val stamp = historyStore.stamp()
            if (hasLoadedArchive && stamp == cachedArchiveStamp) {
                return@runOnHistory
            }
            val loaded = historyStore.loadSummary()
            cachedArchiveStamp = historyStore.stamp()
            hasLoadedArchive = true
            postToUi { archiveState = loaded }
        }
    }

    private fun recordRevisionAsync(title: String, beforeItems: List<Item>) {
        runOnHistory {
            val updated = historyStore.recordRevisionSummary(title, beforeItems)
            cachedArchiveStamp = historyStore.stamp()
            hasLoadedArchive = true
            postToUi { archiveState = updated }
        }
    }

    private fun runOnWorker(task: () -> Unit) {
        if (worker.isShutdown) return
        try {
            worker.execute(task)
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun postToUi(block: () -> Unit) {
        runOnUiThread {
            if (!isDestroyed) block()
        }
    }

    private fun currentSnapshotOnStorage(): Store.Snapshot {
        val prev = cachedSnapshot
        if (prev != null && store.revision() == prev.revision()) {
            return prev
        }
        return store.snapshot().also { cachedSnapshot = it }
    }

    private fun readStorageState(knownSnapshot: Store.Snapshot? = null): StorageState {
        val snap = knownSnapshot ?: currentSnapshotOnStorage()
        cachedSnapshot = snap
        return StorageState(
            snapshot = snap,
            tableTitle = settings.get("title", "青大"),
            termMonday = settings.term(),
            zone = settings.zone(),
            starts = settings.starts(),
            ends = settings.ends(),
            themeMode = settings.theme(),
            dynamicColor = settings.dynamicColor(),
            accentPreset = settings.accentPreset(),
            model = settings.model(),
            thinking = settings.thinking(),
            fallbackToAi = settings.fallbackToAi(),
            preferRawFile = settings.preferRawFile(),
            widgetDebugTomorrow = settings.widgetDebugTomorrow(),
            liveCard = settings.liveNotificationCard(),
            notificationsEnabled = NotificationManagerCompat.from(applicationContext).areNotificationsEnabled(),
            exactAlarmEnabled = Build.VERSION.SDK_INT < 31 ||
                applicationContext.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        )
    }

    private fun applyStorageState(state: StorageState) {
        snapshot = state.snapshot
        itemsState = state.snapshot.items()
        tableTitleState = state.tableTitle
        termMondayState = state.termMonday
        zoneState = state.zone
        startsState = state.starts
        endsState = state.ends
        themeModeState = state.themeMode
        dynamicColorState = state.dynamicColor
        accentPresetState = state.accentPreset
        modelState = state.model
        thinkingState = state.thinking
        fallbackToAiState = state.fallbackToAi
        preferRawFileState = state.preferRawFile
        widgetDebugTomorrowState = state.widgetDebugTomorrow
        liveCardState = state.liveCard
        notificationsEnabledState = state.notificationsEnabled
        exactAlarmEnabledState = state.exactAlarmEnabled
    }

    private fun scheduleReminderSync(
        snapshot: Store.Snapshot,
        onSuccess: (() -> Unit)? = null
    ) {
        if (!::reminderExecutor.isInitialized || reminderExecutor.isShutdown) return
        Reminders.enqueueRefresh(
            applicationContext,
            reminderExecutor,
            snapshot.revision(),
            snapshot.items(),
            onSuccess?.let { Runnable { it() } },
            Consumer { e -> postToUi { showToast("提醒更新失败：${e.message}") } }
        )
    }

    internal fun syncFromStorage() {
        runOnStorage {
            val state = readStorageState()
            postToUi { applyStorageState(state) }
        }
    }

    internal fun refreshAll() {
        runOnStorage {
            val state = readStorageState()
            postToUi { applyStorageState(state) }
            scheduleReminderSync(state.snapshot)
        }
    }

    internal fun showToast(msg: String) {
        snackbarMessageState = msg
    }

    private fun finishTargetedWrite(
        newRevision: Long,
        nextItems: List<Item>,
        toastMessage: String = "已保存",
        onSuccess: (() -> Unit)? = null
    ) {
        val updated = Store.Snapshot(newRevision, ArrayList(nextItems))
        val state = readStorageState(updated)
        postToUi {
            applyStorageState(state)
            onSuccess?.invoke()
            showToast(toastMessage)
        }
        scheduleReminderSync(state.snapshot)
    }

    internal fun toggleItemDone(targetId: String) {
        runOnStorage {
            try {
                val base = currentSnapshotOnStorage()
                val updatedItem = store.toggleDone(base.revision(), targetId) ?: return@runOnStorage
                val next = base.items().map { if (it.id == targetId) updatedItem else it }
                finishTargetedWrite(base.revision() + 1, next)
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "保存失败，请重试" }
            }
        }
    }

    internal fun deleteOccurrence(targetId: String, d: LocalDate?) {
        runOnStorage {
            try {
                val base = currentSnapshotOnStorage()
                val existing = if (d != null) base.items().firstOrNull { it.id == targetId } else null
                val modified = existing?.copy()?.apply { excludedDates.add(d.toString()) }
                val next = if (modified != null) {
                    base.items().map { if (it.id == targetId) modified else it }
                } else {
                    ArrayList(base.items())
                }
                openReview("确认删除", base, next, "仅跳过 $d 的本次课程。", settings.term()) {
                    if (modified != null) {
                        val persisted = store.upsert(base.revision(), modified)
                        val persistedNext = base.items().map { if (it.id == targetId) persisted else it }
                        finishTargetedWrite(base.revision() + 1, persistedNext)
                    } else {
                        store.applyChanges(base.revision(), emptyList(), emptyList())
                        finishTargetedWrite(base.revision() + 1, base.items())
                    }
                }
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "保存失败，请重试" }
            }
        }
    }

    internal fun deleteSeries(targetId: String) {
        runOnStorage {
            try {
                val base = currentSnapshotOnStorage()
                val next = base.items().filter { it.id != targetId }
                openReview("确认删除", base, next, "删除后可通过已有的 JSON 备份恢复。", settings.term()) {
                    store.delete(base.revision(), targetId)
                    finishTargetedWrite(base.revision() + 1, next)
                }
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "保存失败，请重试" }
            }
        }
    }

    internal fun saveEditorDraft(originalId: String?, occurrence: LocalDate?, draft: Item) {
        val draftCopy = draft.copy()
        runOnStorage {
            try {
                val base = currentSnapshotOnStorage()
                val detail = draftCopy.title + "\n" +
                    (if (draftCopy.date.isEmpty()) "${com.ddyec.yiclass.ui.components.YIFormat.dayName(draftCopy.day)} · ${draftCopy.weeks}" else draftCopy.date) +
                    "\n${Schedule.time(draftCopy.start)}–${Schedule.time(draftCopy.end)}"
                if (originalId != null && occurrence != null) {
                    val existing = base.items().firstOrNull { it.id == originalId }
                    val modifiedOriginal = existing?.copy()?.apply { excludedDates.add(occurrence.toString()) }
                    val newItem = draftCopy.copy().apply {
                        id = UUID.randomUUID().toString()
                        excludedDates = HashSet()
                    }
                    val upserts = if (modifiedOriginal != null) listOf(modifiedOriginal, newItem) else listOf(newItem)
                    val next = ArrayList<Item>(base.items().size + 1)
                    for (item in base.items()) {
                        next.add(if (modifiedOriginal != null && item.id == originalId) modifiedOriginal else item)
                    }
                    next.add(newItem)
                    openReview("保存前检查", base, next, detail, settings.term()) {
                        val persisted = store.applyChanges(base.revision(), upserts, emptyList())
                        val persistedById = persisted.associateBy { it.id }
                        val persistedNext = ArrayList<Item>(base.items().size + 1)
                        for (item in base.items()) {
                            persistedNext.add(
                                if (modifiedOriginal != null && item.id == originalId) {
                                    persistedById[originalId] ?: item
                                } else {
                                    item
                                }
                            )
                        }
                        persistedNext.add(persistedById[newItem.id] ?: newItem)
                        finishTargetedWrite(base.revision() + 1, persistedNext) {
                            activeSheetState = ActiveSheet.None
                        }
                    }
                } else if (originalId != null) {
                    val sameId = draftCopy.id == originalId
                    val next = ArrayList<Item>(base.items().size + 1)
                    var replaced = false
                    for (item in base.items()) {
                        if (item.id == originalId) {
                            if (sameId) {
                                next.add(draftCopy)
                                replaced = true
                            }
                        } else {
                            next.add(item)
                        }
                    }
                    if (!replaced) next.add(draftCopy)
                    openReview("保存前检查", base, next, detail, settings.term()) {
                        val persisted = if (sameId) {
                            store.upsert(base.revision(), draftCopy)
                        } else {
                            store.applyChanges(base.revision(), listOf(draftCopy), listOf(originalId)).first()
                        }
                        val persistedNext = ArrayList<Item>(base.items().size + 1)
                        var replacedPersisted = false
                        for (item in base.items()) {
                            if (item.id == originalId) {
                                if (sameId) {
                                    persistedNext.add(persisted)
                                    replacedPersisted = true
                                }
                            } else {
                                persistedNext.add(item)
                            }
                        }
                        if (!replacedPersisted) persistedNext.add(persisted)
                        finishTargetedWrite(base.revision() + 1, persistedNext) {
                            activeSheetState = ActiveSheet.None
                        }
                    }
                } else {
                    val next = ArrayList<Item>(base.items().size + 1).apply {
                        addAll(base.items())
                        add(draftCopy)
                    }
                    openReview("保存前检查", base, next, detail, settings.term()) {
                        val persisted = store.upsert(base.revision(), draftCopy)
                        val persistedNext = ArrayList<Item>(base.items().size + 1).apply {
                            addAll(base.items())
                            add(persisted)
                        }
                        finishTargetedWrite(base.revision() + 1, persistedNext) {
                            activeSheetState = ActiveSheet.None
                        }
                    }
                }
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "保存失败，请重试" }
            }
        }
    }

    internal fun confirmPdfImport(firstMonday: LocalDate, chosen: List<Item>) {
        val chosenCopies = chosen.map { it.copy() }
        runOnStorage {
            try {
                val base = currentSnapshotOnStorage()
                val next = ArrayList(base.items()).apply { addAll(chosenCopies) }
                val detail = "学期首周：$firstMonday\n共导入 ${chosenCopies.size} 条安排。"
                openReview("导入 ${chosenCopies.size} 条安排？", base, next, detail, firstMonday) {
                    val persisted = store.applyChanges(base.revision(), chosenCopies, emptyList())
                    settings.put("term", firstMonday.toString())
                    val persistedById = persisted.associateBy { it.id }
                    val persistedNext = ArrayList<Item>(base.items().size + persisted.size)
                    val seen = HashSet<String>()
                    for (existing in base.items()) {
                        val updated = persistedById[existing.id]
                        if (updated != null) {
                            persistedNext.add(updated)
                            seen.add(existing.id)
                        } else {
                            persistedNext.add(existing)
                        }
                    }
                    for (item in persisted) {
                        if (seen.add(item.id)) {
                            persistedNext.add(item)
                        }
                    }
                    finishTargetedWrite(base.revision() + 1, persistedNext, "课表已导入") {
                        activeSheetState = ActiveSheet.None
                    }
                }
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "保存失败，请重试" }
            }
        }
    }

    internal fun openReview(
        title: String,
        base: Store.Snapshot,
        next: List<Item>,
        detail: String,
        term: LocalDate,
        onCancel: () -> Unit = {},
        allowJsonExport: Boolean = false,
        onApplyOnStorage: () -> Unit
    ) {
        val computeAndShow = {
            val conflicts = Schedule.conflicts(next, term)
            val body = detail + if (conflicts.isEmpty()) {
                "\n\n未检测到时间冲突。"
            } else {
                val suffix = if (conflicts.size >= Schedule.MAX_CONFLICTS) {
                    "\n… 冲突较多，仅显示前 ${Schedule.MAX_CONFLICTS} 条"
                } else {
                    ""
                }
                "\n\n发现时间冲突：\n" + conflicts.joinToString("\n") + suffix
            }
            val exportCopy = if (allowJsonExport) next.map { it.copy() } else null
            postToUi {
                reviewPromptState = ReviewPrompt(
                    title = title,
                    message = body,
                    confirmLabel = if (conflicts.isEmpty()) "确认保存" else "仍然保存",
                    exportItems = exportCopy,
                    onConfirm = {
                        runOnStorage {
                            try {
                                if (store.revision() != base.revision()) {
                                    postToUi { errorMessageState = "课表已变化，请重新预览" }
                                } else {
                                    onApplyOnStorage()
                                }
                            } catch (e: Exception) {
                                postToUi { errorMessageState = e.message ?: "保存失败，请重试" }
                            }
                        }
                    },
                    onDismiss = onCancel
                )
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runOnWorker(computeAndShow)
        } else {
            computeAndShow()
        }
    }

    private fun modelTierLabel(model: String): String =
        if (model == "deepseek-v4-pro") "V4 Pro" else "V4.1 Flash"

    @Composable
    private fun YIClassAppRoot() {
        val snackbarHostState = remember { SnackbarHostState() }
        val pendingEvents = remember(itemsState) {
            itemsState.count { it.type == "EVENT" && !it.done }
        }

        LaunchedEffect(pageState, modeState) {
            dockCompactState.value = false
        }

        val dockScrollConnection = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (available.y < -8f && !dockCompactState.value) {
                        dockCompactState.value = true
                    } else if (available.y > 8f && dockCompactState.value) {
                        dockCompactState.value = false
                    }
                    return Offset.Zero
                }
            }
        }

        LaunchedEffect(snackbarMessageState) {
            val msg = snackbarMessageState ?: return@LaunchedEffect
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            snackbarMessageState = null
        }

        AmbientCanvas {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(dockScrollConnection)
            ) {
                AnimatedContent(
                    targetState = pageState,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "mainPage",
                    modifier = Modifier.fillMaxSize()
                ) { p ->
                        onActiveScreenComposed?.invoke()
                        when (p) {
                            0 -> ScheduleScreen(
                                tableTitle = tableTitleState,
                                items = itemsState,
                                termMonday = termMondayState,
                                zone = zoneState,
                                starts = startsState,
                                ends = endsState,
                                mode = modeState,
                                selectedDate = selectedDateState,
                                monday = mondayState,
                                eveningOverride = eveningState,
                                onModeChange = { modeState = it },
                                onSelectDate = { d ->
                                    selectedDateState = d
                                    mondayState = d.with(DayOfWeek.MONDAY)
                                    eveningState = null
                                },
                                onShiftWeek = { n ->
                                    mondayState = mondayState.plusWeeks(n.toLong())
                                    selectedDateState = selectedDateState.plusWeeks(n.toLong())
                                    eveningState = null
                                },
                                onMoveDay = { n ->
                                    selectedDateState = selectedDateState.plusDays(n.toLong())
                                    mondayState = selectedDateState.with(DayOfWeek.MONDAY)
                                },
                                onJumpToday = {
                                    val now = LocalDate.now(zoneState)
                                    selectedDateState = now
                                    mondayState = now.with(DayOfWeek.MONDAY)
                                    eveningState = null
                                },
                                onToggleEvening = { eveningState = it },
                                onOpenTools = { activeSheetState = ActiveSheet.Tools },
                                onOpenWeekPicker = { activeSheetState = ActiveSheet.WeekPicker },
                                onAddCourse = { activeSheetState = ActiveSheet.Editor(null, null, false) },
                                onAddEventForDay = { d -> activeSheetState = ActiveSheet.Editor(null, d, true) },
                                onOpenDetail = { item, date ->
                                    activeSheetState = ActiveSheet.CourseDetail(item, date)
                                }
                            )

                            1 -> AgendaScreen(
                                items = itemsState,
                                zone = zoneState,
                                notificationsEnabled = notificationsEnabledState,
                                exactAlarmEnabled = exactAlarmEnabledState,
                                onRequestPermission = {
                                    if (!notificationsEnabledState && Build.VERSION.SDK_INT >= 33) {
                                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        requestExactAlarmPermission()
                                    }
                                },
                                onAddEvent = {
                                    activeSheetState = ActiveSheet.Editor(null, LocalDate.now(zoneState), true)
                                },
                                onToggleDone = { item ->
                                    toggleItemDone(item.id)
                                },
                                onOpenDetail = { item ->
                                    activeSheetState = ActiveSheet.CourseDetail(item, null)
                                }
                            )

                            else -> SettingsScreen(
                                tableTitle = tableTitleState,
                                items = itemsState,
                                termMonday = termMondayState,
                                zone = zoneState,
                                themeMode = themeModeState,
                                dynamicColor = dynamicColorState,
                                accentPreset = accentPresetState,
                                modelTierLabel = modelTierLabel(modelState),
                                notificationsEnabled = notificationsEnabledState,
                                exactAlarmEnabled = exactAlarmEnabledState,
                                widgetDebugTomorrow = widgetDebugTomorrowState,
                                liveNotificationCard = liveCardState,
                                onRenameTable = { activeSheetState = ActiveSheet.RenameTable },
                                onEditTerm = { activeSheetState = ActiveSheet.TermPicker },
                                onEditSlots = { activeSheetState = ActiveSheet.SlotsEditor },
                                onEditZone = { activeSheetState = ActiveSheet.Timezone },
                                onChangeThemeMode = { value ->
                                    settings.put("theme", value.toString())
                                    themeModeState = value
                                    AppCompatDelegate.setDefaultNightMode(value)
                                },
                                onChangeAccentPreset = { presetId ->
                                    settings.put("accent_preset", presetId.toString())
                                    accentPresetState = presetId
                                },
                                onToggleDynamicColor = { on ->
                                    settings.put("dynamic_color", if (on) "1" else "0")
                                    dynamicColorState = on
                                },
                                onRequestNotification = { requestNotificationPermission() },
                                onRequestExactAlarm = { requestExactAlarmPermission() },
                                onPinWidget = { activeSheetState = ActiveSheet.WidgetPin },
                                onToggleDebugTomorrow = { on ->
                                    widgetDebugTomorrowState = on
                                    runOnStorage {
                                        settings.put("widget_debug_tomorrow", if (on) "1" else "0")
                                        val snap = currentSnapshotOnStorage()
                                        scheduleReminderSync(snap) {
                                            postToUi { showToast(if (on) "已强制展示明日课程" else "已恢复按时间显示") }
                                        }
                                    }
                                },
                                onToggleLiveCard = { on ->
                                    liveCardState = on
                                    runOnStorage {
                                        settings.put("live_card", if (on) "1" else "0")
                                        val snap = currentSnapshotOnStorage()
                                        scheduleReminderSync(snap) {
                                            postToUi { showToast(if (on) "已开启锁屏常驻课表卡片" else "已关闭常驻课表卡片") }
                                        }
                                    }
                                },
                                onShowPermissionGuide = { activeSheetState = ActiveSheet.PermissionGuide },
                                onConfigureAi = { activeSheetState = ActiveSheet.AiConfig },
                                onImportPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                                onExportBackup = { backupWriter.launch("YIClass-${LocalDate.now()}.json") },
                                onRestoreBackup = {
                                    backupPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                },
                                onViewPdf = { pdfViewer.launch(arrayOf("application/pdf")) }
                            )
                        }
                    }

                if (!showAssistantState) {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(start = 16.dp, end = 16.dp, bottom = 72.dp)
                            .liveStatus()
                    )
                }

                FloatingGlassDock(
                    selectedPage = pageState,
                    pendingEventCount = pendingEvents,
                    compactProvider = { dockCompactState.value },
                    onSelectPage = { pageState = it },
                    onOpenAssistant = { openAssistant() },
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }

            // Full-screen modal AI Assistant Dialog
            if (showAssistantState) {
                val tier = modelTierLabel(modelState)
                val badge = if (thinkingState) "$tier · 思考" else tier
                // Force recomposition when messages list mutates
                val currentMessages = remember(conversationState, messagesVersion) {
                    conversationState.messages.toList()
                }
                Dialog(
                    onDismissRequest = { closeAssistant() },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false
                    )
                ) {
                    AssistantOverlay(
                        modelBadge = badge,
                        messages = currentMessages,
                        busy = assistantBusyState,
                        pendingAttachment = pendingAttachmentState,
                        pendingThumbnail = pendingThumbState,
                        lastUndoMessageIndex = lastUndoMsgIdxState,
                        canUndo = lastUndoSnapshot != null,
                        archive = archiveState,
                        zone = zoneState,
                        onClose = { closeAssistant() },
                        onOpenModelConfig = { activeSheetState = ActiveSheet.AiConfig },
                        onNewChat = { resetAssistantConversation() },
                        onOpenHistory = { refreshHistoryArchive() },
                        onOpenConversation = { id -> openAssistantConversation(id) },
                        onDeleteConversation = { id -> deleteAssistantConversation(id) },
                        onRestoreRevision = { id -> restoreAssistantRevision(id) },
                        onPickImage = { assistantImagePicker.launch(arrayOf("image/*")) },
                        onPickFile = {
                            assistantFilePicker.launch(
                                arrayOf(
                                    "application/pdf",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "application/vnd.ms-excel",
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "text/tab-separated-values",
                                    "text/plain",
                                    "text/html",
                                    "application/json",
                                    "application/xml",
                                    "text/xml",
                                    "image/*",
                                    "*/*"
                                )
                            )
                        },
                        onClearAttachment = { clearPendingAttachment() },
                        onSend = { text -> sendAssistantPrompt(text) },
                        onCancelBusy = { cancelAssistantRequest() },
                        onUndoLastChange = { undoLastAssistantChange() },
                        restoredDraft = restoredDraftState,
                        onDraftRestored = { restoredDraftState = null },
                        snackbarHostState = snackbarHostState
                    )
                }
            }
        }

        RenderActiveSheet()
        RenderDialogs()
    }

    @Composable
    private fun RenderActiveSheet() {
        when (val sheet = activeSheetState) {
            ActiveSheet.None -> Unit
            ActiveSheet.Tools -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                ScheduleToolsSheetContent(
                    tableTitle = tableTitleState,
                    termMonday = termMondayState,
                    onImportPdf = {
                        activeSheetState = ActiveSheet.None
                        pdfPicker.launch(arrayOf("application/pdf"))
                    },
                    onRenameTable = { activeSheetState = ActiveSheet.RenameTable },
                    onEditTerm = { activeSheetState = ActiveSheet.TermPicker },
                    onEditSlots = { activeSheetState = ActiveSheet.SlotsEditor },
                    onExportBackup = {
                        activeSheetState = ActiveSheet.None
                        backupWriter.launch("YI课表-${LocalDate.now()}.json")
                    },
                    onRestoreBackup = {
                        activeSheetState = ActiveSheet.None
                        backupPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    },
                    onViewPdf = {
                        activeSheetState = ActiveSheet.None
                        pdfViewer.launch(arrayOf("application/pdf"))
                    }
                )
            }

            ActiveSheet.WeekPicker -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                val viewing = Schedule.week(mondayState, termMondayState)
                val real = Schedule.week(LocalDate.now(zoneState).with(DayOfWeek.MONDAY), termMondayState)
                WeekPickerSheetContent(
                    currentViewing = viewing,
                    realCurrent = real,
                    onSelectWeek = { wk ->
                        mondayState = termMondayState.plusWeeks((wk - 1).toLong())
                        selectedDateState = mondayState
                        eveningState = null
                        activeSheetState = ActiveSheet.None
                    },
                    onJumpThisWeek = {
                        val now = LocalDate.now(zoneState)
                        selectedDateState = now
                        mondayState = now.with(DayOfWeek.MONDAY)
                        eveningState = null
                        activeSheetState = ActiveSheet.None
                    }
                )
            }

            ActiveSheet.RenameTable -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                SingleTextSheetContent(
                    title = "修改课表名称",
                    label = "课表名称",
                    initialValue = tableTitleState,
                    validator = { v ->
                        if (v.isEmpty()) "请输入课表名称" else null
                    },
                    onSave = { v ->
                        if (v.isNotEmpty()) {
                            settings.put("title", v)
                            tableTitleState = v
                        }
                        activeSheetState = ActiveSheet.None
                    },
                    onCancel = { activeSheetState = ActiveSheet.None }
                )
            }

            ActiveSheet.TermPicker -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                TermPickerSheetContent(
                    currentTerm = termMondayState,
                    onSave = { monday ->
                        settings.put("term", monday.toString())
                        refreshAll()
                        activeSheetState = ActiveSheet.None
                        showToast("学期首周已设为周一：$monday")
                    },
                    onCancel = { activeSheetState = ActiveSheet.None },
                    onError = { errorMessageState = it }
                )
            }

            ActiveSheet.SlotsEditor -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                SlotsEditorSheetContent(
                    initialStarts = startsState,
                    initialEnds = endsState,
                    onSave = { s, e ->
                        settings.put("starts", s.joinToString(","))
                        settings.put("ends", e.joinToString(","))
                        refreshAll()
                        activeSheetState = ActiveSheet.None
                        showToast("作息时间已保存")
                    },
                    onCancel = { activeSheetState = ActiveSheet.None },
                    onError = { errorMessageState = it }
                )
            }

            ActiveSheet.Timezone -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                SingleTextSheetContent(
                    title = "课表时区",
                    label = "IANA 时区，例如 Asia/Shanghai",
                    initialValue = zoneState.id,
                    validator = { v ->
                        if (v.isEmpty()) {
                            "请输入 IANA 时区，例如 Asia/Shanghai"
                        } else {
                            runCatching {
                                ZoneId.of(v)
                                null
                            }.getOrElse { "无效的时区标识，例如 Asia/Shanghai" }
                        }
                    },
                    onSave = { v ->
                        val z = ZoneId.of(v)
                        settings.put("zone", z.id)
                        refreshAll()
                        activeSheetState = ActiveSheet.None
                    },
                    onCancel = { activeSheetState = ActiveSheet.None }
                )
            }

            ActiveSheet.AiConfig -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                var hasKey by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    runOnStorage {
                        val present = runCatching {
                            SecretStore(applicationContext).read().isNotEmpty()
                        }.getOrDefault(false)
                        postToUi { hasKey = present }
                    }
                }
                AiConfigSheetContent(
                    currentModel = modelState,
                    currentThinking = thinkingState,
                    hasSavedKey = hasKey,
                    currentFallbackToAi = fallbackToAiState,
                    currentPreferRawFile = preferRawFileState,
                    onSaveImportPrefs = { fallback, preferRaw ->
                        settings.put("ai_fallback_to_ai", if (fallback) "1" else "0")
                        settings.put("ai_prefer_raw_file", if (preferRaw) "1" else "0")
                        fallbackToAiState = fallback
                        preferRawFileState = preferRaw
                    },
                    onSave = { modelId, thinking, newKey ->
                        runOnStorage {
                            try {
                                if (newKey.isNotEmpty()) SecretStore(applicationContext).save(newKey)
                                settings.put("endpoint", "https://api.deepseek.com")
                                settings.put("model", modelId)
                                settings.put("thinking", if (thinking) "1" else "0")
                                val state = readStorageState()
                                postToUi {
                                    applyStorageState(state)
                                    if (newKey.isNotEmpty()) hasKey = true
                                    activeSheetState = ActiveSheet.None
                                    showToast("已保存")
                                }
                            } catch (e: Exception) {
                                postToUi { errorMessageState = e.message ?: "保存配置失败" }
                            }
                        }
                    },
                    onClearKey = {
                        runOnStorage {
                            try {
                                SecretStore(applicationContext).save("")
                                postToUi {
                                    hasKey = false
                                    activeSheetState = ActiveSheet.None
                                    showToast("已清除 API Key")
                                }
                            } catch (e: Exception) {
                                postToUi { errorMessageState = e.message ?: "清除失败" }
                            }
                        }
                    },
                    onCancel = { activeSheetState = ActiveSheet.None }
                )
            }

            ActiveSheet.WidgetPin -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                WidgetPinSheetContent { which ->
                    activeSheetState = ActiveSheet.None
                    val classes = arrayOf(
                        AgendaWidget::class.java,
                        AgendaMediumWidget::class.java,
                        AgendaLargeWidget::class.java
                    )
                    val manager = AppWidgetManager.getInstance(this@MainActivity)
                    if (manager.isRequestPinAppWidgetSupported) {
                        manager.requestPinAppWidget(ComponentName(this@MainActivity, classes[which]), null, null)
                    } else {
                        showToast("请长按手机桌面，在「小组件」中选择 YIClass 对应尺寸")
                    }
                }
            }

            ActiveSheet.PermissionGuide -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                PermissionGuideSheetContent(
                    notifications = notificationsEnabledState,
                    exact = exactAlarmEnabledState,
                    onManageNotifications = {
                        activeSheetState = ActiveSheet.None
                        requestNotificationPermission()
                    },
                    onClose = { activeSheetState = ActiveSheet.None }
                )
            }

            is ActiveSheet.CourseDetail -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                CourseDetailSheetContent(
                    item = sheet.item,
                    occurrenceDate = sheet.date,
                    starts = startsState,
                    ends = endsState,
                    onToggleDone = {
                        val targetId = sheet.item.id
                        activeSheetState = ActiveSheet.None
                        toggleItemDone(targetId)
                    },
                    onEditOccurrence = {
                        activeSheetState = ActiveSheet.Editor(sheet.item, sheet.date, false)
                    },
                    onEditSeries = {
                        activeSheetState = ActiveSheet.Editor(sheet.item, null, sheet.item.type == "EVENT")
                    },
                    onDeleteOccurrence = {
                        val targetId = sheet.item.id
                        val d = sheet.date
                        activeSheetState = ActiveSheet.None
                        deleteOccurrence(targetId, d)
                    },
                    onDeleteSeries = {
                        val targetId = sheet.item.id
                        activeSheetState = ActiveSheet.None
                        deleteSeries(targetId)
                    }
                )
            }

            is ActiveSheet.Editor -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                CourseEditorSheetContent(
                    original = sheet.original,
                    occurrenceDate = sheet.occurrence,
                    initialEvent = sheet.isEvent,
                    selectedDate = selectedDateState,
                    starts = startsState,
                    ends = endsState,
                    onSave = { draft ->
                        saveEditorDraft(sheet.original?.id, sheet.occurrence, draft)
                    },
                    onCancel = { activeSheetState = ActiveSheet.None },
                    onError = { errorMessageState = it }
                )
            }

            is ActiveSheet.PdfReview -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                PdfImportReviewSheetContent(
                    result = sheet.result,
                    fresh = sheet.fresh,
                    initialTerm = termMondayState,
                    onViewOriginal = { activeSheetState = ActiveSheet.PdfReader(sheet.uri) },
                    onConfirmImport = { firstMonday, chosen ->
                        confirmPdfImport(firstMonday, chosen)
                    },
                    onCancel = { activeSheetState = ActiveSheet.None },
                    onError = { errorMessageState = it }
                )
            }

            is ActiveSheet.PdfReader -> YIModalSheet(onDismiss = { activeSheetState = ActiveSheet.None }) {
                PdfReaderSheetContent(
                    uri = sheet.uri,
                    onClose = { activeSheetState = ActiveSheet.None },
                    onError = {
                        activeSheetState = ActiveSheet.None
                        errorMessageState = it
                    }
                )
            }
        }
    }

    @Composable
    private fun RenderDialogs() {
        loadingMessageState?.let { msg ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text("正在处理") },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {}
                            .liveStatus()
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(msg)
                    }
                },
                confirmButton = {}
            )
        }

        errorMessageState?.let { msg ->
            AlertDialog(
                onDismissRequest = { errorMessageState = null },
                title = { Text("暂时无法完成") },
                text = { Text(msg) },
                confirmButton = {
                    TextButton(onClick = { errorMessageState = null }) { Text("知道了") }
                }
            )
        }

        reviewPromptState?.let { prompt ->
            AlertDialog(
                onDismissRequest = {
                    reviewPromptState = null
                    prompt.onDismiss()
                },
                title = { Text(prompt.title) },
                text = {
                    Column {
                        Box(
                            modifier = Modifier
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(prompt.message)
                        }
                        val exportItems = prompt.exportItems
                        if (exportItems != null) {
                            Spacer(Modifier.height(10.dp))
                            FilledTonalButton(
                                onClick = {
                                    pendingPlanExportItems = exportItems
                                    planJsonExporter.launch("YIClass-课表-${LocalDate.now()}.json")
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("导出标准 JSON 课表文件")
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        reviewPromptState = null
                        prompt.onDismiss()
                    }) { Text("取消") }
                },
                confirmButton = {
                    TextButton(onClick = {
                        reviewPromptState = null
                        prompt.onConfirm()
                    }) { Text(prompt.confirmLabel) }
                }
            )
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsEnabledState) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startActivity(
                Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    private fun requestExactAlarmPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                startActivity(
                    Intent(
                        AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: ActivityNotFoundException) {
                errorMessageState = e.message ?: "无法打开权限页面"
            }
        } else {
            showToast("当前 Android 版本已默认支持精确闹钟")
        }
    }

    internal fun importPdf(uri: Uri) {
        loadingMessageState = "识别课程、星期、节次和单双周…"
        val customReader = pdfReader.takeIf { it !== defaultPdfReader }
        val allowFallback = settings.fallbackToAi()
        worker.execute {
            var loadedBytes: ByteArray? = null
            var extractedFallbackText = ""
            try {
                val result = if (customReader != null) {
                    customReader(this, uri)
                } else {
                    val bytes = readUriBytes(uri, 20 * 1024 * 1024)
                    loadedBytes = bytes
                    val extraction = PdfImporter().extractFromBytes(
                        this,
                        bytes,
                        if (allowFallback) 12_000 else 0
                    )
                    extractedFallbackText = extraction.fallbackText()
                    val parsed = extraction.parsedResult()
                    if (parsed == null || parsed.items().isEmpty()) {
                        throw IllegalArgumentException(
                            extraction.parseFailureReason() ?: "本地规则未能完整解析此 PDF"
                        )
                    }
                    parsed
                }
                loadedBytes = null
                extractedFallbackText = ""
                val s = settings.starts()
                val e = settings.ends()
                for (item in result.items()) {
                    for (i in 0 until 10) {
                        if (item.start == Schedule.STARTS[i]) {
                            item.start = s[i]
                            break
                        }
                    }
                    for (i in 0 until 10) {
                        if (item.end == Schedule.ENDS[i]) {
                            item.end = e[i]
                            break
                        }
                    }
                    item.validate()
                }
                runOnStorage {
                    try {
                        val base = currentSnapshotOnStorage()
                        val existingFp = base.items().map { it.fingerprint() }.toSet()
                        val fresh = result.items().filter { it.fingerprint() !in existingFp }
                        postToUi {
                            loadingMessageState = null
                            activeSheetState = ActiveSheet.PdfReview(uri, result, fresh)
                        }
                    } catch (ex: Exception) {
                        postToUi {
                            loadingMessageState = null
                            errorMessageState = ex.message ?: "读取 PDF 失败"
                        }
                    }
                }
            } catch (ex: Exception) {
                var cachedBytes: ByteArray? = loadedBytes
                var cachedText: String? = extractedFallbackText
                postToUi {
                    loadingMessageState = null
                    if (settings.fallbackToAi()) {
                        val reason = ex.message ?: "本地规则未能完整解析此 PDF"
                        reviewPromptState = ReviewPrompt(
                            title = "本地未能直接识别此 PDF",
                            message = "$reason\n\n是否改由 AI 助手直接识别（自动转高清页图或原文件）并生成标准课表？",
                            confirmLabel = "直接交给 AI 识别",
                            onConfirm = {
                                val handoffBytes = cachedBytes
                                val handoffText = cachedText.orEmpty()
                                cachedBytes = null
                                cachedText = null
                                openAssistant()
                                if (handoffBytes != null) {
                                    handleAssistantFile(
                                        uri,
                                        PreloadedPdfPayload(handoffBytes, handoffText)
                                    )
                                } else {
                                    handleAssistantFile(uri)
                                }
                            },
                            onDismiss = {
                                cachedBytes = null
                                cachedText = null
                            }
                        )
                    } else {
                        cachedBytes = null
                        cachedText = null
                        errorMessageState = ex.message ?: "读取 PDF 失败"
                    }
                }
            }
        }
    }

    internal fun exportPlanItemsJson(uri: Uri, items: List<Item>) {
        val snapshotToExport = Store.Snapshot(0L, items.map { it.copy() })
        runOnWorker {
            try {
                contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    Backup.export(snapshotToExport, settings, out)
                } ?: throw IOException("无法写入所选文件")
                postToUi { showToast("标准 JSON 课表文件已导出") }
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "导出失败" }
            }
        }
    }

    internal fun exportBackup(uri: Uri) {
        runOnStorage {
            try {
                val snapshot = currentSnapshotOnStorage()
                runOnWorker {
                    try {
                        contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            Backup.export(snapshot, settings, out)
                        } ?: throw IOException("无法写入所选文件")
                        postToUi { showToast("备份已导出，不包含 API Key") }
                    } catch (e: Exception) {
                        postToUi { errorMessageState = e.message ?: "导出失败" }
                    }
                }
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "导出失败" }
            }
        }
    }

    private fun restoreBackup(uri: Uri) {
        runOnWorker {
            try {
                val json = AssistantClient.readBounded(contentResolver.openInputStream(uri), 10 * 1024 * 1024)
                val backup = Backup.decode(json)
                runOnStorage {
                    val baseRevision = store.revision()
                    postToUi {
                        reviewPromptState = ReviewPrompt(
                            title = "恢复备份",
                            message = "将用备份中的 ${backup.items().size} 项安排替换当前课表。\n" +
                                "首周：${backup.term()}\n时区：${backup.zone()}\n此操作不修改 AI Key。",
                            confirmLabel = "替换并恢复",
                            onConfirm = {
                                runOnStorage {
                                    try {
                                        store.replace(baseRevision, backup.items())
                                        settings.put("term", backup.term())
                                        settings.put("zone", backup.zone())
                                        settings.put("starts", backup.starts())
                                        settings.put("ends", backup.ends())
                                        val state = readStorageState(
                                            Store.Snapshot(baseRevision + 1, ArrayList(backup.items()))
                                        )
                                        postToUi {
                                            applyStorageState(state)
                                            showToast("备份已恢复")
                                        }
                                        scheduleReminderSync(state.snapshot)
                                    } catch (e: Exception) {
                                        postToUi { errorMessageState = e.message ?: "恢复失败" }
                                    }
                                }
                            }
                        )
                    }
                }
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "解析备份失败" }
            }
        }
    }

    // --- AI Assistant Operations ---

    internal fun openAssistant() {
        showAssistantState = true
        refreshHistoryArchive()
    }

    internal fun deleteAssistantConversation(id: String) {
        runOnHistory {
            val updated = historyStore.deleteConversationSummary(id)
            cachedArchiveStamp = historyStore.stamp()
            hasLoadedArchive = true
            postToUi { archiveState = updated }
        }
    }

    internal fun restoreAssistantRevision(id: String) {
        runOnHistory {
            val restoredItems = historyStore.getRevisionItems(id)
            if (restoredItems == null) {
                postToUi { errorMessageState = "未找到对应的恢复点" }
                return@runOnHistory
            }
            runOnStorage {
                try {
                    val current = currentSnapshotOnStorage()
                    val beforeItems = current.items().map { it.copy() }
                    val delta = computeItemDelta(current.items(), restoredItems)
                    val persisted = store.applyChanges(current.revision(), delta.upserts, delta.deleteIds)
                    val persistedNext = mergePersistedItems(current.items(), persisted, delta.deleteIds)
                    val state = readStorageState(Store.Snapshot(current.revision() + 1, persistedNext))
                    recordRevisionAsync("恢复前备份", beforeItems)
                    postToUi {
                        applyStorageState(state)
                        showToast("已恢复课表")
                    }
                    scheduleReminderSync(state.snapshot)
                } catch (e: Exception) {
                    postToUi { errorMessageState = e.message ?: "恢复失败" }
                }
            }
        }
    }

    private fun markConversationDirty() {
        conversationMutationVersion++
    }

    private fun markConversationClean(conv: AssistantHistoryStore.Conversation) {
        lastPersistedConversationRef = conv
        lastPersistedConversationVersion = conversationMutationVersion
    }

    private fun isConversationDirty(conv: AssistantHistoryStore.Conversation): Boolean {
        if (conv.messages.isEmpty()) return false
        return conv !== lastPersistedConversationRef ||
            conversationMutationVersion != lastPersistedConversationVersion
    }

    internal fun closeAssistant() {
        cancelAssistantRequest()
        persistAssistantConversation()
        flushHistoryAsync()
        showAssistantState = false
    }

    internal fun persistAssistantConversation() {
        val current = conversationState
        if (!isConversationDirty(current)) return
        markConversationClean(current)
        val copy = AssistantHistoryStore.copyConversation(current)
        runOnHistory {
            val updated = historyStore.saveConversationSummary(copy)
            cachedArchiveStamp = historyStore.stamp()
            hasLoadedArchive = true
            postToUi { archiveState = updated }
        }
    }

    internal fun resetAssistantConversation() {
        cancelAssistantRequest()
        persistAssistantConversation()
        conversationLoadSeq++
        val fresh = AssistantHistoryStore.Conversation()
        conversationState = fresh
        markConversationClean(fresh)
        lastUndoSnapshot = null
        lastUndoMsgIdxState = -1
        clearPendingAttachment()
        messagesVersion++
    }

    internal fun openAssistantConversation(id: String) {
        cancelAssistantRequest()
        persistAssistantConversation()
        val seq = ++conversationLoadSeq
        runOnHistory {
            val opened = historyStore.getConversation(id) ?: return@runOnHistory
            postToUi {
                if (seq != conversationLoadSeq) return@postToUi
                conversationState = opened
                markConversationClean(opened)
                lastUndoSnapshot = null
                lastUndoMsgIdxState = -1
                clearPendingAttachment()
                messagesVersion++
            }
        }
    }

    private fun clearPendingAttachment() {
        pendingAttachmentState = null
        pendingThumbState?.recycle()
        pendingThumbState = null
    }

    internal fun cancelAssistantRequest() {
        val client = activeAiClient.getAndSet(null)
        val future = activeAiFuture.getAndSet(null)
        val wasBusy = assistantBusyState
        activeRequestId = ""
        assistantBusyState = false
        if (wasBusy && conversationState.messages.isNotEmpty() && conversationState.messages.last().role == "user") {
            conversationState.messages.removeAt(conversationState.messages.lastIndex)
            if (lastTypedPrompt.isNotBlank()) {
                restoredDraftState = lastTypedPrompt
                lastTypedPrompt = ""
            }
            messagesVersion++
        }
        cancelAiHandle(client, future)
    }

    internal fun undoLastAssistantChange() {
        val snap = lastUndoSnapshot?.map { it.copy() } ?: return
        runOnStorage {
            try {
                val current = currentSnapshotOnStorage()
                val delta = computeItemDelta(current.items(), snap)
                val persisted = store.applyChanges(current.revision(), delta.upserts, delta.deleteIds)
                val persistedNext = mergePersistedItems(current.items(), persisted, delta.deleteIds)
                val state = readStorageState(Store.Snapshot(current.revision() + 1, persistedNext))
                postToUi {
                    lastUndoSnapshot = null
                    lastUndoMsgIdxState = -1
                    applyStorageState(state)
                    conversationState.modelHistory.add(
                        AssistantClient.Turn("user", "[系统状态] 用户撤销了上一次课表修改，课表已恢复修改前状态。")
                    )
                    markConversationDirty()
                    persistAssistantConversation()
                    showToast("已撤销本次修改")
                }
                scheduleReminderSync(state.snapshot)
            } catch (e: Exception) {
                postToUi { errorMessageState = e.message ?: "撤销失败" }
            }
        }
    }

    internal fun sendAssistantPrompt(typed: String, displayOverride: String? = null) {
        if (assistantBusyState) return
        val attachment = pendingAttachmentState
        if (typed.isEmpty() && attachment == null) return
        if (typed.length > 6000) {
            showToast("请求请保持在 6000 字以内")
            return
        }

        lastTypedPrompt = typed
        conversationLoadSeq++
        val reqId = UUID.randomUUID().toString()
        activeRequestId = reqId
        assistantBusyState = true
        val historyCopy = ArrayList(conversationState.modelHistory)

        runOnStorage {
            val key = try {
                SecretStore(applicationContext).read()
            } catch (e: Exception) {
                postToUi {
                    if (reqId != activeRequestId) return@postToUi
                    assistantBusyState = false
                    activeRequestId = ""
                    errorMessageState = e.message ?: "无法读取 API Key"
                }
                return@runOnStorage
            }
            if (key.isEmpty()) {
                postToUi {
                    if (reqId != activeRequestId) return@postToUi
                    assistantBusyState = false
                    activeRequestId = ""
                    showToast("请先配置 DeepSeek API Key")
                    activeSheetState = ActiveSheet.AiConfig
                }
                return@runOnStorage
            }

            val base = try {
                currentSnapshotOnStorage()
            } catch (e: Exception) {
                postToUi {
                    if (reqId != activeRequestId) return@postToUi
                    assistantBusyState = false
                    activeRequestId = ""
                    errorMessageState = e.message ?: "无法读取课表"
                }
                return@runOnStorage
            }

            val question = typed.ifEmpty {
                when {
                    attachment?.hasFiles() == true -> "请阅读这份附件中的课表或通知，并整理/调整我的课表。"
                    attachment?.hasImages() == true -> "请识别这些图片中的课表或通知，并整理/调整我的课表。"
                    else -> "请阅读这份附件中的课表或通知，并整理/调整我的课表。"
                }
            }
            val display = displayOverride ?: typed.ifEmpty {
                when {
                    attachment?.hasFiles() == true -> "已发送文件：${attachment.name()}"
                    attachment != null && attachment.effectiveImages().size > 1 ->
                        "已发送 ${attachment.effectiveImages().size} 页图像：${attachment.name()}"
                    attachment?.hasImages() == true -> "已发送截图"
                    else -> "已发送文件：${attachment?.name()}"
                }
            }

            postToUi {
                if (reqId != activeRequestId) return@postToUi
                val userMsg = AssistantHistoryStore.Message("user", display).apply {
                    if (attachment != null) {
                        attachmentLabel = when {
                            attachment.hasFiles() -> "文件 · ${attachment.name()}"
                            attachment.effectiveImages().size > 1 ->
                                "图像（${attachment.effectiveImages().size}页）· ${attachment.name()}"
                            attachment.hasImages() -> "截图 · ${attachment.name()}"
                            else -> attachment.name()
                        }
                    }
                }
                conversationState.messages.add(userMsg)
                if (conversationState.messages.size == 1) {
                    conversationState.title = AssistantHistoryStore.deriveTitle(conversationState.messages)
                }
                clearPendingAttachment()
                messagesVersion++

                val client = assistantClientFactory()
                activeAiClient.set(client)
                val futureRef = AtomicReference<Future<*>?>(null)
                val future = submitAiTask {
                    try {
                        val result = client.propose(question, attachment, base, settings, key, historyCopy)
                        if (reqId != activeRequestId || isDestroyed) return@submitAiTask
                        val plan = result.plan()
                        val next = result.previewItems()
                        val termDate = result.termDate()
                        val rawSummaryLines = plan.summarize(base.items(), next)
                        val delta = computeItemDelta(base.items(), next)
                        val hasDelta = delta.upserts.isNotEmpty() || delta.deleteIds.isNotEmpty()
                        val summaryLines = if (rawSummaryLines.isEmpty() && hasDelta) {
                            Plan.summarizeContentDiff(base.items(), next)
                        } else {
                            rawSummaryLines
                        }
                        val conflicts = Schedule.conflicts(next, termDate)
                        val destructiveClear = plan.isDestructiveClear(base.items())
                        val changed = summaryLines.isNotEmpty() || destructiveClear
                        postToUi {
                            if (reqId != activeRequestId) return@postToUi
                            activeAiClient.compareAndSet(client, null)
                            futureRef.get()?.let { activeAiFuture.compareAndSet(it, null) }
                            assistantBusyState = false
                            activeRequestId = ""
                            val reply = AssistantHistoryStore.Message("assistant", plan.message).apply {
                                this.summaryLines = ArrayList(summaryLines)
                                this.conflicts = ArrayList(conflicts)
                            }
                            conversationState.messages.add(reply)
                            conversationState.modelHistory.add(
                                AssistantClient.Turn(
                                    "user",
                                    AssistantClient.formatUserTurnWithAttachment(question, attachment)
                                )
                            )
                            conversationState.modelHistory.add(
                                AssistantClient.Turn(
                                    "assistant",
                                    AssistantClient.formatAssistantHistoryTurn(plan.message, summaryLines)
                                )
                            )
                            lastTypedPrompt = ""
                            markConversationDirty()
                            persistAssistantConversation()
                            messagesVersion++
                            if (changed) {
                                val title = if (destructiveClear) "确认清空全部课表？" else "确认应用 AI 课表修改？"
                                val detail = if (destructiveClear) {
                                    "⚠ AI 建议清空当前全部 ${base.items().size} 项安排：\n\n" +
                                        summaryLines.joinToString("\n")
                                } else {
                                    "AI 建议进行以下 ${summaryLines.size} 项变更：\n\n" +
                                        summaryLines.joinToString("\n")
                                }
                                openReview(
                                    title = title,
                                    base = base,
                                    next = next,
                                    detail = detail,
                                    term = termDate,
                                    allowJsonExport = true,
                                    onCancel = {
                                        conversationState.modelHistory.add(
                                            AssistantClient.Turn("user", "[系统状态] 用户取消了上述修改建议，课表保持原样。")
                                        )
                                        markConversationDirty()
                                        persistAssistantConversation()
                                        showToast("已取消本次修改")
                                    }
                                ) {
                                    val beforeItems = base.items().map { it.copy() }
                                    val persisted = store.applyChanges(base.revision(), delta.upserts, delta.deleteIds)
                                    val persistedNext = mergePersistedItems(base.items(), persisted, delta.deleteIds)
                                    val updatedState = readStorageState(Store.Snapshot(base.revision() + 1, persistedNext))
                                    recordRevisionAsync(display, beforeItems)
                                    postToUi {
                                        applyStorageState(updatedState)
                                        val idx = conversationState.messages.indexOf(reply)
                                        if (idx >= 0) {
                                            lastUndoSnapshot = beforeItems.map { it.copy() }
                                            lastUndoMsgIdxState = idx
                                        }
                                        conversationState.modelHistory.add(
                                            AssistantClient.Turn("user", "[系统状态] 用户已确认并应用了上述课表修改。")
                                        )
                                        markConversationDirty()
                                        persistAssistantConversation()
                                        showToast("课表已更新")
                                    }
                                    scheduleReminderSync(updatedState.snapshot)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        postToUi {
                            if (reqId != activeRequestId) return@postToUi
                            activeAiClient.compareAndSet(client, null)
                            futureRef.get()?.let { activeAiFuture.compareAndSet(it, null) }
                            assistantBusyState = false
                            activeRequestId = ""
                            if (conversationState.messages.isNotEmpty() && conversationState.messages.last().role == "user") {
                                conversationState.messages.removeAt(conversationState.messages.lastIndex)
                            }
                            if (lastTypedPrompt.isNotBlank()) {
                                restoredDraftState = lastTypedPrompt
                                lastTypedPrompt = ""
                            }
                            messagesVersion++
                            errorMessageState = e.message ?: "请求失败，请检查网络与 API Key"
                        }
                    } finally {
                        activeAiClient.compareAndSet(client, null)
                        futureRef.get()?.let { activeAiFuture.compareAndSet(it, null) }
                    }
                }
                if (future != null) {
                    futureRef.set(future)
                    activeAiFuture.set(future)
                    if (reqId != activeRequestId || isDestroyed) {
                        activeAiClient.compareAndSet(client, null)
                        activeAiFuture.compareAndSet(future, null)
                        cancelAiHandle(client, future)
                    }
                } else {
                    activeAiClient.compareAndSet(client, null)
                    if (reqId == activeRequestId) {
                        assistantBusyState = false
                        activeRequestId = ""
                        if (conversationState.messages.isNotEmpty() && conversationState.messages.last().role == "user") {
                            conversationState.messages.removeAt(conversationState.messages.lastIndex)
                        }
                        messagesVersion++
                    }
                }
            }
        }
    }

    private fun handleAssistantImage(uri: Uri) {
        worker.execute {
            try {
                val raw = readUriBytes(uri, 15 * 1024 * 1024)
                val decoded = decodeScaledBitmap(raw, 1600) ?: throw IOException("无法读取所选图片")
                val out = ByteArrayOutputStream()
                decoded.compress(Bitmap.CompressFormat.JPEG, 85, out)
                val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                val name = resolveDisplayName(uri, "截图")
                val thumb = decodeScaledBitmap(out.toByteArray(), 240)
                decoded.recycle()
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    clearPendingAttachment()
                    pendingAttachmentState = AssistantClient.Attachment(name, "image/jpeg", base64, null)
                    pendingThumbState = thumb
                }
            } catch (e: Exception) {
                runOnUiThread { errorMessageState = e.message ?: "读取图片失败" }
            }
        }
    }

    internal fun handleAssistantFile(uri: Uri, preloadedPdf: PreloadedPdfPayload? = null) {
        val mime = if (preloadedPdf == null) contentResolver.getType(uri) else "application/pdf"
        if (preloadedPdf == null && mime != null && mime.startsWith("image/")) {
            handleAssistantImage(uri)
            return
        }
        val allowFallback = settings.fallbackToAi()
        val preferRawFile = settings.preferRawFile()
        worker.execute {
            try {
                val name = resolveDisplayName(uri, "课表文件")
                if (preloadedPdf != null) {
                    deliverAssistantPdfFallback(
                        name = name,
                        bytes = preloadedPdf.bytes,
                        embeddedText = preloadedPdf.fallbackText,
                        glyphLimitReached = false,
                        allowFallback = allowFallback,
                        preferRawFile = preferRawFile
                    )
                    return@execute
                }
                val bytes = readUriBytes(uri, 20 * 1024 * 1024)
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic")) {
                    postToUi { handleAssistantImage(uri) }
                    return@execute
                }

                var textDecoded = false
                var cachedDecodedText: String? = null
                fun decodeTextOnce(): String? {
                    if (!textDecoded) {
                        cachedDecodedText = SpreadsheetExtractor.decodeText(bytes)
                        textDecoded = true
                    }
                    return cachedDecodedText
                }

                // 1. Direct lossless YIClass backup JSON import
                if (isLikelyJsonFile(mime, ext, bytes)) {
                    val decodedJson = decodeTextOnce()
                    if (decodedJson != null) {
                        val backup = runCatching { Backup.decode(decodedJson) }.getOrNull()
                        if (backup != null) {
                            runOnStorage {
                                val baseRevision = store.revision()
                                postToUi {
                                    reviewPromptState = ReviewPrompt(
                                        title = "导入标准 JSON 课表",
                                        message = "已识别标准 YIClass 课表文件「$name」，共 ${backup.items().size} 项安排。\n" +
                                            "首周：${backup.term()}\n时区：${backup.zone()}\n确认后将替换当前课表（不修改 AI Key）。",
                                        confirmLabel = "替换并导入",
                                        exportItems = backup.items().map { it.copy() },
                                        onConfirm = {
                                            runOnStorage {
                                                try {
                                                    store.replace(baseRevision, backup.items())
                                                    settings.put("term", backup.term())
                                                    settings.put("zone", backup.zone())
                                                    settings.put("starts", backup.starts())
                                                    settings.put("ends", backup.ends())
                                                    val state = readStorageState(
                                                        Store.Snapshot(baseRevision + 1, ArrayList(backup.items()))
                                                    )
                                                    postToUi {
                                                        applyStorageState(state)
                                                        showToast("标准课表已导入")
                                                    }
                                                    scheduleReminderSync(state.snapshot)
                                                } catch (e: Exception) {
                                                    postToUi { errorMessageState = e.message ?: "导入失败" }
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                            return@execute
                        }
                    }
                }

                // 2. PDF documents
                if (isPdfFile(bytes, mime, ext)) {
                    val importer = PdfImporter()
                    val maxFallbackChars = if (allowFallback) 12_000 else 18_000
                    val extraction = if (allowFallback) {
                        runCatching { importer.extractFromBytes(this, bytes, maxFallbackChars) }.getOrNull()
                    } else {
                        importer.extractFromBytes(this, bytes, maxFallbackChars)
                    }
                    val parsedResult = extraction?.parsedResult()
                    if (parsedResult != null && parsedResult.items().isNotEmpty()) {
                        val s = settings.starts()
                        val e = settings.ends()
                        for (item in parsedResult.items()) {
                            for (i in 0 until 10) {
                                if (item.start == Schedule.STARTS[i]) {
                                    item.start = s[i]
                                    break
                                }
                            }
                            for (i in 0 until 10) {
                                if (item.end == Schedule.ENDS[i]) {
                                    item.end = e[i]
                                    break
                                }
                            }
                            item.validate()
                        }
                        runOnStorage {
                            val base = currentSnapshotOnStorage()
                            val existingFp = base.items().map { it.fingerprint() }.toSet()
                            val fresh = parsedResult.items().filter { it.fingerprint() !in existingFp }
                            postToUi {
                                activeSheetState = ActiveSheet.PdfReview(uri, parsedResult, fresh)
                            }
                        }
                        return@execute
                    }

                    deliverAssistantPdfFallback(
                        name = name,
                        bytes = bytes,
                        embeddedText = extraction?.fallbackText().orEmpty(),
                        glyphLimitReached = extraction?.glyphLimitReached() == true,
                        allowFallback = allowFallback,
                        preferRawFile = preferRawFile
                    )
                    return@execute
                }

                // 3. Spreadsheets (.xlsx, HTML/SpreadsheetML .xls, .csv, .tsv)
                val binaryContainer = isBinarySpreadsheetContainer(bytes)
                val predecodedText = if (binaryContainer) null else decodeTextOnce()
                val extractedTable = SpreadsheetExtractor.extract(bytes, name, predecodedText, 18_001)
                if (!extractedTable.isNullOrBlank()) {
                    if (extractedTable.length <= 18_000) {
                        val attachment = AssistantClient.Attachment(
                            name,
                            resolveMimeType(mime, ext, "text/plain"),
                            null,
                            extractedTable.trim(),
                            emptyList(),
                            emptyList(),
                            emptyList(),
                            allowFallback,
                            if (allowFallback) "已无损提取表格行列内容" else null
                        )
                        postToUi {
                            if (allowFallback) {
                                deliverDirectlyToAi(attachment)
                            } else {
                                clearPendingAttachment()
                                pendingAttachmentState = attachment
                            }
                        }
                        return@execute
                    }
                    if (allowFallback) {
                        val rawFile = AssistantClient.ChatFile(
                            name,
                            resolveMimeType(mime, ext, "application/octet-stream"),
                            Base64.encodeToString(bytes, Base64.NO_WRAP)
                        )
                        val attachment = AssistantClient.Attachment(
                            name,
                            rawFile.effectiveMimeType(),
                            null,
                            extractedTable.take(12_000).trim(),
                            emptyList(),
                            listOf(rawFile),
                            emptyList(),
                            true,
                            "表格内容较长，直接附原文件交由 AI 完整识别"
                        )
                        postToUi { deliverDirectlyToAi(attachment) }
                        return@execute
                    }
                    throw IOException("课表内容较长，请按页或分批导入，或在 AI 配置中开启“本地识别失败时直接交由 AI”")
                }

                // 4. Generic text (UTF-8 / UTF-16 / GB18030)
                val decodedText = if (binaryContainer) null else decodeTextOnce()?.trim()
                if (!decodedText.isNullOrEmpty()) {
                    if (decodedText.length <= 18_000) {
                        postToUi {
                            clearPendingAttachment()
                            pendingAttachmentState = AssistantClient.Attachment(
                                name,
                                resolveMimeType(mime, ext, "text/plain"),
                                null,
                                decodedText
                            )
                        }
                        return@execute
                    }
                    if (allowFallback) {
                        val rawFile = AssistantClient.ChatFile(
                            name,
                            resolveMimeType(mime, ext, "text/plain"),
                            Base64.encodeToString(bytes, Base64.NO_WRAP)
                        )
                        val attachment = AssistantClient.Attachment(
                            name,
                            rawFile.effectiveMimeType(),
                            null,
                            decodedText.take(12_000),
                            emptyList(),
                            listOf(rawFile),
                            emptyList(),
                            true,
                            "文件内容超过本地文本上限，直接附原文件交由 AI 识别"
                        )
                        postToUi { deliverDirectlyToAi(attachment) }
                        return@execute
                    }
                    throw IOException("课表内容较长，请按页或分批导入，避免截断漏课。")
                }

                // 5. Binary / unsupported local formats (legacy binary OLE2 .xls, .numbers, .docx)
                if (allowFallback) {
                    val rawFile = AssistantClient.ChatFile(
                        name,
                        resolveMimeType(mime, ext, "application/octet-stream"),
                        Base64.encodeToString(bytes, Base64.NO_WRAP)
                    )
                    val attachment = AssistantClient.Attachment(
                        name,
                        rawFile.effectiveMimeType(),
                        null,
                        null,
                        emptyList(),
                        listOf(rawFile),
                        emptyList(),
                        true,
                        "本地暂不支持直接解析此文件格式"
                    )
                    postToUi { deliverDirectlyToAi(attachment) }
                    return@execute
                }
                throw IOException("无法读取文件内容，请使用表格（.xlsx/.csv）、PDF、图片或文本，或在 AI 配置中开启“本地识别失败时直接交由 AI”。")
            } catch (e: Exception) {
                runOnUiThread { errorMessageState = e.message ?: "读取文件失败" }
            } catch (_: OutOfMemoryError) {
                runOnUiThread { errorMessageState = "文件内容过大，无法读取" }
            }
        }
    }

    private fun deliverAssistantPdfFallback(
        name: String,
        bytes: ByteArray,
        embeddedText: String,
        glyphLimitReached: Boolean,
        allowFallback: Boolean,
        preferRawFile: Boolean
    ) {
        if (allowFallback) {
            val appCtx = applicationContext
            val pdfFileName = if (name.lowercase(Locale.ROOT).endsWith(".pdf")) name else "$name.pdf"
            val attachment = if (preferRawFile) {
                val pdfFile = AssistantClient.ChatFile(
                    pdfFileName,
                    "application/pdf",
                    pdfBase64Encoder(bytes)
                )
                val lazyFallbackImages = java.util.function.Supplier<List<AssistantClient.ChatImage>> {
                    pdfPageRenderer(appCtx, bytes)
                }
                AssistantClient.Attachment(
                    name,
                    "application/pdf",
                    null,
                    embeddedText.ifEmpty { null },
                    emptyList(),
                    listOf(pdfFile),
                    emptyList(),
                    true,
                    "本地规则未能完整解析此 PDF 课表格式",
                    lazyFallbackImages
                )
            } else {
                val pageImages = pdfPageRenderer(appCtx, bytes)
                if (pageImages.isNotEmpty()) {
                    AssistantClient.Attachment(
                        name,
                        "image/jpeg",
                        null,
                        embeddedText.ifEmpty { null },
                        pageImages,
                        emptyList(),
                        emptyList(),
                        true,
                        "本地规则未能完整解析此 PDF 课表格式"
                    )
                } else {
                    val pdfFile = AssistantClient.ChatFile(
                        pdfFileName,
                        "application/pdf",
                        pdfBase64Encoder(bytes)
                    )
                    AssistantClient.Attachment(
                        name,
                        "application/pdf",
                        null,
                        embeddedText.ifEmpty { null },
                        emptyList(),
                        listOf(pdfFile),
                        emptyList(),
                        true,
                        "本地规则未能完整解析此 PDF 课表格式"
                    )
                }
            }
            postToUi { deliverDirectlyToAi(attachment) }
            return
        }

        if (embeddedText.isEmpty() && glyphLimitReached) {
            throw IOException("PDF 文字过多，请精简后重试")
        }
        if (embeddedText.isEmpty()) {
            throw IOException("未能从 PDF 读取到文字，请在 AI 配置中开启“本地识别失败时直接交由 AI”")
        }
        postToUi {
            clearPendingAttachment()
            pendingAttachmentState = AssistantClient.Attachment(name, "application/pdf", null, embeddedText)
        }
    }

    private fun deliverDirectlyToAi(attachment: AssistantClient.Attachment) {
        clearPendingAttachment()
        pendingAttachmentState = attachment
        val modifyingCurrent = itemsState.isNotEmpty() && !looksLikeFullTimetable(attachment.name())
        val prompt = AssistantClient.buildDirectFileRecognitionPrompt(
            attachment.name(),
            modifyingCurrent,
            attachment.hasImages(),
            attachment.hasFiles()
        )
        val actionDesc = if (modifyingCurrent) "交给 AI 识别并生成课表调整方案" else "交给 AI 识别并生成标准课表格式"
        val reason = attachment.fallbackReason()
        val display = if (!reason.isNullOrEmpty()) {
            "$reason，已将「${attachment.name()}」直接$actionDesc。"
        } else {
            "已将「${attachment.name()}」直接$actionDesc。"
        }
        sendAssistantPrompt(prompt, displayOverride = display)
    }

    private fun looksLikeFullTimetable(filename: String?): Boolean {
        if (filename.isNullOrBlank()) return false
        val lower = filename.lowercase(Locale.ROOT)
        val ext = lower.substringAfterLast('.', "")
        if (ext in setOf("xlsx", "xls", "csv", "tsv", "numbers")) return true
        return lower.contains("课表") || lower.contains("课程表") ||
            lower.contains("timetable") || lower.contains("schedule")
    }

    private fun isBinarySpreadsheetContainer(bytes: ByteArray): Boolean {
        val isZip = bytes.size >= 4 &&
            (bytes[0].toInt() and 0xFF) == 0x50 &&
            (bytes[1].toInt() and 0xFF) == 0x4B &&
            (bytes[2].toInt() and 0xFF) == 0x03 &&
            (bytes[3].toInt() and 0xFF) == 0x04
        if (isZip) return true
        return bytes.size >= 8 &&
            (bytes[0].toInt() and 0xFF) == 0xD0 &&
            (bytes[1].toInt() and 0xFF) == 0xCF &&
            (bytes[2].toInt() and 0xFF) == 0x11 &&
            (bytes[3].toInt() and 0xFF) == 0xE0 &&
            (bytes[4].toInt() and 0xFF) == 0xA1 &&
            (bytes[5].toInt() and 0xFF) == 0xB1 &&
            (bytes[6].toInt() and 0xFF) == 0x1A &&
            (bytes[7].toInt() and 0xFF) == 0xE1
    }

    private fun isPdfFile(bytes: ByteArray, mime: String?, ext: String): Boolean {
        if (mime != null && mime.contains("pdf", ignoreCase = true)) return true
        if (ext == "pdf") return true
        return bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()
    }

    private fun isLikelyJsonFile(mime: String?, ext: String, bytes: ByteArray): Boolean {
        if ((mime != null && mime.contains("json", ignoreCase = true)) || ext == "json") return true
        for (i in 0 until minOf(bytes.size, 32)) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0x20 || b == 0x09 || b == 0x0A || b == 0x0D) continue
            return b == '{'.code
        }
        return false
    }

    private fun resolveMimeType(mime: String?, ext: String, fallback: String): String {
        if (!mime.isNullOrBlank() && mime != "application/octet-stream") return mime
        return when (ext) {
            "pdf" -> "application/pdf"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "xls" -> "application/vnd.ms-excel"
            "csv" -> "text/csv"
            "tsv" -> "text/tab-separated-values"
            "json" -> "application/json"
            "html", "htm" -> "text/html"
            "xml" -> "application/xml"
            "txt" -> "text/plain"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> fallback
        }
    }

    private fun readUriBytes(uri: Uri, maxBytes: Int): ByteArray {
        contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                if (out.size() + n > maxBytes) throw IOException("文件过大，请精简后重试")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } ?: throw IOException("无法打开所选文件")
    }

    private fun decodeScaledBitmap(raw: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / sample > maxSide * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return null
        val max = maxOf(bmp.width, bmp.height)
        if (max <= maxSide) return bmp
        val scale = maxSide.toFloat() / max
        val scaled = Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled != bmp) bmp.recycle()
        return scaled
    }

    private fun resolveDisplayName(uri: Uri, fallback: String): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)?.trim()
                    if (!name.isNullOrEmpty()) return name
                }
            }
        }
        return fallback
    }

    internal data class ItemDelta(
        val upserts: List<Item>,
        val deleteIds: List<String>
    )

    internal companion object {
        internal const val MIN_SUPPORTED_YEAR = Schedule.MIN_SUPPORTED_YEAR
        internal const val MAX_SUPPORTED_YEAR = Schedule.MAX_SUPPORTED_YEAR

        internal fun computeItemDelta(before: List<Item>, after: List<Item>): ItemDelta {
            val beforeById = LinkedHashMap<String, Item>(before.size)
            for (item in before) {
                if (item.id != null) {
                    beforeById[item.id] = item
                }
            }
            val upserts = ArrayList<Item>()
            val seenAfterIds = HashSet<String>(after.size)
            for (item in after) {
                val id = item.id
                if (id == null) {
                    upserts.add(item)
                    continue
                }
                if (!seenAfterIds.add(id)) {
                    throw IllegalArgumentException("重复课程ID")
                }
                val prev = beforeById[id]
                if (prev == null || !prev.contentEquals(item)) {
                    upserts.add(item)
                }
            }
            val deleteIds = ArrayList<String>()
            for (id in beforeById.keys) {
                if (id !in seenAfterIds) {
                    deleteIds.add(id)
                }
            }
            return ItemDelta(upserts, deleteIds)
        }

        internal fun mergePersistedItems(
            before: List<Item>,
            persistedUpserts: List<Item>,
            deleteIds: Collection<String>
        ): ArrayList<Item> {
            val deletedSet = if (deleteIds.isEmpty()) emptySet() else HashSet(deleteIds)
            val persistedById = persistedUpserts.associateBy { it.id }
            val result = ArrayList<Item>((before.size - deletedSet.size + persistedUpserts.size).coerceAtLeast(0))
            val seen = HashSet<String>()
            for (existing in before) {
                if (existing.id in deletedSet) continue
                val updated = persistedById[existing.id]
                result.add(updated ?: existing)
                seen.add(existing.id)
            }
            for (item in persistedUpserts) {
                if (seen.add(item.id)) {
                    result.add(item)
                }
            }
            return result
        }

        internal fun parseBoundedDate(raw: String?, fallback: LocalDate): LocalDate {
            if (raw.isNullOrBlank()) return fallback
            val parsed = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return fallback
            return if (parsed.year in MIN_SUPPORTED_YEAR..MAX_SUPPORTED_YEAR) parsed else fallback
        }
    }
}
