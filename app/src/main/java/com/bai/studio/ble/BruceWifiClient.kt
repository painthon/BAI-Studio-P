package com.bai.studio.ble

import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-speed Wi-Fi Transport Client for LilyGO T-Embed CC1101 running Bruce Firmware.
 * Handles WebSocket streaming and REST file operations when the T-Embed connects to Wi-Fi.
 */
@Singleton
class BruceWifiClient @Inject constructor() {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val httpClient = com.bai.studio.domain.model.BaiHttp.client(
        connectTimeoutSec = 5,
        readTimeoutSec = 15,
        writeTimeoutSec = 30,
        allowCleartext = true
    )

    private enum class RestCommandEndpoint {
        API_CMD,
        CM_POST,
        CM_GET
    }

    private val longTimeoutClient = com.bai.studio.domain.model.BaiHttp.client(
        connectTimeoutSec = 5,
        readTimeoutSec = 60,
        writeTimeoutSec = 30,
        allowCleartext = true
    )

    private var webSocket: WebSocket? = null
    @Volatile
    private var wsOpen: Boolean = false
    @Volatile
    private var wsCommandSupported: Boolean? = null
    @Volatile
    private var cachedCommandEndpoint: RestCommandEndpoint? = null
    private var restProbeJob: Job? = null

    private val wsCommandMutex = Mutex()
    private val wsResponseLock = Any()
    private val wsResponseBuffer = StringBuilder()
    private var pendingWsDeferred: CompletableDeferred<String>? = null
    private var wsIdleJob: Job? = null

    private val _connectionState = MutableStateFlow<WifiConnectionState>(WifiConnectionState.Disconnected)
    val connectionState: StateFlow<WifiConnectionState> = _connectionState.asStateFlow()

    private val _targetIp = MutableStateFlow<String?>(null)
    val targetIp: StateFlow<String?> = _targetIp.asStateFlow()
    private var targetPort: Int = 80

    private val _webSocketMessages = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val webSocketMessages: SharedFlow<String> = _webSocketMessages.asSharedFlow()

    val isConnected: Boolean
        get() = _connectionState.value is WifiConnectionState.Connected

    /**
     * Connect to the T-Embed Bruce device over Wi-Fi (WebSocket + HTTP REST fallback)
     */
    fun connect(ip: String, port: Int = 80) {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty() || port !in 1..65535) {
            _connectionState.value = WifiConnectionState.Error("Invalid host or port")
            return
        }
        if (_connectionState.value is WifiConnectionState.Connected &&
            _targetIp.value == cleanIp && targetPort == port) {
            return
        }

        _targetIp.value = cleanIp
        targetPort = port
        wsOpen = false
        wsCommandSupported = null
        cachedCommandEndpoint = null
        _connectionState.value = WifiConnectionState.Connecting(cleanIp)

        restProbeJob?.cancel()
        restProbeJob = scope.launch {
            delay(600L)
            if (_connectionState.value is WifiConnectionState.Connecting && _targetIp.value == cleanIp) {
                if (probeRestEndpoint(cleanIp, port)) {
                    _connectionState.value = WifiConnectionState.Connected(cleanIp)
                }
            }
        }

        val wsUrl = "ws://$cleanIp:$port/ws"
        val request = Request.Builder().url(wsUrl).build()

