package com.civdevops.binancedemo.di

import android.content.Context
import androidx.room.Room
import com.civdevops.binancedemo.data.db.BinanceDemoDatabase
import com.civdevops.binancedemo.data.db.DatabaseFactory
import com.civdevops.binancedemo.data.di.DatabaseModule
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
}
