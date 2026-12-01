package com.civdevops.binancedemo.di

import android.content.Context
import com.civdevops.binancedemo.BuildConfig
import com.civdevops.binancedemo.data.auth.FirebaseAuthRepository
import com.civdevops.binancedemo.data.auth.LocalOnlyAuthRepository
import com.civdevops.binancedemo.data.config.FirebaseConfigSource
import com.civdevops.binancedemo.data.config.XmlDefaults
import com.civdevops.binancedemo.data.config.XmlDefaultsConfigSource
import com.civdevops.binancedemo.data.crash.CrashlyticsReporter
import com.civdevops.binancedemo.data.crash.LogcatReporter
import com.civdevops.binancedemo.data.di.ApplicationScope
import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.config.ConfigSource
import com.civdevops.binancedemo.domain.config.ConfigStartup
import com.civdevops.binancedemo.domain.config.RemoteConfigRepository
import com.civdevops.binancedemo.domain.diagnostics.CrashReporter
import com.civdevops.binancedemo.feature.auth.CredentialManagerGoogleSignIn
import com.civdevops.binancedemo.feature.auth.GoogleIdTokenSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * Firebase or local bindings (spec §9.6): `BuildConfig.FIREBASE_ENABLED` is true only when the build
 * had an `app/google-services.json`. Without it the app is demo-only with the XML defaults, and no
 * Firebase class is ever touched. UI tests replace [AuthModule] and [ConfigModule] with fakes.
 */
@Module
@InstallIn(SingletonComponent::class)
object AuthModule {
    @Provides
    @Singleton
    fun provideAuth(@ApplicationContext context: Context): AuthRepository =
        if (BuildConfig.FIREBASE_ENABLED) FirebaseAuthRepository(context) else LocalOnlyAuthRepository()

    @Provides
    @Singleton
    fun provideGoogleSignIn(@ApplicationContext context: Context): GoogleIdTokenSource = CredentialManagerGoogleSignIn(
        if (BuildConfig.FIREBASE_ENABLED) CredentialManagerGoogleSignIn.webClientId(context) else null,
    )
}

@Module
@InstallIn(SingletonComponent::class)
object ConfigModule {
    /** Debug builds fetch often so console changes can be tried at once; release keeps Firebase's guidance. */
    private const val DEBUG_FETCH_INTERVAL_SECONDS = 60L
    private const val RELEASE_FETCH_INTERVAL_SECONDS = 3_600L

    @Provides
    @Singleton
    fun provideConfigSource(): ConfigSource = if (BuildConfig.FIREBASE_ENABLED) {
        FirebaseConfigSource(if (BuildConfig.DEBUG) DEBUG_FETCH_INTERVAL_SECONDS else RELEASE_FETCH_INTERVAL_SECONDS)
    } else {
        XmlDefaultsConfigSource()
    }

    @Provides
    @Singleton
    fun provideRemoteConfig(
        @ApplicationContext context: Context,
        source: ConfigSource,
        @ApplicationScope scope: CoroutineScope,
        reporter: CrashReporter,
    ): RemoteConfigRepository = RemoteConfigRepository(XmlDefaults.read(context), source, scope, reporter)

    @Provides
    fun provideConfig(repository: RemoteConfigRepository): ConfigRepository = repository

    @Provides
    fun provideConfigStartup(repository: RemoteConfigRepository): ConfigStartup = repository
}

@Module
@InstallIn(SingletonComponent::class)
object DiagnosticsModule {
    @Provides
    @Singleton
    fun provideCrashReporter(): CrashReporter =
        if (BuildConfig.FIREBASE_ENABLED) CrashlyticsReporter() else LogcatReporter()
}
