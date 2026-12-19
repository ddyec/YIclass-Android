package com.ddyec.yiclass.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import com.ddyec.yiclass.R
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
}
