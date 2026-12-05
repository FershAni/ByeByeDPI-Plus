package io.github.romanvht.byedpi.activities

import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.tgws.TgWsController
import io.github.romanvht.byedpi.tgws.TgWsProxyService
import io.github.romanvht.byedpi.utility.ClipboardUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TgWsLogsActivity : BaseActivity() {

    private lateinit var tvTgActive: TextView
    private lateinit var tvTgRoute: TextView
    private lateinit var tvTgPort: TextView
    private lateinit var tvTgLogs: TextView
    private lateinit var tgLogsScroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tg_ws_logs)
        setupToolbar()
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.tg_ws_logs_title)

        tvTgActive = findViewById(R.id.tvTgActive)
        tvTgRoute = findViewById(R.id.tvTgRoute)
        tvTgPort = findViewById(R.id.tvTgPort)
        tvTgLogs = findViewById(R.id.tvTgLogs)
        tgLogsScroll = findViewById(R.id.tgLogsScroll)

        findViewById<MaterialButton>(R.id.btnTgLogsCopy).setOnClickListener {
            val content = tvTgLogs.text?.toString().orEmpty()
            ClipboardUtils.copy(this, content, "tg_ws_logs", showToast = true)
        }

        findViewById<MaterialButton>(R.id.btnTgLogsClear).setOnClickListener {
            lifecycleScope.launch(Dispatchers.IO) {
                TgWsController.clearNativeLogs(applicationContext)
                withContext(Dispatchers.Main) {
                    tvTgLogs.setText(R.string.tg_ws_logs_empty)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    TgWsProxyService.state.collect { s ->
                        tvTgActive.text = s.stats.active.toString()
                        tvTgPort.text = s.port.toString()
                        tvTgRoute.text = when {
                            !s.isRunning -> "OFF"
                            s.cfEnabled && s.httpPort80 -> "CF WS :80"
                            s.cfEnabled -> "CF WS :443"
                            else -> "Direct WS"
                        }
                    }
                }
                launch {
                    while (isActive) {
                        refreshLogs()
                        delay(2_000L)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        TgWsProxyService.onUiVisible()
    }

    override fun onStop() {
        TgWsProxyService.onUiHidden()
        super.onStop()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private suspend fun refreshLogs() {
        val text = withContext(Dispatchers.IO) {
            val stats = TgWsProxyService.state.value.stats.rawSummary
            val domain = TgWsProxyService.state.value.activeDomain
            val raw = TgWsController.readNativeLogs(applicationContext, maxLines = 250)
            buildString {
                if (domain.isNotBlank()) appendLine("Active CF domain: $domain")
                if (stats.isNotBlank()) appendLine("Stats: $stats")
                if (isNotEmpty() && raw.isNotBlank()) appendLine()
                append(raw)
            }.trim()
        }
        val previous = tvTgLogs.text?.toString().orEmpty()
        val display = text.ifBlank { getString(R.string.tg_ws_logs_empty) }
        if (display != previous) {
            tvTgLogs.text = display
            tgLogsScroll.post { tgLogsScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }
}
