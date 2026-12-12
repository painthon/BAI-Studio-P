package com.bai.studio.di

import com.bai.studio.ble.BruceBleTransport
import com.bai.studio.ble.BruceFileSystem
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.ble.DeviceTransport
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt Dependency Injection Module for Hardware Abstraction Layer.
 * Injects Bruce Firmware implementations on the dedicated fork.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class DeviceModule {

    @Binds
    @Singleton
    abstract fun bindDeviceFileSystem(
        bruceFileSystem: BruceFileSystem
    ): DeviceFileSystem

    @Binds
    @Singleton
    abstract fun bindDeviceTransport(
        bruceBleTransport: BruceBleTransport
    ): DeviceTransport
}
