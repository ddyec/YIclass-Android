package com.ddyec.yiclass.reminder

import java.time.Clock

object ReminderTestHooks {
    fun setClock(clock: Clock?) {
        Reminders.clockForTest = clock
    }

    fun setOnSyncExecuted(hook: Runnable?) {
        Reminders.onSyncExecutedForTest = hook
    }

    fun reset() {
        Reminders.resetForTest()
    }
}
