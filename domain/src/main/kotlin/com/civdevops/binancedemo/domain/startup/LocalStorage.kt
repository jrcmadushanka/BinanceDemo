package com.civdevops.binancedemo.domain.startup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why the local portfolio cannot be opened (spec §6.12). Both lead to the recovery screen. */
enum class RecoveryReason {
    /** The device key is gone or cannot decrypt the stored passphrase. */
    KEY_UNAVAILABLE,

    /** The database file is unreadable with the key (corrupt, or a different key). */
    UNREADABLE,
}

sealed interface StorageStatus {
    data object Opening : StorageStatus

    data object Ready : StorageStatus

    data class NeedsRecovery(val reason: RecoveryReason) : StorageStatus
}

/**
 * The encrypted local database (spec §6.1 step 1, §6.12). Opening never resets anything: a failure is
 * reported as [StorageStatus.NeedsRecovery] and only [startFresh], after the user confirms, deletes
 * the data.
 */
interface LocalStorage {
    val status: StateFlow<StorageStatus>

    suspend fun open(): StorageStatus

    /** Deletes the database and its key, then opens a new, empty one. */
    suspend fun startFresh(): StorageStatus
}

/** Storage that is always open: JVM tests and previews. */
class ReadyLocalStorage : LocalStorage {
    private val state = MutableStateFlow<StorageStatus>(StorageStatus.Ready)
    override val status: StateFlow<StorageStatus> = state.asStateFlow()

    override suspend fun open(): StorageStatus = state.value

    override suspend fun startFresh(): StorageStatus = StorageStatus.Ready
}
