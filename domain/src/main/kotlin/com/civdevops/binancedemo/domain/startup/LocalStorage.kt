package com.civdevops.binancedemo.domain.startup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why we can't open the local portfolio. Both cases go to the recovery screen. */
enum class RecoveryReason {
    /** Device key is gone or can't decrypt the saved passphrase. */
    KEY_UNAVAILABLE,

    /** Database file can't be read with the key (corrupt or wrong key). */
    UNREADABLE,
}

sealed interface StorageStatus {
    data object Opening : StorageStatus

    data object Ready : StorageStatus

    data class NeedsRecovery(val reason: RecoveryReason) : StorageStatus
}

/**
 * The encrypted local database. Opening it never wipes anything. If it fails we report
 * [StorageStatus.NeedsRecovery], and only [startFresh] deletes data, after the user confirms.
 */
interface LocalStorage {
    val status: StateFlow<StorageStatus>

    suspend fun open(): StorageStatus

    /** Deletes the database and its key and opens a new empty one. */
    suspend fun startFresh(): StorageStatus
}

/** Always open. For JVM tests and previews. */
class ReadyLocalStorage : LocalStorage {
    private val state = MutableStateFlow<StorageStatus>(StorageStatus.Ready)
    override val status: StateFlow<StorageStatus> = state.asStateFlow()

    override suspend fun open(): StorageStatus = state.value

    override suspend fun startFresh(): StorageStatus = StorageStatus.Ready
}
