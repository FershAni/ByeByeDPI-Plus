package io.github.romanvht.byedpi.tgws

import android.util.Log
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

interface TgWsProxyLibrary : Library {
    fun StartProxy(host: String, port: Int, dcIps: String, secret: String, verbose: Int): Int
    fun StopProxy(): Int
    fun SetPoolSize(size: Int)
    fun SetBufferSizeKb(kb: Int)
    fun SetCfProxyCacheDir(cacheDir: String)
    fun SetCfProxyConfig(enabled: Int, priority: Int, userDomain: String)
    fun SetCfWorkerDomains(domains: String)
    fun SetFakeTlsDomain(domain: String)
    fun SetDisableSecure(v: Int)
    fun SetForceTestDc(v: Int)
    fun SetProxyProtocol(v: Int)
    fun SetSecret(secret: String)
    fun GetSecretWithPrefix(): Pointer?
    fun GetStats(): Pointer?
    fun FreeString(p: Pointer)
}

object TgWsNativeProxy {
    private const val TAG = "TgWsNativeProxy"

    @Volatile
    var lastLoadError: String? = null
        private set

    private val library: TgWsProxyLibrary? by lazy {
        try {
            val loaded = Native.load("tgwsproxy", TgWsProxyLibrary::class.java)
            lastLoadError = null
            loaded
        } catch (t: Throwable) {
            val msg = "${t.javaClass.simpleName}: ${t.message ?: "unknown"}"
            lastLoadError = msg
            Log.w(TAG, "libtgwsproxy.so unavailable on this device/ABI: $msg", t)
            null
        }
    }

    fun isAvailable(): Boolean = library != null

    fun setForceTestDc(enabled: Boolean) {
        library?.SetForceTestDc(if (enabled) 1 else 0)
    }

    fun setProxyProtocol(enabled: Boolean) {
        library?.SetProxyProtocol(if (enabled) 1 else 0)
    }

    fun startProxy(host: String, port: Int, dcIps: String, secret: String, verbose: Boolean): Int {
        val lib = library ?: return -10
        return lib.StartProxy(host, port, dcIps, secret, if (verbose) 1 else 0)
    }

    fun stopProxy(): Int {
        val lib = library ?: return -10
        return lib.StopProxy()
    }

    fun setPoolSize(size: Int) {
        library?.SetPoolSize(size.coerceIn(0, 16))
    }

    fun setBufferSizeKb(kb: Int) {
        library?.SetBufferSizeKb(kb.coerceIn(4, 4096))
    }

    fun setCfProxyCacheDir(cacheDir: String) {
        library?.SetCfProxyCacheDir(cacheDir)
    }

    fun setCfProxyConfig(enabled: Boolean, priority: Boolean, userDomain: String) {
        library?.SetCfProxyConfig(if (enabled) 1 else 0, if (priority) 1 else 0, userDomain)
    }

    fun setCfWorkerDomains(domains: String) {
        library?.SetCfWorkerDomains(domains)
    }

    fun setFakeTlsDomain(domain: String) {
        library?.SetFakeTlsDomain(domain)
    }

    fun setDisableSecure(disabled: Boolean) {
        library?.SetDisableSecure(if (disabled) 1 else 0)
    }

    fun setSecret(secret: String) {
        library?.SetSecret(secret)
    }

    fun getSecretWithPrefix(): String? {
        val lib = library ?: return null
        val ptr = lib.GetSecretWithPrefix() ?: return null
        return try {
            ptr.getString(0)
        } finally {
            lib.FreeString(ptr)
        }
    }

    fun getStats(): String? {
        val lib = library ?: return null
        val ptr = lib.GetStats() ?: return null
        return try {
            ptr.getString(0)
        } finally {
            lib.FreeString(ptr)
        }
    }
}
