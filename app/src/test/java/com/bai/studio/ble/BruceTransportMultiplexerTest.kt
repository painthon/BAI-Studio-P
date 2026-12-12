package com.bai.studio.ble

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class BruceTransportMultiplexerTest {

    private fun mockWifiClient(connected: Boolean): BruceWifiClient {
        val client = mock<BruceWifiClient>()
        whenever(client.connectionState).thenReturn(
            MutableStateFlow(
                if (connected) WifiConnectionState.Connected("192.168.4.1")
                else WifiConnectionState.Disconnected
            )
        )
        whenever(client.targetIp).thenReturn(MutableStateFlow(if (connected) "192.168.4.1" else null))
        whenever(client.webSocketMessages).thenReturn(MutableSharedFlow())
        whenever(client.isConnected).thenReturn(connected)
        return client
    }

    private fun mockBleService(usbConnected: Boolean, bleConnected: Boolean): BaiBleService {
        val service = mock<BaiBleService>()
        whenever(service.isUsbCommandTransportConnected()).thenReturn(usbConnected)
        val state = if (usbConnected || bleConnected) {
            ConnectionState.Connected(if (usbConnected) "LilyGO (USB)" else "Bruce (BLE)")
        } else {
            ConnectionState.Disconnected
        }
        whenever(service.connectionState).thenReturn(MutableStateFlow(state))
        return service
    }

    @Test
    fun `updateActiveTransport reports USB, WIFI, BLE, HYBRID, and NONE accurately`() {
        val wifiOff = mockWifiClient(connected = false)
        val mux = BruceTransportMultiplexer(wifiOff)
        assertEquals(ActiveTransport.NONE, mux.activeTransport.value)

        mux.attachBleService(mockBleService(usbConnected = true, bleConnected = false))
        assertEquals(ActiveTransport.USB, mux.activeTransport.value)

        mux.attachBleService(mockBleService(usbConnected = false, bleConnected = true))
        assertEquals(ActiveTransport.BLE, mux.activeTransport.value)

        val wifiOn = mockWifiClient(connected = true)
        val muxHybrid = BruceTransportMultiplexer(wifiOn)
        muxHybrid.updateActiveTransport()
        assertEquals(ActiveTransport.WIFI, muxHybrid.activeTransport.value)

        muxHybrid.attachBleService(mockBleService(usbConnected = true, bleConnected = false))
        assertEquals(ActiveTransport.HYBRID, muxHybrid.activeTransport.value)
    }

    @Test
    fun `executeCommand prioritizes USB CDC over Wi-Fi when both are connected`() = runTest {
        val wifiClient = mockWifiClient(connected = true)
        val service = mockBleService(usbConnected = true, bleConnected = false)
        whenever(service.executeCliCommand("info", 8000L)).thenReturn(Result.success("usb-ok"))

        val mux = BruceTransportMultiplexer(wifiClient)
        mux.attachBleService(service)

        val result = mux.executeCommand("info")
        assertTrue(result.isSuccess)
        assertEquals("usb-ok", result.getOrNull())
        verify(service).executeCliCommand("info", 8000L)
        verify(wifiClient, never()).executeCommand(any(), any())
    }

    @Test
    fun `executeCommand falls back to Wi-Fi when USB fails`() = runTest {
        val wifiClient = mockWifiClient(connected = true)
        val service = mockBleService(usbConnected = true, bleConnected = false)
        whenever(service.executeCliCommand("info", 8000L)).thenReturn(Result.failure(IllegalStateException("usb busy")))
        whenever(wifiClient.executeCommand("info", 8000L)).thenReturn(Result.success("wifi-ok"))

        val mux = BruceTransportMultiplexer(wifiClient)
        mux.attachBleService(service)

        val result = mux.executeCommand("info")
        assertTrue(result.isSuccess)
        assertEquals("wifi-ok", result.getOrNull())
    }

    @Test
    fun `executeCommand rejects control characters before transport`() = runTest {
        val wifiClient = mockWifiClient(connected = true)
        val mux = BruceTransportMultiplexer(wifiClient)

        val result = mux.executeCommand("info\nreboot")
        assertTrue(result.isFailure)
        verify(wifiClient, never()).executeCommand(any(), any())
    }
}
