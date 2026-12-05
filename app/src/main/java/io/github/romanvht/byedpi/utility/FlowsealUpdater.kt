package io.github.romanvht.byedpi.utility

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Downloads and applies the latest Flowseal zapret-discord-youtube domain lists
 * (`list-google.txt`, `list-general.txt`) and `.bin` fake payload blobs.
 */
object FlowsealUpdater {
    private const val TAG = "FlowsealUpdater"

    const val BASE_RAW_URL = "https://raw.githubusercontent.com/Flowseal/zapret-discord-youtube/main"
    const val LIST_GOOGLE_PATH = "lists/list-google.txt"
    const val LIST_GENERAL_PATH = "lists/list-general.txt"
    const val LIST_ID_GOOGLE = "flowseal_google"
    const val LIST_ID_GENERAL = "flowseal_general"
    const val MAX_BLOB_SIZE_BYTES = 16 * 1024
    const val MAX_LIST_SIZE_BYTES = 2 * 1024 * 1024

    private const val BLOBS_FILES_DIR = "blobs"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_CONCURRENT_DOWNLOADS = 4
    private const val USER_AGENT = "ByeByeDPI-Updater/3.0"

    private val updateLock = Any()

    data class UpdateResult(
        val success: Boolean,
        val googleDomains: Int,
        val generalDomains: Int,
        val blobsUpdated: Int,
        val error: String? = null,
    )

    private sealed class FetchResult {
        data class Ok(val bytes: ByteArray) : FetchResult()
        data object NotFound : FetchResult()
        data class Error(val message: String) : FetchResult()
    }

