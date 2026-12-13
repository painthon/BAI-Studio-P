package com.bai.studio.di

import android.content.Context
import com.bai.studio.data.database.AuditDao
import com.bai.studio.data.database.BaiStudioDatabase
import com.bai.studio.data.database.ChatDao
import com.bai.studio.data.db.DeviceDao
import com.bai.studio.data.db.DeviceDatabase
import com.bai.studio.data.db.NoteDao
import com.bai.studio.data.db.SightingDao
import com.bai.studio.domain.model.BaiHttp
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    // ==================== Unified BAI-Studio Database ====================

    @Provides
    @Singleton
    fun provideBaiStudioDatabase(@ApplicationContext context: Context): BaiStudioDatabase {
        return BaiStudioDatabase.getDatabase(context)
    }

    @Provides
    @Singleton
    fun provideAuditDao(database: BaiStudioDatabase): AuditDao = database.auditDao()

    @Provides
    @Singleton
    fun provideChatDao(database: BaiStudioDatabase): ChatDao = database.chatDao()

    @Provides
    @Singleton
    fun provideDeviceDatabase(@ApplicationContext context: Context): DeviceDatabase {
        return DeviceDatabase.getDatabase(context)
    }

    @Provides
    @Singleton
    fun provideDeviceDao(database: BaiStudioDatabase): DeviceDao = database.deviceDao()

    @Provides
    @Singleton
    fun provideSightingDao(database: BaiStudioDatabase): SightingDao = database.sightingDao()

    @Provides
    @Singleton
    fun provideNoteDao(database: BaiStudioDatabase): NoteDao = database.noteDao()

    // ==================== Shared HTTP & Network Client ====================

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        return BaiHttp.client(
            connectTimeoutSec = 30,
            readTimeoutSec = 120,
            writeTimeoutSec = 60,
            followRedirects = false,
            followSslRedirects = false,
            retryOnConnectionFailure = true,
            allowCleartext = true
        )
    }
}
