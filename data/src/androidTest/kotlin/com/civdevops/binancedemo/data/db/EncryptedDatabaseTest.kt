package com.civdevops.binancedemo.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.data.security.KeystoreKeyProvider
import com.civdevops.binancedemo.data.security.NoBackupSecretFile
import com.civdevops.binancedemo.data.security.PassphraseStore
import com.civdevops.binancedemo.data.security.secureRandomBytes
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.startup.RecoveryReason
import com.civdevops.binancedemo.domain.startup.StorageStatus
import com.civdevops.binancedemo.domain.testing.testSealer
import com.civdevops.binancedemo.domain.time.WallClock
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * X1 instrumented tests (spec §6.12) on the real Keystore and SQLCipher: the file is not plain
 * SQLite, a wrong key cannot open it, a lost Keystore key leads to recovery, and Start fresh re-seeds.
 */
@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "encrypted-test.db"
    private val alias = "db_wrap_key_test"
    private val keyFile = File(context.noBackupFilesDir, "encrypted-test.key.enc")
    private val keys = KeystoreKeyProvider(alias)
    private val clock = WallClock { 1_000L }
    private val sealer = testSealer()
    private val profile = Profile("p1", ProfileType.DEMO, "Demo", Usd.parse("10000.00"), 0L)

    private fun factory() = EncryptedDatabaseFactory(
        context,
        PassphraseStore(keys, NoBackupSecretFile(keyFile), ::secureRandomBytes),
        name,
    )

    private fun holder() = DatabaseHolder(factory(), Dispatchers.IO)

    @Before
    @After
    fun clean() {
        context.deleteDatabase(name)
        keyFile.delete()
        keys.deleteKey()
    }

    @Test
    fun theFile_isNotPlainSqlite() = runBlocking {
        val holder = holder()
        assertEquals(StorageStatus.Ready, holder.open())
        RoomProfileRepository(holder, clock, sealer).createIfAbsent(profile)
        holder.get().close()

        val header = context.getDatabasePath(name).inputStream().use { it.readNBytes(16) }

        assertNotEquals("SQLite format 3\u0000", String(header, Charsets.US_ASCII))
        assertTrue(keyFile.exists())
    }

    @Test
    fun aWrongKey_cannotOpenTheFile() = runBlocking {
        val holder = holder()
        holder.open()
        RoomProfileRepository(holder, clock, sealer).createIfAbsent(profile)
        holder.get().close()

        val wrongKey = PassphraseStore.rawKey(ByteArray(32) { 7 })
        val other = Room.databaseBuilder(context, BinanceDemoDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(wrongKey))
            .build()
        val failure = runCatching { other.openHelper.writableDatabase }.exceptionOrNull()
        other.close()

        assertTrue("opening with the wrong key must fail", failure != null)
    }

    @Test
    fun aTradeRoundTrip_survivesAReopen_withTheZeroedPassphrase() = runBlocking {
        val first = holder()
        first.open()
        RoomProfileRepository(first, clock, sealer).createIfAbsent(profile)
        val store = RoomTradeStore(first, clock)
        // The passphrase was zeroed when the database opened; writes must keep working.
        store.transaction {
            val wallet = checkNotNull(wallet("p1"))
            val after = Wallet("p1", Usd.parse("9000.00"), Btc.parse("0.01500000"), wallet.version + 1)
            check(updateWallet(after, wallet.version, seal = null))
            insertTrade(trade(after))
        }
        first.get().close()

        val second = holder()
        assertEquals(StorageStatus.Ready, second.open())
        val wallet = RoomPortfolioRepository(second, clock, sealer).observeWallet("p1").first()
        val trades = RoomPortfolioRepository(second, clock, sealer).observeTrades("p1").first()
        second.get().close()

        assertEquals(Usd.parse("9000.00"), wallet?.usd)
        assertEquals(listOf("o-1"), trades.map { it.id })
    }

    @Test
    fun aLostKeystoreKey_needsRecovery_andStartFreshReseeds() = runBlocking {
        val first = holder()
        first.open()
        RoomProfileRepository(first, clock, sealer).createIfAbsent(profile)
        first.get().close()

        keys.deleteKey()
        val second = holder()

        assertEquals(StorageStatus.NeedsRecovery(RecoveryReason.KEY_UNAVAILABLE), second.open())
        assertTrue("nothing deleted before the user confirms", context.getDatabasePath(name).exists())

        assertEquals(StorageStatus.Ready, second.startFresh())
        val profiles = RoomProfileRepository(second, clock, sealer)
        assertNull("the old portfolio is gone", profiles.observeProfile("p1").first())
        assertTrue(profiles.createIfAbsent(profile))
        assertEquals(
            Usd.parse("10000.00"),
            RoomPortfolioRepository(second, clock, sealer).observeWallet("p1").first()?.usd,
        )
        second.get().close()
    }

    @Test
    fun aMissingKeyFile_withAnExistingDatabase_needsRecovery() = runBlocking {
        val first = holder()
        first.open()
        first.get().close()
        keyFile.delete()

        assertEquals(StorageStatus.NeedsRecovery(RecoveryReason.KEY_UNAVAILABLE), holder().open())
    }

    @Test
    fun aDeletedDatabase_withTheKeyPresent_isANormalFirstRun() = runBlocking {
        val first = holder()
        first.open()
        first.get().close()
        context.deleteDatabase(name)

        val second = holder()
        assertEquals(StorageStatus.Ready, second.open())
        assertFalse(RoomProfileRepository(second, clock, sealer).observeProfile("p1").first() != null)
        second.get().close()
    }

    private fun trade(after: Wallet) = Trade(
        sequence = 0,
        id = "o-1",
        profileId = "p1",
        side = Side.BUY,
        price = Price.parse("60000.00"),
        qty = after.btc,
        notional = Usd.parse("1000.00"),
        usdBefore = Usd.parse("10000.00"),
        usdAfter = after.usd,
        btcBefore = Btc.ZERO,
        btcAfter = after.btc,
        walletVersion = after.version,
        aggTradeId = 1,
        quoteTime = 1,
        executedAt = 1,
        clockSynced = true,
    )
}
