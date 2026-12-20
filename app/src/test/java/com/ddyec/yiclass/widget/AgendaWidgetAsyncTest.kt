package com.ddyec.yiclass.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import com.ddyec.yiclass.R
import com.ddyec.yiclass.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgendaWidgetAsyncTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        AgendaWidget.resetExecutorForTest()
    }

    @After
    fun tearDown() {
        AgendaWidget.resetExecutorForTest()
    }

    @Test
    fun allWidgetProvidersRunOnUpdateAndOptionsChangedOffMainThreadUsingGoAsync() {
        val providers = listOf(
            AgendaWidget(),
            AgendaMediumWidget(),
            AgendaLargeWidget()
        )
        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))

        for (provider in providers) {
            val id = widgets.createWidget(provider::class.java, R.layout.agenda_widget)

            // 1. ACTION_APPWIDGET_UPDATE -> onUpdate
            verifyAsyncBroadcast(
                provider,
                Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id))
            )

            // 2. ACTION_APPWIDGET_OPTIONS_CHANGED -> onAppWidgetOptionsChanged
            verifyAsyncBroadcast(
                provider,
                Intent(AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, Bundle().apply {
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 200)
                    })
            )
        }
    }

    private fun verifyAsyncBroadcast(provider: AgendaWidget, intent: Intent) {
        val ranOnMain = AtomicBoolean(true)
        val workerThreadName = AtomicReference<String>("")
        val finallyCalled = AtomicBoolean(false)
        val done = CountDownLatch(1)
        val defaultExec = AgendaWidget.widgetExecutor

        AgendaWidget.onAsyncFinallyForTest = Runnable { finallyCalled.set(true) }
        AgendaWidget.widgetExecutor = java.util.concurrent.Executor { runnable ->
            defaultExec.execute {
                ranOnMain.set(Looper.myLooper() == Looper.getMainLooper())
                workerThreadName.set(Thread.currentThread().name)
                try {
                    runnable.run()
                } finally {
                    done.countDown()
                }
            }
        }

        try {
            provider.onReceive(context, intent)
            val shadow = Shadows.shadowOf(provider)
            assertTrue("Expected goAsync() to be called for ${provider::class.java.simpleName}", shadow.wentAsync())
            assertTrue("Widget background task timed out", done.await(5, TimeUnit.SECONDS))
            assertFalse("Widget update must not execute on main thread", ranOnMain.get())
            assertTrue(
                "Expected agenda-widget worker thread, got ${workerThreadName.get()}",
                workerThreadName.get().contains("agenda-widget")
            )
            assertTrue("PendingResult.finish() finally block must run after update", finallyCalled.get())
        } finally {
            AgendaWidget.widgetExecutor = defaultExec
            AgendaWidget.onAsyncFinallyForTest = null
        }
    }

    @Test
    fun pendingResultFinishesEvenWhenWidgetUpdateThrows() {
        val done = CountDownLatch(1)
        val caught = AtomicReference<Throwable?>(null)
        val finallyCalled = AtomicBoolean(false)
        val defaultExec = AgendaWidget.widgetExecutor

        AgendaWidget.onAsyncFinallyForTest = Runnable { finallyCalled.set(true) }
        AgendaWidget.widgetExecutor = java.util.concurrent.Executor { runnable ->
            defaultExec.execute {
                try {
                    runnable.run()
                } catch (t: Throwable) {
                    caught.set(t)
                } finally {
                    done.countDown()
                }
            }
        }

        try {
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(42))
            val throwingProvider = object : AgendaWidget() {
                override fun onReceive(context: Context, intent: Intent) {
                    onUpdate(context, null, intArrayOf(42))
                }
            }
            throwingProvider.onReceive(context, intent)
            val shadow = Shadows.shadowOf(throwingProvider)
            assertTrue("Expected goAsync() to be called", shadow.wentAsync())
            assertTrue("Background task timed out", done.await(5, TimeUnit.SECONDS))
            assertNotNull("Expected exception from null AppWidgetManager", caught.get())
            assertTrue(
                "PendingResult.finish() finally block must run even when update throws",
                finallyCalled.get()
            )
        } finally {
            AgendaWidget.widgetExecutor = defaultExec
            AgendaWidget.onAsyncFinallyForTest = null
        }
    }

    @Test
    fun onUpdateFiltersUnregisteredIdsAndUpdatesOnlyPinnedWidget() {
        val manager = AppWidgetManager.getInstance(context)
        val shadowManager = Shadows.shadowOf(manager)
        val realId = shadowManager.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        AgendaWidget.awaitIdleForTest()

        val craftedIds = IntArray(5001) { idx -> if (idx == 0) realId else 10000 + (idx - 1) }
        AgendaWidget().onReceive(
            context,
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, craftedIds)
        )
        AgendaWidget.awaitIdleForTest()

        assertNotNull(
            "Expected pinned widget to be updated",
            shadowManager.getViewFor(realId)
        )
        assertNotNull(
            "Expected PendingIntent for pinned widget",
            PendingIntent.getActivity(
                context,
                realId,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
        )
        for (unregisteredId in 10000 until 15000) {
            assertNull(
                "Expected no PendingIntent for unregistered widget ID $unregisteredId",
                PendingIntent.getActivity(
                    context,
                    unregisteredId,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
                )
            )
        }
    }

    @Test
    fun onUpdateDeduplicatesRepeatedPinnedWidgetIds() {
        val manager = AppWidgetManager.getInstance(context)
        val shadowManager = Shadows.shadowOf(manager)
        val realId = shadowManager.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        AgendaWidget.awaitIdleForTest()

        val duplicateIds = IntArray(2000) { realId }
        val filtered = AgendaWidget.filterOwnedIds(
            context,
            manager,
            AgendaWidget::class.java,
            duplicateIds
        )
        assertArrayEquals(
            "Duplicate copies of a pinned widget ID must be deduplicated to one entry",
            intArrayOf(realId),
            filtered
        )

        AgendaWidget().onReceive(
            context,
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, duplicateIds)
        )
        AgendaWidget.awaitIdleForTest()

        assertNotNull(
            "Expected pinned widget view to be updated",
            shadowManager.getViewFor(realId)
        )
        assertNotNull(
            "Expected PendingIntent for pinned widget",
            PendingIntent.getActivity(
                context,
                realId,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
        )
    }

    @Test
    fun onAppWidgetOptionsChangedIgnoresUnregisteredWidgetId() {
        val manager = AppWidgetManager.getInstance(context)
        val unregisteredId = 10000

        AgendaWidget().onReceive(
            context,
            Intent(AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, unregisteredId)
                .putExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_OPTIONS,
                    Bundle().apply {
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 200)
                    }
                )
        )
        AgendaWidget.awaitIdleForTest()

        assertNull(
            "Expected no AppWidgetProviderInfo for unregistered widget ID",
            manager.getAppWidgetInfo(unregisteredId)
        )
        assertNull(
            "Expected no PendingIntent for unregistered widget ID",
            PendingIntent.getActivity(
                context,
                unregisteredId,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
        )
    }

    @Test
    fun onUpdateAndOptionsChangedValidateOwnershipPerProviderSubclass() {
        val manager = AppWidgetManager.getInstance(context)
        val shadowManager = Shadows.shadowOf(manager)
        val mediumId = shadowManager.createWidget(AgendaMediumWidget::class.java, R.layout.agenda_widget)
        AgendaWidget.awaitIdleForTest()

        // Sending mediumId to base AgendaWidget must be ignored by both filterOwnedIds and isOwnedId
        assertArrayEquals(
            intArrayOf(),
            AgendaWidget.filterOwnedIds(
                context,
                manager,
                AgendaWidget::class.java,
                intArrayOf(mediumId)
            )
        )
        assertFalse(
            AgendaWidget.isOwnedId(context, manager, AgendaWidget::class.java, mediumId)
        )

        // Sending mediumId to AgendaMediumWidget must be accepted
        assertArrayEquals(
            intArrayOf(mediumId),
            AgendaWidget.filterOwnedIds(
                context,
                manager,
                AgendaMediumWidget::class.java,
                intArrayOf(mediumId, mediumId, 99999)
            )
        )
        assertTrue(
            AgendaWidget.isOwnedId(context, manager, AgendaMediumWidget::class.java, mediumId)
        )
    }

    @Test
    fun onUpdateHandlesNullAndEmptyIdsSafely() {
        val manager = AppWidgetManager.getInstance(context)
        val finallyCalled = AtomicBoolean(false)
        val done = CountDownLatch(2)
        val defaultExec = AgendaWidget.widgetExecutor

        AgendaWidget.onAsyncFinallyForTest = Runnable {
            finallyCalled.set(true)
            done.countDown()
        }
        try {
            val provider = AgendaWidget()
            provider.onUpdate(context, manager, null)
            provider.onUpdate(context, manager, intArrayOf())
            assertTrue("Expected empty/null onUpdate tasks to finish", done.await(5, TimeUnit.SECONDS))
            assertTrue("PendingResult finally hook must run", finallyCalled.get())
        } finally {
            AgendaWidget.widgetExecutor = defaultExec
            AgendaWidget.onAsyncFinallyForTest = null
        }
    }
}
