package io.github.romanvht.byedpi.utility

import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext

enum class CheckStatus {
    OK,
    THROTTLED_16KB,
    TIMEOUT,
    RESET,
    ERROR,
}

data class SiteProbeResult(
    val site: String,
    val status: CheckStatus,
    val latencyMs: Long,
    val bytesRead: Long,
    val throughputKbps: Long,
)

class SiteCheckUtils(
    private val proxyIp: String,
    private val proxyPort: Int,
) {
    companion object {
        private const val TAG = "SiteChecker"
        const val STREAMING_CHECK_BYTES = 65536L
        private const val MAX_FALLBACK_BYTES = 1024L * 1024L
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val STREAMING_SENSITIVE_PATTERNS = listOf(
            "googlevideo.com",
            "youtube.com",
            "youtu.be",
            "ytimg.com",
            "cloudflare",
            "discord",
        )

        fun isStreamingThrottleCandidate(site: String): Boolean {
            val lower = site.lowercase()
            return STREAMING_SENSITIVE_PATTERNS.any { pattern -> lower.contains(pattern) }
        }

        internal fun computeThroughputKbps(bytesRead: Long, elapsedMs: Long): Long {
            if (bytesRead <= 0L || elapsedMs <= 0L) return 0L
            return (bytesRead * 8L) / elapsedMs
        }

        internal fun isResetLikeException(error: Throwable): Boolean {
            if (error is SocketTimeoutException) return false
            if (error is ConnectException || error is EOFException || error is SocketException) {
                return true
            }
            val msg = error.message?.lowercase().orEmpty()
            if (error is SSLException) {
                return msg.contains("reset") ||
                    msg.contains("closed") ||
                    msg.contains("eof") ||
                    msg.contains("broken pipe") ||
                    msg.contains("abort") ||
                    msg.contains("handshake")
            }
            return msg.contains("connection reset") ||
                msg.contains("broken pipe") ||
                msg.contains("unexpected end of file") ||
                msg.contains("connection abort")
        }

        internal fun classifyConnectionException(error: Exception): CheckStatus = when {
            error is SocketTimeoutException -> CheckStatus.TIMEOUT
            isResetLikeException(error) -> CheckStatus.RESET
            else -> CheckStatus.ERROR
        }

        internal fun classifyTransferResult(
            bytesRead: Long,
            declaredLength: Long,
            targetLimit: Long,
            readException: IOException?,
            streamingCheck: Boolean,
        ): CheckStatus {
            if (readException != null) {
                if (streamingCheck && bytesRead > 0L && bytesRead < STREAMING_CHECK_BYTES) {
                    return CheckStatus.THROTTLED_16KB
                }
                return classifyConnectionException(readException)
            }
            if (declaredLength > 0L && bytesRead < targetLimit) {
                return if (streamingCheck && bytesRead > 0L && bytesRead < STREAMING_CHECK_BYTES) {
                    CheckStatus.THROTTLED_16KB
                } else {
                    CheckStatus.RESET
                }
            }
            return CheckStatus.OK
        }
    }

    suspend fun checkSitesAsync(
        sites: List<String>,
        requestsCount: Int,
        requestTimeout: Long,
        concurrentRequests: Int = 20,
        fullLog: Boolean,
        onSiteChecked: (suspend (String, Int, Int, Long) -> Unit)? = null,
    ): List<Pair<String, Int>> {
        val semaphore = Semaphore(concurrentRequests.coerceAtLeast(1))
        return withContext(Dispatchers.IO) {
            sites.map { site ->
                async {
                    semaphore.withPermit {
                        val (successCount, totalLatencyMs) = checkSiteAccess(site, requestsCount, requestTimeout)
                        coroutineContext.ensureActive()
                        if (fullLog) {
                            onSiteChecked?.invoke(site, successCount, requestsCount, totalLatencyMs)
                        }
                        site to successCount
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun probeSitesDetailed(
        sites: List<String>,
        timeoutSec: Long,
        concurrentRequests: Int = 8,
        streamingThrottleCheck: Boolean = true,
    ): List<SiteProbeResult> {
        val semaphore = Semaphore(concurrentRequests.coerceAtLeast(1))
        return withContext(Dispatchers.IO) {
            sites.map { site ->
                async {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        probeSiteOnce(site, timeoutSec, streamingThrottleCheck)
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun checkSiteAccess(
        site: String,
        requestsCount: Int,
        timeout: Long,
    ): Pair<Int, Long> = withContext(Dispatchers.IO) {
        var responseCount = 0
        var totalLatencyMs = 0L

        repeat(requestsCount) { attempt ->
            coroutineContext.ensureActive()
            Log.i(TAG, "Attempt ${attempt + 1}/$requestsCount for $site")
            val result = probeSiteOnce(site, timeout, streamingThrottleCheck = true)
            if (result.status == CheckStatus.OK) {
                responseCount++
                totalLatencyMs += result.latencyMs
            }
        }

        responseCount to totalLatencyMs
    }

    private suspend fun probeSiteOnce(
        site: String,
        timeoutSec: Long,
        streamingThrottleCheck: Boolean,
    ): SiteProbeResult = withContext(Dispatchers.IO) {
        val formattedUrl = if (site.startsWith("http://") || site.startsWith("https://")) {
            site
        } else {
            "https://$site"
        }

        val url = try {
            URL(formattedUrl)
        } catch (_: Exception) {
            Log.e(TAG, "Invalid URL: $formattedUrl")
            return@withContext SiteProbeResult(site, CheckStatus.ERROR, 0L, 0L, 0L)
        }

        val doStreamingCheck = streamingThrottleCheck || isStreamingThrottleCandidate(site)
        val timeoutMs = (timeoutSec.coerceAtLeast(1L) * 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(proxyIp, proxyPort))

        var connection: HttpURLConnection? = null
        val startedAt = System.nanoTime()
        val totalDeadlineNs = startedAt + timeoutMs.toLong() * 2_000_000L

        try {
            coroutineContext.ensureActive()
            connection = url.openConnection(proxy) as HttpURLConnection
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Connection", "close")
            connection.setRequestProperty("User-Agent", BROWSER_USER_AGENT)
            if (doStreamingCheck) {
                connection.setRequestProperty("Accept-Encoding", "identity")
            }

            val responseCode = connection.responseCode
            val declaredLength = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                connection.contentLengthLong
            } else {
                connection.contentLength.toLong()
            }

            val targetLimit = if (doStreamingCheck) {
                if (declaredLength > 0L) minOf(declaredLength, STREAMING_CHECK_BYTES) else STREAMING_CHECK_BYTES
            } else {
                if (declaredLength > 0L) minOf(declaredLength, MAX_FALLBACK_BYTES) else MAX_FALLBACK_BYTES
            }

            var actualLength = 0L
            var readException: IOException? = null
            try {
                val inputStream = if (responseCode in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }
                if (inputStream != null) {
                    inputStream.use { stream ->
                        val buffer = ByteArray(8192)
                        while (actualLength < targetLimit) {
                            coroutineContext.ensureActive()
                            if (System.nanoTime() > totalDeadlineNs) {
                                throw SocketTimeoutException("Transfer exceeded total timeout")
                            }
                            val remaining = targetLimit - actualLength
                            val toRead = if (remaining > buffer.size) buffer.size else remaining.toInt()
                            val n = stream.read(buffer, 0, toRead)
                            if (n == -1) break
                            actualLength += n
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (ioe: IOException) {
                readException = ioe
                Log.w(TAG, "Stream read failed for $site after $actualLength bytes: ${ioe.message}")
            }

            val elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
            val status = classifyTransferResult(
                bytesRead = actualLength,
                declaredLength = declaredLength,
                targetLimit = targetLimit,
                readException = readException,
                streamingCheck = doStreamingCheck,
            )
            val throughputKbps = computeThroughputKbps(actualLength, elapsedMs)

            if (status == CheckStatus.OK) {
                Log.i(
                    TAG,
                    "Response for $site: $responseCode, Declared: $declaredLength, Actual: $actualLength, Time: ${elapsedMs}ms, Speed: ${throughputKbps}kbps"
                )
            } else {
                Log.w(
                    TAG,
                    "Probe failed ($status) for $site, Declared: $declaredLength, Actual: $actualLength, Time: ${elapsedMs}ms"
                )
            }

            SiteProbeResult(
                site = site,
                status = status,
                latencyMs = elapsedMs,
                bytesRead = actualLength,
                throughputKbps = throughputKbps,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
            val status = classifyConnectionException(e)
            Log.e(TAG, "Error accessing $site ($status): ${e.message}")
            SiteProbeResult(
                site = site,
                status = status,
                latencyMs = elapsedMs,
                bytesRead = 0L,
                throughputKbps = 0L,
            )
        } finally {
            connection?.disconnect()
        }
    }
}
