package com.bai.studio.domain.model

import com.bai.studio.ai.SecurityHttpExtensions
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttpClient base instance so all feature clients share a single
 * dispatcher, connection pool, and security interceptors.
 */
object BaiHttp {
    val baseClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(SecurityHttpExtensions.stripQueryKeyInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * Custom DNS resolver that rejects private, loopback, link-local, and multicast IPs
     * at resolution time to mitigate DNS rebinding and SSRF attacks on remote downloads.
     */
    private val publicOnlyDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val lower = hostname.lowercase()
            if (lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local")) {
                throw SecurityException("Access to local/internal host '$hostname' is blocked")
            }
            val addresses = Dns.SYSTEM.lookup(hostname)
            for (addr in addresses) {
                if (isBlockedAddress(addr)) {
                    throw SecurityException("Access to private/loopback address for '$hostname' is blocked")
                }
            }
            return addresses
        }
    }

    fun client(
        connectTimeoutSec: Long = 15,
        readTimeoutSec: Long = 30,
        writeTimeoutSec: Long = 15,
        followRedirects: Boolean = false,
        followSslRedirects: Boolean = false,
        retryOnConnectionFailure: Boolean = true,
        enforcePublicDns: Boolean = false,
        allowCleartext: Boolean = false
    ): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
        .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
        .followRedirects(followRedirects)
        .followSslRedirects(followSslRedirects)
        .retryOnConnectionFailure(retryOnConnectionFailure)
        .apply {
            if (!allowCleartext) {
                connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            }
            if (enforcePublicDns) {
                dns(publicOnlyDns)
            }
        }
        .build()

    /**
     * Read up to [maxBytes] from [body], failing fast before buffering unbounded payloads into RAM.
     */
    fun readBoundedBytes(body: ResponseBody, maxBytes: Int): ByteArray {
        val contentLength = body.contentLength()
        if (contentLength > maxBytes) {
            throw IOException("Response exceeds maximum allowed size of ${maxBytes / (1024 * 1024)} MB")
        }
        val expectedCap = if (contentLength in 1..maxBytes) contentLength.toInt() else 16 * 1024
        val buffer = ByteArrayOutputStream(expectedCap)
        val chunk = ByteArray(8192)
        var total = 0
        body.byteStream().use { stream ->
            while (true) {
                val read = stream.read(chunk)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Response exceeds maximum allowed size of ${maxBytes / (1024 * 1024)} MB")
                }
                buffer.write(chunk, 0, read)
            }
        }
        return buffer.toByteArray()
    }

    private fun isBlockedAddress(addr: InetAddress): Boolean {
        return addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isAnyLocalAddress ||
            addr.isMulticastAddress
    }

    /**
     * Validate a remote HTTPS URL and block loopback, link-local, site-local,
     * multicast, and .local/.localhost destinations (SSRF & MitM mitigation).
     */
    fun validateRemoteUrl(url: String): URI {
        val uri = try {
            URI(url.trim())
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid URL: ${e.message}")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https") {
            throw IllegalArgumentException("Only HTTPS URLs are allowed for remote downloads")
        }
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("URL must include a valid host")
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            throw SecurityException("Access to local/internal host '$host' is blocked")
        }
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (e: Exception) {
            throw IOException("Unable to resolve host '$host': ${e.message}", e)
        }
        for (addr in addresses) {
            if (isBlockedAddress(addr)) {
                throw SecurityException("Access to private/loopback address for '$host' is blocked")
            }
        }
        return uri
    }
}
