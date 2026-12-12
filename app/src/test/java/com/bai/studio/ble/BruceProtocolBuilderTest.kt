package com.bai.studio.ble

import com.bai.studio.data.repository.DeviceRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class BruceProtocolBuilderTest {

    private val transportMultiplexer: BruceTransportMultiplexer = mock(BruceTransportMultiplexer::class.java)
    private val deviceRepository: DeviceRepository = mock(DeviceRepository::class.java)
    private val protocol = BruceProtocol(transportMultiplexer, deviceRepository)

    init {
        runBlocking {
            whenever(transportMultiplexer.readFile(any())).thenReturn(
                Result.failure(IllegalStateException("Direct read unavailable"))
            )
        }
    }

    @Test
    fun `validateStoragePath normalizes bare paths onto sdcard`() {
        assertEquals("/sdcard/subghz/test.sub", BruceProtocol.validateStoragePath("subghz/test.sub"))
        assertEquals("/sdcard/portals/login.html", BruceProtocol.validateStoragePath("/portals/login.html"))
        assertEquals("/sdcard/ir/tv.ir", BruceProtocol.validateStoragePath("/sdcard/ir/tv.ir"))
    }

    @Test(expected = SecurityException::class)
    fun `validateStoragePath rejects quotes and traversal`() {
        BruceProtocol.validateStoragePath("/sdcard/subghz/\";rm -rf /")
    }

    @Test(expected = SecurityException::class)
    fun `validateSafeArgument rejects command chaining`() {
        BruceProtocol.validateSafeArgument("FreeWifi;reboot", "SSID")
    }

    @Test
    fun `buildWifiDeauthCommand validates BSSID and clamps channel`() {
        assertEquals(
            "wifi deauth AA:BB:CC:DD:EE:FF 6",
            BruceProtocol.buildWifiDeauthCommand("AA:BB:CC:DD:EE:FF", 6)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `buildWifiDeauthCommand rejects invalid MAC`() {
        BruceProtocol.buildWifiDeauthCommand("NOT-A-MAC", 1)
    }

    @Test
    fun `buildWifiBeaconCommand and buildWifiPortalCommand sanitize arguments`() {
        assertEquals("wifi beacon \"CorpGuest\"", BruceProtocol.buildWifiBeaconCommand("CorpGuest"))
        assertEquals("wifi beacon stop", BruceProtocol.buildWifiBeaconCommand(stop = true))
        assertEquals("wifi portal start captive.html", BruceProtocol.buildWifiPortalCommand("captive.html"))
        assertEquals("wifi portal stop", BruceProtocol.buildWifiPortalCommand(stop = true))
    }

    @Test
    fun `buildNrf24AttackCommand uppercases address`() {
        assertEquals("nrf24 attack AA:BB:CC:DD:EE", BruceProtocol.buildNrf24AttackCommand("aa:bb:cc:dd:ee"))
    }

    @Test
    fun `buildLedCommand clamps RGB channels and optional index`() {
        assertEquals("led 255 0 128", BruceProtocol.buildLedCommand(300, -10, 128))
        assertEquals("led set 12 10 20 30", BruceProtocol.buildLedCommand(10, 20, 30, 12))
    }

    @Test
    fun `parseWiFiScan handles standard bracketed scan output`() {
        val output = """
            [1] 11:22:33:44:55:66 -45 dBm "HomeOffice" [WPA2]
            [6] AA:BB:CC:DD:EE:FF (-75 dBm) "GuestNet" [WPA3]
        """.trimIndent()

        val networks = protocol.parseWiFiScan(output)
        assertEquals(2, networks.size)
        assertEquals("HomeOffice", networks[0].ssid)
        assertEquals("11:22:33:44:55:66", networks[0].bssid)
        assertEquals(1, networks[0].channel)
        assertEquals(-45, networks[0].rssi)
        assertEquals("WPA2", networks[0].encryption)

        assertEquals("GuestNet", networks[1].ssid)
        assertEquals("AA:BB:CC:DD:EE:FF", networks[1].bssid)
        assertEquals(6, networks[1].channel)
        assertEquals(-75, networks[1].rssi)
        assertEquals("WPA3", networks[1].encryption)
    }

    @Test
    fun `parseWiFiScan handles Marauder key value format`() {
        val output = """
            SSID: Cafe_WiFi BSSID: 00:11:22:33:44:55 Channel: 11 RSSI: -62 Enc: WPA2
            SSID: Airport_Free BSSID: 66:77:88:99:AA:BB Channel: 1 RSSI: -81 Enc: OPEN
        """.trimIndent()

        val networks = protocol.parseWiFiScan(output)
        assertEquals(2, networks.size)
        assertEquals("Cafe_WiFi", networks[0].ssid)
        assertEquals("00:11:22:33:44:55", networks[0].bssid)
        assertEquals(11, networks[0].channel)
        assertEquals(-62, networks[0].rssi)
        assertEquals("WPA2", networks[0].encryption)

        assertEquals("Airport_Free", networks[1].ssid)
        assertEquals("66:77:88:99:AA:BB", networks[1].bssid)
        assertEquals(1, networks[1].channel)
        assertEquals(-81, networks[1].rssi)
        assertEquals("OPEN", networks[1].encryption)
    }

    @Test
    fun `parseWiFiScan handles Marauder bracketed list format`() {
        val output = """
            0: [CH: 6] [RSSI: -72] [BSSID: 11:22:33:44:55:66] [ESSID: Lab_AP] [ENC: WPA2-PSK]
        """.trimIndent()

        val networks = protocol.parseWiFiScan(output)
        assertEquals(1, networks.size)
        assertEquals("Lab_AP", networks[0].ssid)
        assertEquals("11:22:33:44:55:66", networks[0].bssid)
        assertEquals(6, networks[0].channel)
        assertEquals(-72, networks[0].rssi)
        assertEquals("WPA2-PSK", networks[0].encryption)
    }

    @Test
    fun `parseWiFiScan handles tabular and CSV formats`() {
        val output = """
            6  -65  11:22:33:44:55:66  TabularNet  WPA2
            MyCSV,AA:BB:CC:DD:EE:01,1,-70,WPA3
        """.trimIndent()

        val networks = protocol.parseWiFiScan(output)
        assertEquals(2, networks.size)
        assertTrue(networks.any { it.bssid == "11:22:33:44:55:66" && it.ssid == "TabularNet" && it.channel == 6 })
        assertTrue(networks.any { it.bssid == "AA:BB:CC:DD:EE:01" && it.ssid == "MyCSV" && it.channel == 1 })
    }

    @Test
    fun `parseWiFiScan handles JSON array format`() {
        val jsonOutput = """
            [
              {"ssid": "JsonNet", "bssid": "aa-bb-cc-11-22-33", "channel": 6, "rssi": -55, "encryption": "WPA2"}
            ]
        """.trimIndent()

        val networks = protocol.parseWiFiScan(jsonOutput)
        assertEquals(1, networks.size)
        assertEquals("JsonNet", networks[0].ssid)
        assertEquals("AA:BB:CC:11:22:33", networks[0].bssid)
        assertEquals(6, networks[0].channel)
        assertEquals(-55, networks[0].rssi)
    }

    @Test
    fun `parseWiFiScan handles Bruce JS interpreter JSON format with uppercase keys and encryptionType`() {
        val jsJsonOutput = """
            [
              {"SSID": "BruceNet", "MAC": "00-11-22-33-44-55", "encryptionType": "WPA2_PSK", "channel": 11, "rssi": -62}
            ]
        """.trimIndent()

        val networks = protocol.parseWiFiScan(jsJsonOutput)
        assertEquals(1, networks.size)
        assertEquals("BruceNet", networks[0].ssid)
        assertEquals("00:11:22:33:44:55", networks[0].bssid)
        assertEquals(11, networks[0].channel)
        assertEquals(-62, networks[0].rssi)
        assertEquals("WPA2_PSK", networks[0].encryption)
    }

    @Test
    fun `parseWiFiScan handles BAI_WIFI_JSON framed Bruce serial output with uppercase RSSI`() {
        val framed = """BAI_WIFI_JSON:[{"encryptionType":"WPA2_PSK","SSID":"LilyGoAP","MAC":"AA:BB:CC:DD:EE:11","RSSI":-58,"channel":6}]"""
        val networks = protocol.parseWiFiScan(framed)
        assertEquals(1, networks.size)
        assertEquals("LilyGoAP", networks[0].ssid)
        assertEquals("AA:BB:CC:DD:EE:11", networks[0].bssid)
        assertEquals(6, networks[0].channel)
        assertEquals(-58, networks[0].rssi)
        assertEquals("WPA2_PSK", networks[0].encryption)
    }

    @Test
    fun `parseWiFiScan handles embedded JSON with preceding CLI echo`() {
        val rawOutput = """
            js print(JSON.stringify(wifi.scan()))
            [{"SSID": "EmbeddedNet", "MAC": "12:34:56:78:9A:BC", "encryptionType": "OPEN"}]
            bruce>
        """.trimIndent()

        val networks = protocol.parseWiFiScan(rawOutput)
        assertEquals(1, networks.size)
        assertEquals("EmbeddedNet", networks[0].ssid)
        assertEquals("12:34:56:78:9A:BC", networks[0].bssid)
        assertEquals("OPEN", networks[0].encryption)
    }

    @Test
    fun `parseWiFiScan handles Marauder list -a table output`() {
        val marauderListOutput = """
            ESP32 Marauder
            ==================
            [0] 11:22:33:44:55:66 -65 dBm 6 WPA2 "HomeWiFi"
            [1] AA:BB:CC:DD:EE:FF -82 dBm 11 WPA3 "OfficeAP"
            Scan stopped
        """.trimIndent()

        val networks = protocol.parseWiFiScan(marauderListOutput)
        assertEquals(2, networks.size)
        assertTrue(networks.any { it.bssid == "11:22:33:44:55:66" && it.ssid == "HomeWiFi" && it.channel == 6 && it.rssi == -65 })
        assertTrue(networks.any { it.bssid == "AA:BB:CC:DD:EE:FF" && it.ssid == "OfficeAP" && it.channel == 11 && it.rssi == -82 })
    }

    @Test
    fun `parseWiFiScan handles bracketed tokens with MAC key`() {
        val output = """
            0: [CH: 1] [RSSI: -70 dBm] [MAC: 22:33:44:55:66:77] [SSID: CafeWifi] [AUTH: WPA2]
        """.trimIndent()

        val networks = protocol.parseWiFiScan(output)
        assertEquals(1, networks.size)
        assertEquals("CafeWifi", networks[0].ssid)
        assertEquals("22:33:44:55:66:77", networks[0].bssid)
        assertEquals(1, networks[0].channel)
        assertEquals(-70, networks[0].rssi)
        assertEquals("WPA2", networks[0].encryption)
    }

    @Test
    fun `parseWiFiScan returns empty list on blank or OK`() {
        assertTrue(protocol.parseWiFiScan("").isEmpty())
        assertTrue(protocol.parseWiFiScan("OK").isEmpty())
        assertTrue(protocol.parseWiFiScan("   ").isEmpty())
    }

    @Test
    fun `scanWiFi fails fast on transport disconnection with real error message`(): Unit = runBlocking {
        whenever(transportMultiplexer.writeFile(any(), any())).thenReturn(
            Result.failure(IllegalStateException("No transport connected (connect BLE or Bruce Wi-Fi)"))
        )
        whenever(transportMultiplexer.executeCommand(any(), any())).thenReturn(
            Result.failure(IllegalStateException("No transport connected (connect BLE or Bruce Wi-Fi)"))
        )

        val result = protocol.scanWiFi()
        assertTrue(result.isFailure)
        assertEquals(
            "No transport connected (connect BLE or Bruce Wi-Fi)",
            result.exceptionOrNull()?.message
        )
    }

    @Test
    fun `scanWiFi falls back to Bruce JS when wifi scan and scanap are unsupported`(): Unit = runBlocking {
        whenever(transportMultiplexer.writeFile(eq("/tmp_wifi_scan.js"), any())).thenReturn(Result.success(Unit))
        whenever(transportMultiplexer.executeCommand(any(), any())).thenReturn(
            Result.success("Unknown command")
        )
        whenever(
            transportMultiplexer.executeCommand("js run_from_file /tmp_wifi_scan.js", 8_000L)
        ).thenReturn(Result.success("OK"))
        whenever(
            transportMultiplexer.executeCommand("storage read /tmp_wifi_scan.json", 5_000L)
        ).thenReturn(
            Result.success("""[{"SSID":"LabAP","MAC":"AA:BB:CC:DD:EE:FF","RSSI":-52,"channel":11,"encryptionType":"WPA2"}]""")
        )

        val result = protocol.scanWiFi()
        assertTrue(result.isSuccess)
        val networks = result.getOrThrow()
        assertEquals(1, networks.size)
        assertEquals("LabAP", networks[0].ssid)
        assertEquals("AA:BB:CC:DD:EE:FF", networks[0].bssid)
        assertEquals(1, protocol.wifiNetworks.value.size)
    }

    @Test
    fun `scanWiFi supports sdcard JS bridge paths without double quotes in script`(): Unit = runBlocking {
        var capturedScript = ""
        whenever(transportMultiplexer.writeFile(eq("/tmp_wifi_scan.js"), any())).thenAnswer { invocation ->
            val bytes = invocation.getArgument<ByteArray>(1)
            capturedScript = String(bytes, Charsets.UTF_8)
            Result.success(Unit)
        }
        whenever(transportMultiplexer.executeCommand(any(), any())).thenReturn(
            Result.success("Unknown command")
        )
        whenever(
            transportMultiplexer.executeCommand("js run_from_file /sdcard/tmp_wifi_scan.js", 8_000L)
        ).thenReturn(Result.success("OK"))
        whenever(
            transportMultiplexer.executeCommand("storage read /sdcard/tmp_wifi_scan.json", 5_000L)
        ).thenReturn(
            Result.success("""[{"SSID":"FieldAP","MAC":"11:22:33:44:55:66","encryptionType":"WPA2_PSK"}]""")
        )

        val result = protocol.scanWiFi()
        assertTrue(result.isSuccess)
        assertTrue("JS script must not contain double quotes that serial storage write escapes", !capturedScript.contains('"'))
        val networks = result.getOrThrow()
        assertEquals(1, networks.size)
        assertEquals("FieldAP", networks[0].ssid)
        assertEquals("11:22:33:44:55:66", networks[0].bssid)
    }

    @Test
    fun `scanWiFi returns failure instead of 0 APs when CLI commands only return OK`(): Unit = runBlocking {
        whenever(transportMultiplexer.writeFile(eq("/tmp_wifi_scan.js"), any())).thenReturn(
            Result.failure(IllegalStateException("Storage write failed"))
        )
        whenever(transportMultiplexer.executeCommand(any(), any())).thenReturn(Result.success("OK"))

        val result = protocol.scanWiFi()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("0 APs") == true)
    }

    @Test
    fun `bruce beta wifi ble and rfid command builders sanitize and clamp inputs`() {
        assertEquals(
            "wifi karma start hop=200 deauth=120000 threshold=20 delay=500 portal=corp_login",
            BruceProtocol.buildKarmaAttackCommand(
                hopMs = 50,
                deauthMs = 500_000,
                vulnerableThreshold = 99,
                autoPortalDelayMs = 10,
                portalName = "corp login!"
            )
        )
        assertEquals(
            "wifi deauth single aa:bb:cc:dd:ee:ff 11",
            BruceProtocol.buildEnhancedDeauthCommand("single", "aa:bb:cc:dd:ee:ff", 11)
        )
        assertEquals(
            "wifi handshake AA:BB:CC:DD:EE:FF 6",
            BruceProtocol.buildWifiHandshakeCommand("AA:BB:CC:DD:EE:FF", 6)
        )
        assertEquals(
            "wifi portal deauth_clone_verify \"CorpWiFi\" ch=6",
            BruceProtocol.buildClonePortalCommand("CorpWiFi", 6, withDeauth = true, withVerify = true)
        )
        assertEquals(
            "wifi beacon single \"FreeAirport\"",
            BruceProtocol.buildBeaconModeCommand("single", "FreeAirport")
        )
        assertEquals(
            "wifi portal start captive gw=192.168.4.1 pwd=1",
            BruceProtocol.buildConfiguredPortalCommand("captive", "192.168.4.1", passwordMode = true)
        )
        assertEquals(
            "wifi netcut 192.168.1.42",
            BruceProtocol.buildNetCutCommand("192.168.1.42")
        )
        assertEquals(
            "ble_spam apple adv=20 gap=5 tx=9 rand=0",
            BruceProtocol.buildConfiguredBleSpamCommand("apple", advMs = 1, gapMs = 1, txPowerDbm = 50, macRandom = false)
        )
        assertEquals(
            "ble suite popup Custom \"Hello\"",
            BruceProtocol.buildBleSuiteCommand("popup", "Custom", "Hello")
        )
        assertEquals(
            "ble ibeacon \"Bruce\" e4c159a0-8c82-11e6-bdf4-0800200c9a66 76",
            BruceProtocol.buildIBeaconCommand("Bruce", "e4c159a0-8c82-11e6-bdf4-0800200c9a66", 76)
        )
        assertEquals(
            "rfid emulate AA:BB:CC:DD",
            BruceProtocol.buildRfidEmulateArgsCommand("AA:BB:CC:DD")
        )
    }

    @Test(expected = SecurityException::class)
    fun `buildClonePortalCommand rejects shell metacharacters in SSID`() {
        BruceProtocol.buildClonePortalCommand("Evil;reboot", 6)
    }
}
