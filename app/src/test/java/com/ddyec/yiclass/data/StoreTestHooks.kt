package com.ddyec.yiclass.data

object StoreTestHooks {
    fun setOnSnapshot(hook: Runnable?) {
        Store.onSnapshotForTest = hook
    }

    fun setOnRevision(hook: Runnable?) {
        Store.onRevisionForTest = hook
    }

    fun setOnHistoryLoad(hook: Runnable?) {
        AssistantHistoryStore.onLoadForTest = hook
    }

    fun reset() {
        Store.onSnapshotForTest = null
        Store.onRevisionForTest = null
        AssistantHistoryStore.onLoadForTest = null
    }
}
