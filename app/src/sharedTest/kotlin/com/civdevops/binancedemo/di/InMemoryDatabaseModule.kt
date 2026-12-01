package com.civdevops.binancedemo.di

import android.content.Context
import androidx.room.Room
import com.civdevops.binancedemo.data.db.BinanceDemoDatabase
import com.civdevops.binancedemo.data.db.DatabaseFactory
import com.civdevops.binancedemo.data.di.DatabaseModule
import com.civdevops.binancedemo.domain.integrity.MacProvider
import com.civdevops.binancedemo.domain.testing.FakeMacProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton

/** Instrumented tests use a fresh in-memory database (spec §11.3). */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [DatabaseModule::class])
object InMemoryDatabaseModule {
    @Provides
    @Singleton
    fun provideDatabaseFactory(@ApplicationContext context: Context): DatabaseFactory = DatabaseFactory {
        Room.inMemoryDatabaseBuilder(context, BinanceDemoDatabase::class.java).build()
    }

    /** Robolectric has no Android Keystore; the ledger seal logic is the same with a fake key. */
    @Provides
    @Singleton
    fun provideMacProvider(): MacProvider = FakeMacProvider()
}
