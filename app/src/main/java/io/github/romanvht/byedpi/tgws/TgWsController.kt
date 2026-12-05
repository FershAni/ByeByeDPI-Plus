package io.github.romanvht.byedpi.tgws

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.utility.ClipboardUtils
import io.github.romanvht.byedpi.utility.getPreferences
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TgWsController {
    private const val TAG = "TgWsController"
    const val DEFAULT_PORT = 1443
    val CANDIDATE_PORTS = listOf(1443, 1082, 1444, 1445, 1083, 1084)
    const val DEFAULT_DC_IPS = "1:149.154.175.50,2:149.154.167.51,3:149.154.175.100,4:149.154.167.91"
    const val CACHE_DIR_NAME = "tgws_cache"
    const val NATIVE_LOG_NAME = "tgws-native.log"
    const val ACTIVE_DOMAIN_FILE = "cfproxy-active-domain.txt"

    const val PREF_AUTOSTART = "tg_ws_autostart"
    const val PREF_CF_ENABLED = "tg_ws_cf_enabled"
    const val PREF_DISABLE_SECURE = "tg_ws_disable_secure"
    const val PREF_CF_DOMAIN = "tg_ws_cf_domain"
    const val PREF_CF_WORKER_DOMAINS = "tg_ws_cf_worker_domains"
    const val PREF_FAKETLS_DOMAIN = "tg_ws_faketls_domain"
    const val PREF_POOL_SIZE = "tg_ws_pool_size"
    const val PREF_BUFFER_KB = "tg_ws_buffer_kb"
    const val PREF_SECRET = "tg_ws_secret"
    const val PREF_VERBOSE = "tg_ws_verbose"

    private val HEX_32 = Regex("^[0-9a-f]{32}$")
    private val secureRandom = SecureRandom()

    fun isAvailable(): Boolean = TgWsNativeProxy.isAvailable()

    fun isAutoStartEnabled(context: Context): Boolean =
        context.getPreferences().getBoolean(PREF_AUTOSTART, false)

    fun ensureSecret(prefs: SharedPreferences): String {
        val existing = prefs.getString(PREF_SECRET, "")?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (HEX_32.matches(existing)) return existing
        val generated = generateSecretHex()
        prefs.edit { putString(PREF_SECRET, generated) }
        return generated
    }

    fun regenerateSecret(prefs: SharedPreferences): String {
        val generated = generateSecretHex()
        prefs.edit { putString(PREF_SECRET, generated) }
        return generated
    }

    fun generateSecretHex(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(32)
        for (b in bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun buildFullSecret(secretHex: String, fakeTlsDomain: String): String {
        val cleanSecret = secretHex.trim().lowercase(Locale.ROOT)
        val domain = fakeTlsDomain.trim()
        if (domain.isEmpty()) return "dd$cleanSecret"
        val domainHex = buildString(domain.length * 2) {
            for (b in domain.toByteArray(Charsets.UTF_8)) {
                append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
            }
        }
        return "ee$cleanSecret$domainHex"
    }

    fun buildProxyUri(port: Int = DEFAULT_PORT, fullSecret: String): String =
        "tg://proxy?server=127.0.0.1&port=$port&secret=$fullSecret"

    fun isPortAvailable(port: Int, host: String = "127.0.0.1"): Boolean {
        return try {
            ServerSocket().use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(InetAddress.getByName(host), port))
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun selectCandidatePorts(preferred: Int = DEFAULT_PORT): List<Int> {
        val ordered = LinkedHashSet<Int>()
        if (preferred in 1024..65535) ordered.add(preferred)
        ordered.addAll(CANDIDATE_PORTS)
        return ordered.toList()
    }

    fun start(context: Context) {
        if (!isAvailable()) {
            val detail = TgWsNativeProxy.lastLoadError?.let { " ($it)" }.orEmpty()
            val msg = context.getString(R.string.tg_ws_unsupported_abi) + detail
            appendAppLog(context, "start rejected: $msg")
            TgWsProxyService.reportFailure(msg)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            return
        }
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, TgWsProxyService::class.java).apply {
            action = TgWsProxyService.ACTION_START
        }
        appendAppLog(appCtx, "start requested via startForegroundService")
        TgWsProxyService.markStarting()
        try {
            ContextCompat.startForegroundService(appCtx, intent)
        } catch (t: Throwable) {
            val msg = "Service start error: ${t.javaClass.simpleName}: ${t.message ?: "unknown"}"
            Log.e(TAG, msg, t)
            appendAppLog(appCtx, msg)
            TgWsProxyService.reportFailure(msg)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    fun stop(context: Context) {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, TgWsProxyService::class.java).apply {
            action = TgWsProxyService.ACTION_STOP
        }
        try {
            appCtx.startService(intent)
        } catch (_: Exception) {
            appCtx.stopService(Intent(appCtx, TgWsProxyService::class.java))
        }
    }

    fun restartIfRunning(context: Context) {
        if (!TgWsProxyService.state.value.isRunning) return
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, TgWsProxyService::class.java).apply {
            action = TgWsProxyService.ACTION_RESTART
        }
        try {
            ContextCompat.startForegroundService(appCtx, intent)
        } catch (t: Throwable) {
            val msg = "Restart error: ${t.javaClass.simpleName}: ${t.message ?: "unknown"}"
            Log.e(TAG, msg, t)
            appendAppLog(appCtx, msg)
            TgWsProxyService.reportFailure(msg)
        }
    }

    fun openInTelegram(context: Context) {
        val current = TgWsProxyService.state.value
        if (!current.isRunning) {
            Toast.makeText(context, R.string.tg_ws_not_running, Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = context.getPreferences()
        val secretHex = ensureSecret(prefs)
        val fakeTls = prefs.getString(PREF_FAKETLS_DOMAIN, "")?.trim().orEmpty()
        val nativeSecret = runCatching { TgWsNativeProxy.getSecretWithPrefix() }.getOrNull()
        val fullSecret = nativeSecret?.takeIf { it.length >= 34 } ?: buildFullSecret(secretHex, fakeTls)
        val tgUri = buildProxyUri(current.port, fullSecret)

        val tgIntent = Intent(Intent.ACTION_VIEW, Uri.parse(tgUri))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val handlers = try {
            context.packageManager.queryIntentActivities(tgIntent, 0)
        } catch (_: Exception) {
            emptyList()
        }

        try {
            when {
                handlers.size == 1 -> context.startActivity(tgIntent)
                handlers.size > 1 -> {
                    val chooser = Intent.createChooser(tgIntent, context.getString(R.string.tg_ws_connect_btn))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(chooser)
                }
                else -> {
                    // Try directly anyway (some OEMs restrict queryIntentActivities), fallback to copy
                    try {
                        context.startActivity(tgIntent)
                    } catch (_: ActivityNotFoundException) {
                        copyLinkFallback(context, tgUri)
                    }
                }
            }
        } catch (_: Exception) {
            copyLinkFallback(context, tgUri)
        }
    }

    private fun copyLinkFallback(context: Context, tgUri: String) {
        ClipboardUtils.copy(context, tgUri, "tg_proxy_link", showToast = false)
        Toast.makeText(context, R.string.tg_ws_link_copied_fallback, Toast.LENGTH_LONG).show()
    }

    fun getCacheDir(context: Context): File =
        File(context.applicationContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    fun readActiveDomain(context: Context): String {
        val file = File(getCacheDir(context), ACTIVE_DOMAIN_FILE)
        return runCatching {
            if (file.isFile) file.readText().trim() else ""
        }.getOrDefault("")
    }

    fun readNativeLogs(context: Context, maxLines: Int = 250): String {
        val file = File(getCacheDir(context), NATIVE_LOG_NAME)
        if (!file.isFile) return ""
        return runCatching {
            val lines = file.readLines()
            val tail = if (lines.size > maxLines) lines.takeLast(maxLines) else lines
            tail.joinToString("\n")
        }.getOrDefault("")
    }

    fun appendAppLog(context: Context, message: String) {
        runCatching {
            val file = File(getCacheDir(context), NATIVE_LOG_NAME)
            val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            file.appendText("[$ts] [app] $message\n")
        }
    }

    fun clearNativeLogs(context: Context) {
        val dir = getCacheDir(context)
        runCatching { File(dir, NATIVE_LOG_NAME).writeText("") }
        runCatching { File(dir, "tgws-native.1.log").delete() }
    }
}
