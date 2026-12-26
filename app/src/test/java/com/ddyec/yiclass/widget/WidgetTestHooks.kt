package com.ddyec.yiclass.widget

object WidgetTestHooks {
    fun setOnRefreshAll(hook: Runnable?) {
        AgendaWidget.onRefreshAllForTest = hook
    }

    fun reset() {
        AgendaWidget.onRefreshAllForTest = null
    }
}
