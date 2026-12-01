package com.civdevops.binancedemo.data.db

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.civdevops.binancedemo.data.security.Passphrase
import com.civdevops.binancedemo.data.security.PassphraseUnavailableException
import com.civdevops.binancedemo.domain.startup.RecoveryReason
import com.civdevops.binancedemo.domain.startup.StorageStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Spec §6.12 failure handling: every open failure is a recovery state; nothing resets silently. */
@RunWith(RobolectricTestRunner::class)
class DatabaseHolderTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val opened = mutableListOf<BinanceDemoDatabase>()

    private inner class ScriptedFactory : DatabaseFactory {
        var failure: Exception? = null
        var creates = 0
        var wipes = 0

        override fun create(): BinanceDemoDatabase {
            creates++
            failure?.let { throw it }
            return Room.inMemoryDatabaseBuilder(context, BinanceDemoDatabase::class.java)
                .allowMainThreadQueries()
                .build()
                .also { opened += it }
        }

        override fun wipe() {
            wipes++
            failure = null
        }
    }

    @After
    fun closeAll() = opened.forEach { it.close() }

    @Test
    fun aSuccessfulOpen_isReady_andStoresGetTheDatabase() = runTest(UnconfinedTestDispatcher()) {
        val factory = ScriptedFactory()
        val holder = DatabaseHolder(factory, UnconfinedTestDispatcher(testScheduler))
        assertEquals(StorageStatus.Opening, holder.status.value)

        assertEquals(StorageStatus.Ready, holder.open())

        assertEquals(StorageStatus.Ready, holder.status.value)
        assertSame(opened.single(), holder.get())
    }

    @Test
    fun storesWait_untilStartupHasOpenedTheDatabase() = runTest(UnconfinedTestDispatcher()) {
        val holder = DatabaseHolder(ScriptedFactory(), UnconfinedTestDispatcher(testScheduler))
        val waiting = async { holder.get() }
        assertFalse(waiting.isCompleted)

        holder.open()

        assertTrue(waiting.isCompleted)
    }

    @Test
    fun openingTwice_opensOnce() = runTest(UnconfinedTestDispatcher()) {
        val factory = ScriptedFactory()
        val holder = DatabaseHolder(factory, UnconfinedTestDispatcher(testScheduler))

        holder.open()
        holder.open()

        assertEquals(1, factory.creates)
    }

    @Test
    fun aLostKey_needsRecovery_andNothingIsWiped() = runTest(UnconfinedTestDispatcher()) {
        val factory = ScriptedFactory().apply {
            failure = PassphraseUnavailableException(Passphrase.Reason.UNWRAP_FAILED)
        }
        val holder = DatabaseHolder(factory, UnconfinedTestDispatcher(testScheduler))

        assertEquals(StorageStatus.NeedsRecovery(RecoveryReason.KEY_UNAVAILABLE), holder.open())
        assertEquals(0, factory.wipes)
    }

    @Test
    fun anUnreadableFile_needsRecovery() = runTest(UnconfinedTestDispatcher()) {
        val factory = ScriptedFactory().apply { failure = SQLiteException("file is not a database") }
        val holder = DatabaseHolder(factory, UnconfinedTestDispatcher(testScheduler))

        assertEquals(StorageStatus.NeedsRecovery(RecoveryReason.UNREADABLE), holder.open())
        assertEquals(StorageStatus.NeedsRecovery(RecoveryReason.UNREADABLE), holder.status.value)
    }

    @Test
    fun startFresh_wipesThenOpensANewDatabase() = runTest(UnconfinedTestDispatcher()) {
        val factory = ScriptedFactory().apply { failure = SQLiteException("file is not a database") }
        val holder = DatabaseHolder(factory, UnconfinedTestDispatcher(testScheduler))
        holder.open()

        assertEquals(StorageStatus.Ready, holder.startFresh())

        assertEquals(1, factory.wipes)
        assertEquals(StorageStatus.Ready, holder.status.value)
        assertSame(opened.single(), holder.get())
    }
}