    /**
     * Parses a raw Flowseal/zapret domain list into clean, lowercased, deduplicated hostnames.
     * Strips UTF-8 BOM, comments (`#`, `//`, `;`, `!`), inline `#` comments, zapret `^` anchors,
     * trailing dots, and blank/invalid lines while preserving insertion order.
     */
    fun parseFlowsealDomainList(raw: String): List<String> {
        val domains = LinkedHashSet<String>()
        for (rawLine in raw.lineSequence()) {
            var line = rawLine.removePrefix("\uFEFF").trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#") || line.startsWith("//") || line.startsWith(";") || line.startsWith("!")) {
                continue
            }
            val inlineComment = line.indexOf('#')
            if (inlineComment >= 0) {
                line = line.substring(0, inlineComment).trim()
            }
            line = line.trim().trim('^').trim().trimEnd('.')
            if (line.isEmpty()) continue
            if (line.any { it.isWhitespace() } || line.contains('/') || line.contains('\\')) {
                continue
            }
            domains.add(line.lowercase(Locale.ROOT))
        }
        return domains.toList()
    }

    /**
     * Fetches the latest Flowseal domain lists and `.bin` fake payloads, updating [DomainListUtils]
     * and atomically writing validated blobs (<= 16 KB) into `File(context.filesDir, "blobs")`.
     *
     * When [proxyHost] and [proxyPort] are supplied, requests try SOCKS5 first (or direct first if
     * [preferDirect] is true) and automatically fall back to the other transport on failure.
     */
    suspend fun update(
        context: Context,
        proxyHost: String? = null,
        proxyPort: Int? = null,
        preferDirect: Boolean = false,
        onProgress: ((completed: Int, total: Int, label: String) -> Unit)? = null,
    ): UpdateResult = withContext(Dispatchers.IO) {
        val socksProxy = buildSocksProxy(proxyHost, proxyPort)
        val initialOrder = when {
            socksProxy == null -> listOf(Proxy.NO_PROXY)
            preferDirect -> listOf(Proxy.NO_PROXY, socksProxy)
            else -> listOf(socksProxy, Proxy.NO_PROXY)
        }
        val preferredProxy = AtomicReference<Proxy?>(null)

        val blobNames = BlobUtils.aliases.values.distinct()
        val totalSteps = 2 + blobNames.size
        val completedSteps = AtomicInteger(0)

        val errors = mutableListOf<String>()
        var googleDomainsCount = 0
        var generalDomainsCount = 0

        // Ensure bundled lists/blobs are initialized before overwriting so sync won't clobber updates.
        try {
            val allLists = DomainListUtils.getAllLists(context)
            if (allLists.none { it.id == LIST_ID_GOOGLE } || allLists.none { it.id == LIST_ID_GENERAL }) {
                DomainListUtils.syncLists(context)
            }
            BlobUtils.syncBlobs(context)
        } catch (e: Throwable) {
            safeLogW("Pre-sync warning: ${e.message}")
        }

        // 1. Fetch Flowseal Google list.
        currentCoroutineContext().ensureActive()
        val googleFetch = fetchWithFallback(
            url = "$BASE_RAW_URL/$LIST_GOOGLE_PATH",
            maxBytes = MAX_LIST_SIZE_BYTES,
            initialOrder = initialOrder,
            preferredProxy = preferredProxy,
        )
        currentCoroutineContext().ensureActive()
        when (googleFetch) {
            is FetchResult.Ok -> {
                val parsed = parseFlowsealDomainList(String(googleFetch.bytes, StandardCharsets.UTF_8))
                if (parsed.isNotEmpty()) {
                    synchronized(updateLock) {
                        upsertDomainList(context, LIST_ID_GOOGLE, "Flowseal_google", parsed)
                    }
                    googleDomainsCount = parsed.size
                } else {
                    errors.add("list-google.txt was empty after parsing")
                }
            }
            is FetchResult.NotFound -> errors.add("list-google.txt not found (HTTP 404)")
            is FetchResult.Error -> errors.add("list-google.txt: ${googleFetch.message}")
        }
        onProgress?.invoke(completedSteps.incrementAndGet(), totalSteps, LIST_GOOGLE_PATH)

        // 2. Fetch Flowseal General list.
        currentCoroutineContext().ensureActive()
        val generalFetch = fetchWithFallback(
            url = "$BASE_RAW_URL/$LIST_GENERAL_PATH",
            maxBytes = MAX_LIST_SIZE_BYTES,
            initialOrder = initialOrder,
            preferredProxy = preferredProxy,
        )
        currentCoroutineContext().ensureActive()
        when (generalFetch) {
            is FetchResult.Ok -> {
                val parsed = parseFlowsealDomainList(String(generalFetch.bytes, StandardCharsets.UTF_8))
                if (parsed.isNotEmpty()) {
                    synchronized(updateLock) {
                        upsertDomainList(context, LIST_ID_GENERAL, "Flowseal_general", parsed)
                    }
                    generalDomainsCount = parsed.size
                } else {
                    errors.add("list-general.txt was empty after parsing")
                }
            }
            is FetchResult.NotFound -> errors.add("list-general.txt not found (HTTP 404)")
            is FetchResult.Error -> errors.add("list-general.txt: ${generalFetch.message}")
        }
        onProgress?.invoke(completedSteps.incrementAndGet(), totalSteps, LIST_GENERAL_PATH)

        // Fast-fail if both list requests failed with network errors and no transport reached GitHub.
        if (googleFetch is FetchResult.Error && generalFetch is FetchResult.Error && preferredProxy.get() == null) {
            return@withContext UpdateResult(
                success = false,
                googleDomains = 0,
                generalDomains = 0,
                blobsUpdated = 0,
                error = errors.joinToString("; "),
            )
        }

        // 3. Fetch .bin fake payloads with bounded concurrency.
        val blobsDir = File(context.filesDir, BLOBS_FILES_DIR)
        val blobsUpdated = AtomicInteger(0)
        val semaphore = Semaphore(MAX_CONCURRENT_DOWNLOADS)

        coroutineScope {
            blobNames.map { blobName ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        if (isSafeFileName(blobName)) {
                            val fetch = fetchWithFallback(
                                url = "$BASE_RAW_URL/bin/$blobName",
                                maxBytes = MAX_BLOB_SIZE_BYTES,
                                initialOrder = initialOrder,
                                preferredProxy = preferredProxy,
                            )
                            currentCoroutineContext().ensureActive()
                            when (fetch) {
                                is FetchResult.Ok -> {
                                    if (fetch.bytes.isNotEmpty() && fetch.bytes.size <= MAX_BLOB_SIZE_BYTES) {
                                        try {
                                            writeFileAtomically(File(blobsDir, blobName), fetch.bytes)
                                            blobsUpdated.incrementAndGet()
                                        } catch (e: IOException) {
                                            safeLogW("Failed writing blob $blobName: ${e.message}")
                                        }
                                    }
                                }
                                is FetchResult.NotFound -> {
                                    // Fork-specific blobs may not exist in upstream Flowseal repo.
                                }
                                is FetchResult.Error -> {
                                    safeLogW("Failed fetching blob $blobName: ${fetch.message}")
                                }
                            }
                        }
                        onProgress?.invoke(completedSteps.incrementAndGet(), totalSteps, blobName)
                    }
                }
            }.awaitAll()
        }

        val updatedBlobCount = blobsUpdated.get()
        val anyUpdated = googleDomainsCount > 0 || generalDomainsCount > 0 || updatedBlobCount > 0
        val errorSummary = errors.takeIf { it.isNotEmpty() }?.joinToString("; ")

        UpdateResult(
            success = anyUpdated && (googleDomainsCount > 0 || generalDomainsCount > 0),
            googleDomains = googleDomainsCount,
            generalDomains = generalDomainsCount,
            blobsUpdated = updatedBlobCount,
            error = if (anyUpdated && errors.isEmpty()) null else errorSummary,
        )
    }

    private fun buildSocksProxy(proxyHost: String?, proxyPort: Int?): Proxy? {
        val host = proxyHost?.trim().orEmpty()
        if (host.isEmpty() || proxyPort == null || proxyPort !in 1..65535) return null
        return Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, proxyPort))
    }

    private suspend fun fetchWithFallback(
        url: String,
        maxBytes: Int,
        initialOrder: List<Proxy>,
        preferredProxy: AtomicReference<Proxy?>,
    ): FetchResult {
        val preferred = preferredProxy.get()
        val candidates = if (preferred != null && initialOrder.contains(preferred)) {
            listOf(preferred) + initialOrder.filter { it !== preferred }
        } else {
            initialOrder
        }

        var lastError = "Connection failed"
        for (proxy in candidates) {
            currentCoroutineContext().ensureActive()
            when (val res = fetchSingle(url, maxBytes, proxy)) {
                is FetchResult.Ok -> {
                    preferredProxy.compareAndSet(null, proxy)
                    if (preferredProxy.get() !== proxy) {
                        preferredProxy.set(proxy)
                    }
                    return res
                }
                is FetchResult.NotFound -> {
                    preferredProxy.compareAndSet(null, proxy)
                    return res
                }
                is FetchResult.Error -> {
                    lastError = res.message
                }
            }
        }
        return FetchResult.Error(lastError)
    }

    private fun fetchSingle(url: String, maxBytes: Int, proxy: Proxy): FetchResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
            }

            val code = conn.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val contentLen = conn.contentLength
                    if (contentLen > maxBytes) {
                        return FetchResult.Error("Content-Length $contentLen exceeds limit $maxBytes")
                    }
                    val bytes = conn.inputStream.use { readBounded(it, maxBytes) }
                    FetchResult.Ok(bytes)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> FetchResult.NotFound
                else -> FetchResult.Error("HTTP $code")
            }
        } catch (e: IOException) {
            FetchResult.Error(e.message ?: e.javaClass.simpleName)
        } catch (e: Throwable) {
            FetchResult.Error(e.message ?: e.javaClass.simpleName)
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    @Throws(IOException::class)
    private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("Payload exceeds safety limit of $maxBytes bytes")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun upsertDomainList(
        context: Context,
        id: String,
        defaultName: String,
        domains: List<String>,
    ) {
        val all = DomainListUtils.getAllLists(context).toMutableList()
        val idx = all.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val existing = all[idx]
            all[idx] = existing.copy(
                domains = domains,
                isDeleted = false,
                isActive = if (existing.isDeleted) true else existing.isActive,
                isModified = existing.isBuiltIn,
            )
            DomainListUtils.saveLists(context, all)
        } else {
            DomainListUtils.addList(context, defaultName, domains)
        }
    }

    @Throws(IOException::class)
    internal fun writeFileAtomically(target: File, data: ByteArray) {
        val parent = target.parentFile ?: throw IOException("Missing parent directory for ${target.path}")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Failed to create directory: ${parent.absolutePath}")
        }
        val tmp = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        try {
            tmp.outputStream().use { fos ->
                fos.write(data)
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: IOException) {
                    // Some virtual filesystems do not support fsync; ignore cleanly.
                }
            }
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) {
                    throw IOException("Failed to remove existing target file: ${target.name}")
                }
                if (!tmp.renameTo(target)) {
                    throw IOException("Failed to move temp file into place: ${target.name}")
                }
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    private fun isSafeFileName(name: String): Boolean {
        return name.isNotBlank() &&
            !name.contains('/') &&
            !name.contains('\\') &&
            !name.contains("..")
    }

    private fun safeLogW(msg: String) {
        try {
            Log.w(TAG, msg)
        } catch (_: Throwable) {
        }
    }
}
