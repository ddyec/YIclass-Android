package com.ddyec.yiclass.data

import java.util.function.IntConsumer

object StoreTestHooks {
    fun setOnSnapshot(hook: Runnable?) {
        Store.onSnapshotForTest = hook
    }

    fun setOnRevision(hook: Runnable?) {
        Store.onRevisionForTest = hook
    }

    fun setOnReplace(hook: Runnable?) {
        Store.onReplaceForTest = hook
    }

    fun setOnRowWrites(hook: IntConsumer?) {
        Store.onRowWritesForTest = hook
    }

    fun setOnHistoryLoad(hook: Runnable?) {
        AssistantHistoryStore.onLoadForTest = hook
    }

    fun setOnHistoryWrite(hook: Runnable?) {
        AssistantHistoryStore.onWriteForTest = hook
    }

    fun setOnHistoryCopyArchive(hook: Runnable?) {
        AssistantHistoryStore.onCopyArchiveForTest = hook
    }

    fun reset() {
        Store.onSnapshotForTest = null
        Store.onRevisionForTest = null
        Store.onReplaceForTest = null
        Store.onRowWritesForTest = null
        AssistantHistoryStore.onLoadForTest = null
        AssistantHistoryStore.onWriteForTest = null
        AssistantHistoryStore.onCopyArchiveForTest = null
    }
}