        webSocket?.close(1000, "Reconnecting")
        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== this@BruceWifiClient.webSocket) return
                Log.d(TAG, "Bruce Wi-Fi WebSocket connected to $cleanIp:$port")
                wsOpen = true
                restProbeJob?.cancel()
                _connectionState.value = WifiConnectionState.Connected(cleanIp)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== this@BruceWifiClient.webSocket) return
                handleWsIncomingText(text)
                scope.launch {
                    _webSocketMessages.emit(text)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== this@BruceWifiClient.webSocket) return
                wsOpen = false
                webSocket.close(1000, null)
                if (_targetIp.value == cleanIp) {
                    _connectionState.value = WifiConnectionState.Disconnected
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== this@BruceWifiClient.webSocket) return
                wsOpen = false
                Log.w(TAG, "Bruce Wi-Fi WebSocket error: ${t.message}")
                scope.launch {
                    // Support REST-only Bruce builds even when /ws isn't exposed.
                    if (_targetIp.value == cleanIp && probeRestEndpoint(cleanIp, port)) {
                        Log.i(TAG, "REST endpoint reachable on $cleanIp:$port; keeping HTTP transport active")
                        _connectionState.value = WifiConnectionState.Connected(cleanIp)
                    } else if (_targetIp.value == cleanIp) {
                        _connectionState.value = WifiConnectionState.Error(t.message ?: "Wi-Fi connection failure")
                    }
                }
            }
        })
    }

    private fun probeRestEndpoint(ip: String, port: Int): Boolean {
        return try {
            val probeUrl = HttpUrl.Builder()
                .scheme("http")
                .host(ip)
                .port(port)
                .build()
            val req = Request.Builder().url(probeUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful || resp.code in 200..404
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Disconnect Wi-Fi link
     */
    fun disconnect() {
        restProbeJob?.cancel()
        restProbeJob = null
        wsOpen = false
        wsCommandSupported = null
        cachedCommandEndpoint = null
        synchronized(wsResponseLock) {
            wsIdleJob?.cancel()
            wsIdleJob = null
            pendingWsDeferred?.cancel()
            pendingWsDeferred = null
            wsResponseBuffer.clear()
        }
        webSocket?.close(1000, "User disconnected")
        webSocket = null
        _targetIp.value = null
        _connectionState.value = WifiConnectionState.Disconnected
    }

    private fun handleWsIncomingText(text: String) {
        synchronized(wsResponseLock) {
            val deferred = pendingWsDeferred ?: return
            if (wsResponseBuffer.length + text.length > MAX_WS_BUFFER_CHARS) {
                wsIdleJob?.cancel()
                wsIdleJob = null
                deferred.complete(wsResponseBuffer.toString().trim())
                pendingWsDeferred = null
                wsResponseBuffer.clear()
                return
            }
            if (wsResponseBuffer.isNotEmpty() && !wsResponseBuffer.endsWith("\n")) {
                wsResponseBuffer.append('\n')
            }
            wsResponseBuffer.append(text)
            val accumulated = wsResponseBuffer.toString()
            val normalizedEnd = accumulated.trimEnd(' ')
            if (accumulated.contains(BruceBleConstants.DELIMITER_OK) ||
                accumulated.contains(BruceBleConstants.DELIMITER_ERR) ||
                accumulated.contains(BruceBleConstants.DELIMITER_STUDIO_OK) ||
                accumulated.contains(BruceBleConstants.DELIMITER_STUDIO_ERR) ||
                normalizedEnd.endsWith("bruce>") ||
                normalizedEnd.endsWith("\n>")
            ) {
                wsIdleJob?.cancel()
                wsIdleJob = null
                deferred.complete(accumulated.trim())
                pendingWsDeferred = null
                wsResponseBuffer.clear()
                return
            }

            wsIdleJob?.cancel()
            wsIdleJob = scope.launch {
                delay(WS_RESPONSE_SETTLE_MS)
                synchronized(wsResponseLock) {
                    val active = pendingWsDeferred
                    if (active != null && !active.isCompleted) {
                        active.complete(wsResponseBuffer.toString().trim())
                        pendingWsDeferred = null
                        wsResponseBuffer.clear()
                    }
                }
            }
        }
    }

    private fun buildEndpointUrl(ip: String, vararg segments: String, pathParam: String? = null): HttpUrl {
        val builder = HttpUrl.Builder()
            .scheme("http")
            .host(ip)
            .port(targetPort)
        for (segment in segments) {
            builder.addPathSegment(segment)
        }
        if (pathParam != null) {
            builder.addQueryParameter("path", pathParam)
        }
        return builder.build()
    }

    /**
     * Fast binary file upload via HTTP REST (10-20x faster than BLE)
     */
    suspend fun uploadFile(path: String, content: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        val ip = _targetIp.value ?: return@withContext Result.failure(IllegalStateException("Wi-Fi not connected"))
        val url = buildEndpointUrl(ip, "api", "fs", "write", pathParam = path)
        val body = content.toRequestBody("application/octet-stream".toMediaType())
        val request = Request.Builder().url(url).post(body).build()

        try {
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(Unit)
                } else {
                    Result.failure(IOException("Upload failed with HTTP ${response.code}"))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fast file read via HTTP REST
     */
    suspend fun readFile(path: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        val ip = _targetIp.value ?: return@withContext Result.failure(IllegalStateException("Wi-Fi not connected"))
        val url = buildEndpointUrl(ip, "api", "fs", "read", pathParam = path)
        val request = Request.Builder().url(url).get().build()

        try {
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body
                    val bytes = if (body != null) {
                        com.bai.studio.domain.model.BaiHttp.readBoundedBytes(body, MAX_WIFI_RESPONSE_BYTES)
                    } else {
                        ByteArray(0)
                    }
                    Result.success(bytes)
                } else {
                    Result.failure(IOException("Read failed with HTTP ${response.code}"))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fast command execution via persistent WebSocket (when supported) or cached HTTP REST endpoint.
     */
    suspend fun executeCommand(command: String, timeoutMs: Long = 8000L): Result<String> = withContext(Dispatchers.IO) {
        val ip = _targetIp.value ?: return@withContext Result.failure(IllegalStateException("Wi-Fi not connected"))
        val boundedMs = timeoutMs.coerceIn(1_000L, 60_000L)

        // 1. Fast path: reuse already-open WebSocket when supported
        if (wsOpen && wsCommandSupported != false) {
            val wsResult = tryExecuteOverWebSocket(command, boundedMs)
            if (wsResult != null) {
                wsCommandSupported = true
                return@withContext Result.success(wsResult)
            }
            if (wsCommandSupported == null) {
                wsCommandSupported = false
            }
        }

        // 2. REST path: reuse cached clients without per-call builder allocation
        val callClient = if (boundedMs <= 15_000L) httpClient else longTimeoutClient

        val endpoints = cachedCommandEndpoint?.let { cached ->
            listOf(cached) + RestCommandEndpoint.values().filter { it != cached }
        } ?: RestCommandEndpoint.values().toList()

        var lastError: Exception? = null
        for (endpoint in endpoints) {
            try {
                val request = buildRestCommandRequest(ip, endpoint, command)
                callClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        cachedCommandEndpoint = endpoint
                        val body = response.body
                        val output = if (body != null) {
                            String(
                                com.bai.studio.domain.model.BaiHttp.readBoundedBytes(body, MAX_WIFI_RESPONSE_BYTES),
                                Charsets.UTF_8
                            )
                        } else {
                            ""
                        }
                        return@withContext Result.success(output)
                    }
                    lastError = IOException("Command failed with HTTP ${response.code}")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }

        Result.failure(lastError ?: IOException("Wi-Fi command failed"))
    }

    private suspend fun tryExecuteOverWebSocket(command: String, timeoutMs: Long): String? {
        val ws = webSocket ?: return null
        return wsCommandMutex.withLock {
            val deferred = CompletableDeferred<String>()
            synchronized(wsResponseLock) {
                wsIdleJob?.cancel()
                wsIdleJob = null
                wsResponseBuffer.clear()
                pendingWsDeferred = deferred
            }
            val sent = runCatching { ws.send(command) }.getOrDefault(false)
            if (!sent) {
                synchronized(wsResponseLock) {
                    pendingWsDeferred = null
                    wsResponseBuffer.clear()
                }
                return@withLock null
            }

            val probeTimeout = if (wsCommandSupported == true) {
                timeoutMs
            } else {
                minOf(timeoutMs, WS_FIRST_PROBE_TIMEOUT_MS)
            }
            val output = withTimeoutOrNull(probeTimeout) { deferred.await() }
            if (output == null) {
                synchronized(wsResponseLock) {
                    wsIdleJob?.cancel()
                    wsIdleJob = null
                    pendingWsDeferred = null
                    wsResponseBuffer.clear()
                }
            }
            output
        }
    }

    private fun buildRestCommandRequest(
        ip: String,
        endpoint: RestCommandEndpoint,
        command: String
    ): Request {
        return when (endpoint) {
            RestCommandEndpoint.API_CMD -> {
                val url = buildEndpointUrl(ip, "api", "cmd")
                val body = command.toRequestBody("text/plain".toMediaType())
                Request.Builder().url(url).post(body).build()
            }
            RestCommandEndpoint.CM_POST -> {
                val cmUrl = HttpUrl.Builder()
                    .scheme("http")
                    .host(ip)
                    .port(targetPort)
                    .addPathSegment("cm")
                    .build()
                val formBody = FormBody.Builder().add("cmnd", command).build()
                Request.Builder().url(cmUrl).post(formBody).build()
            }
            RestCommandEndpoint.CM_GET -> {
                val cmGetUrl = HttpUrl.Builder()
                    .scheme("http")
                    .host(ip)
                    .port(targetPort)
                    .addPathSegment("cm")
                    .addQueryParameter("cmnd", command)
                    .build()
                Request.Builder().url(cmGetUrl).get().build()
            }
        }
    }

    companion object {
        private const val TAG = "BruceWifiClient"
        private const val WS_FIRST_PROBE_TIMEOUT_MS = 350L
        private const val WS_RESPONSE_SETTLE_MS = 120L
        private const val MAX_WS_BUFFER_CHARS = 128 * 1024
        private const val MAX_WIFI_RESPONSE_BYTES = 4 * 1024 * 1024
    }
}

sealed class WifiConnectionState {
    object Disconnected : WifiConnectionState()
    data class Connecting(val ip: String) : WifiConnectionState()
    data class Connected(val ip: String) : WifiConnectionState()
    data class Error(val message: String) : WifiConnectionState()
}
