package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.startup.LocalStorage
import com.civdevops.binancedemo.domain.startup.StorageStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Opens with [result] and [startFresh] always works. Keeps track of the calls. */
class FakeLocalStorage(var result: StorageStatus = StorageStatus.Ready) : LocalStorage {
    private val state = MutableStateFlow<StorageStatus>(StorageStatus.Opening)
    override val status: StateFlow<StorageStatus> = state

    var opens = 0
        private set
    var freshStarts = 0
        private set

    /** Lets a test pause the open, e.g. to check what waits for it. */
    var beforeOpen: suspend () -> Unit = {}

    /** Lets a test pause "Start fresh" while it's running. */
    var beforeStartFresh: suspend () -> Unit = {}

    override suspend fun open(): StorageStatus {
        opens++
        beforeOpen()
        state.value = result
        return result
    }

    override suspend fun startFresh(): StorageStatus {
        freshStarts++
        beforeStartFresh()
        result = StorageStatus.Ready
        state.value = StorageStatus.Ready
        return StorageStatus.Ready
    }
}
