package com.bai.studio.ble

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.bai.studio.data.db.DeviceType
import com.bai.studio.data.repository.DeviceRepository
import com.bai.studio.domain.model.BaiJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Native Android WifiManager scanner for 2.4 GHz / 5 GHz / 6 GHz AP recon
 * on the phone radio, complementing the LilyGO T-Embed ESP32-S3 Wi-Fi scan.
 */
@Singleton
class AndroidWifiScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceRepository: DeviceRepository,
    private val bruceProtocol: BruceProtocol
) {
    suspend fun scanWifiNetworks(): Result<List<WiFiNetwork>> = withContext(Dispatchers.IO) {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return@withContext Result.failure(IllegalStateException("Android WifiManager unavailable"))

        if (!wifiManager.isWifiEnabled) {
            return@withContext Result.failure(IllegalStateException("Phone Wi-Fi is turned off"))
        }

        val hasLocation = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasNearbyWifi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
        if (!hasLocation && !hasNearbyWifi) {
            return@withContext Result.failure(IllegalStateException("Location or Nearby Wi-Fi permission required"))
        }

        val triggerResult = awaitWifiScanBroadcast(wifiManager)
        val rawResults = runCatching { wifiManager.scanResults.orEmpty() }.getOrElse {
            return@withContext Result.failure(IllegalStateException("Unable to read Android Wi-Fi scan results: ${it.message}"))
        }

        if (rawResults.isEmpty() && !triggerResult) {
            return@withContext Result.failure(
                IllegalStateException("Android Wi-Fi scan throttled or returned 0 APs (enable Wi-Fi & Location)")
            )
        }

        val networks = rawResults
            .filter { !it.BSSID.isNullOrBlank() }
            .distinctBy { it.BSSID.uppercase() }
            .map { sr ->
                val bssid = sr.BSSID.uppercase()
                val ssid = extractSsid(sr).ifBlank { "<hidden>" }
                val channel = frequencyToChannel(sr.frequency)
                val rssi = sr.level.coerceIn(-120, 0)
                val enc = parseCapabilities(sr.capabilities)
                WiFiNetwork(
                    ssid = ssid,
                    bssid = bssid,
                    channel = channel,
                    rssi = rssi,
                    encryption = enc
                )
            }
            .sortedByDescending { it.rssi }

        if (networks.isNotEmpty()) {
            bruceProtocol.updateDiscoveredWifiNetworks(networks)
            networks.forEach { net ->
                runCatching {
                    val freqHz = channelToFrequencyHz(net.channel)
                    deviceRepository.recordDevice(
                        identifier = net.bssid,
                        name = net.ssid,
                        type = DeviceType.WIFI,
                        rssi = net.rssi,
                        frequency = freqHz,
                        metadata = """{"source":"android_wifi","channel":${net.channel},"encryption":${BaiJson.default.encodeToString(JsonPrimitive(net.encryption))}}"""
                    )
                }
            }
        }

        Result.success(networks)
    }

    private suspend fun awaitWifiScanBroadcast(wifiManager: WifiManager): Boolean {
        val result = withTimeoutOrNull(4_500L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        runCatching { context.unregisterReceiver(this) }
                        val updated = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
                        if (cont.isActive) cont.resume(updated)
                    }
                }
                val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    context.registerReceiver(receiver, filter)
                }
                cont.invokeOnCancellation {
                    runCatching { context.unregisterReceiver(receiver) }
                }
                @Suppress("DEPRECATION")
                val started = runCatching { wifiManager.startScan() }.getOrDefault(false)
                if (!started && cont.isActive) {
                    runCatching { context.unregisterReceiver(receiver) }
                    cont.resume(false)
                }
            }
        }
        return result ?: false
    }

    @Suppress("DEPRECATION")
    private fun extractSsid(sr: ScanResult): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            sr.wifiSsid?.toString()?.removeSurrounding("\"")?.trim().orEmpty()
        } else {
            sr.SSID?.trim().orEmpty()
        }
    }

    private fun parseCapabilities(caps: String?): String {
        val upper = caps.orEmpty().uppercase()
        return when {
            upper.contains("SAE") || upper.contains("WPA3") -> "WPA3"
            upper.contains("WPA2") -> "WPA2"
            upper.contains("WPA") -> "WPA"
            upper.contains("WEP") -> "WEP"
            upper.contains("OWE") -> "OWE"
            else -> "OPEN"
        }
    }

    private fun frequencyToChannel(freqMhz: Int): Int {
        return when {
            freqMhz == 2484 -> 14
            freqMhz in 2412..2472 -> ((freqMhz - 2412) / 5) + 1
            freqMhz in 5180..5885 -> ((freqMhz - 5000) / 5)
            freqMhz in 5955..7115 -> ((freqMhz - 5950) / 5)
            else -> 1
        }.coerceIn(1, 233)
    }

    private fun channelToFrequencyHz(channel: Int): Long {
        return when {
            channel == 14 -> 2_484_000_000L
            channel in 1..13 -> (2407L + channel * 5L) * 1_000_000L
            else -> (5000L + channel * 5L) * 1_000_000L
        }
    }
}
