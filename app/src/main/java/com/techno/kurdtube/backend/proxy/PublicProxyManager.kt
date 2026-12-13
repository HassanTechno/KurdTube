package com.techno.kurdtube.backend.proxy

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.techno.kurdtube.backend.utils.async
import com.techno.kurdtube.backend.utils.sync
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PublicProxyManager {

    fun configure(onResult: (Result<Int>) -> Unit) {
        async {
            try {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                    throw IllegalStateException("This WebView does not support proxy settings.")
                }

                val proxies = loadProxyCandidates()
                if (proxies.isEmpty()) {
                    throw IllegalStateException("No public HTTPS-capable proxies were found.")
                }

                val proxyConfig = ProxyConfig.Builder().apply {
                    proxies.forEach { proxy ->
                        addProxyRule(proxy, ProxyConfig.MATCH_ALL_SCHEMES)
                    }
                }.build()

                ProxyController.getInstance().setProxyOverride(
                    proxyConfig,
                    Executor { command -> command.run() },
                    Runnable { sync { onResult(Result.success(proxies.size)) } }
                )
            } catch (error: Exception) {
                sync { onResult(Result.failure(error)) }
            }
        }
    }

    fun clear(onComplete: () -> Unit = {}) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            onComplete()
            return
        }

        ProxyController.getInstance().clearProxyOverride(
            Executor { command -> command.run() },
            Runnable { sync(onComplete) }
        )
    }

    /**
     * A proxy that actually reaches YouTube, reused for the whole resolve + download
     * flow. The media URLs of googlevideo are bound to the IP that resolved them, so
     * the resolution and the download have to leave through the same proxy.
     */
    @Volatile
    private var downloadProxy: Proxy? = null

    private val downloadProxyLock = Any()

    /**
     * Blocking: finds (and caches) a public proxy that can reach YouTube. Call it from a
     * worker thread, never from the main thread.
     */
    fun findDownloadProxy(): Proxy? {
        downloadProxy?.let { return it }

        synchronized(downloadProxyLock) {
            downloadProxy?.let { return it }

            // one deadline for the list download and the proxy checks together
            val deadline = System.currentTimeMillis() + TEST_DEADLINE_MS

            val candidates = loadProxyCandidates()
            if (candidates.isEmpty()) return null

            val proxy = testDownloadProxies(
                candidates.take(MAX_TESTED_PROXY_CANDIDATES),
                deadline
            )
            downloadProxy = proxy
            return proxy
        }
    }

    /** Drops the cached proxy after a failed download, so the next attempt rescans. */
    fun invalidateDownloadProxy() {
        downloadProxy = null
    }

    /**
     * Tests the candidates in parallel and returns the first one that answers within the
     * deadline. The remaining checks are cancelled as soon as one proxy works.
     */
    private fun testDownloadProxies(candidates: List<String>, deadline: Long): Proxy? {
        val executor = Executors.newFixedThreadPool(TEST_THREADS)

        try {
            val completion = ExecutorCompletionService<Proxy?>(executor)

            candidates.forEach { candidate ->
                completion.submit(Callable { testDownloadProxy(candidate) })
            }

            var remaining = candidates.size
            while (remaining > 0) {
                val wait = deadline - System.currentTimeMillis()
                if (wait <= 0) break

                val result = try {
                    completion.poll(wait, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                } ?: break

                remaining--

                val proxy = runCatching { result.get() }.getOrNull() ?: continue
                return proxy
            }
        } finally {
            // cancels the queued checks and the running ones
            executor.shutdownNow()
        }

        return null
    }

    private fun testDownloadProxy(candidate: String): Proxy? {
        val uri = try {
            URI(candidate)
        } catch (_: Exception) {
            return null
        }

        val host = uri.host ?: return null
        if (uri.port !in 1..65535) return null

        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(host, uri.port))
        val connection = try {
            (URL(TEST_URL).openConnection(proxy) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = TEST_TIMEOUT_MS
                readTimeout = TEST_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
            }
        } catch (_: Exception) {
            return null
        }

        return try {
            val responseCode = connection.responseCode
            if (responseCode in 200..399) proxy else null
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection.inputStream.close() }
            connection.disconnect()
        }
    }

    internal fun loadProxyCandidates(): List<String> {
        val listUrls = listOf(
            "https://raw.githubusercontent.com/maximilianfeix/free-proxy-list/main/https.txt",
            "https://cdn.jsdelivr.net/gh/maximilianfeix/free-proxy-list@main/https.txt"
        )

        for (listUrl in listUrls) {
            val connection = URL(listUrl).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.requestMethod = "GET"

                if (connection.responseCode !in 200..299) continue

                val candidates = connection.inputStream.bufferedReader().useLines { lines ->
                    lines.mapNotNull(::normalizeProxyUrl)
                        .distinct()
                        .take(MAX_PROXY_CANDIDATES)
                        .toList()
                }
                if (candidates.isNotEmpty()) return candidates
            } catch (_: Exception) {
                // Try the CDN mirror when the GitHub raw endpoint is unavailable.
            } finally {
                connection.disconnect()
            }
        }

        return emptyList()
    }

    private fun normalizeProxyUrl(value: String): String? {
        val candidate = value.trim()
        val uri = try {
            URI(candidate)
        } catch (_: Exception) {
            return null
        }

        if (uri.scheme !in SUPPORTED_PROXY_SCHEMES) return null
        if (uri.host.isNullOrBlank() || uri.port !in 1..65535) return null
        return "${uri.scheme}://${uri.host}:${uri.port}"
    }

    private companion object {
        const val MAX_PROXY_CANDIDATES = 20
        val SUPPORTED_PROXY_SCHEMES = setOf("http", "https")

        /** Cheap endpoint that answers 204 through a working proxy. */
        const val TEST_URL = "https://www.youtube.com/generate_204"
        const val USER_AGENT = "KurdTube"

        /** Only the first candidates of the list are tested; the rest are usually dead. */
        const val MAX_TESTED_PROXY_CANDIDATES = 16
        const val TEST_THREADS = 8
        const val TEST_TIMEOUT_MS = 6_000
        /** Upper bound for the whole scan (list download + proxy checks). */
        const val TEST_DEADLINE_MS = 20_000L
    }
}
