package io.github.romanvht.byedpi.fragments

import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.tgws.TgWsController
import io.github.romanvht.byedpi.utility.findPreferenceNotNull
import io.github.romanvht.byedpi.utility.setEditTextPreferenceListener

class TgWsSettingsFragment : PreferenceFragmentCompat() {

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        updateSummaries()
        if (key != null && key != TgWsController.PREF_AUTOSTART) {
            context?.let { TgWsController.restartIfRunning(it) }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.tg_ws_settings, rootKey)

        findPreferenceNotNull<EditTextPreference>(TgWsController.PREF_POOL_SIZE).apply {
            setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_NUMBER }
        }
        setEditTextPreferenceListener(TgWsController.PREF_POOL_SIZE) { value ->
            val n = value.trim().toIntOrNull()
            n != null && n in 0..16
        }

        findPreferenceNotNull<EditTextPreference>(TgWsController.PREF_BUFFER_KB).apply {
            setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_NUMBER }
        }
        setEditTextPreferenceListener(TgWsController.PREF_BUFFER_KB) { value ->
            val n = value.trim().toIntOrNull()
            n != null && n in 4..4096
        }

        findPreferenceNotNull<Preference>("tg_ws_secret_action").setOnPreferenceClickListener {
            val prefs = preferenceManager.sharedPreferences ?: return@setOnPreferenceClickListener true
            TgWsController.regenerateSecret(prefs)
            updateSummaries()
            Toast.makeText(requireContext(), R.string.tg_ws_secret_regenerated, Toast.LENGTH_LONG).show()
            TgWsController.restartIfRunning(requireContext())
            true
        }

        updateSummaries()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.setTitle(R.string.tg_ws_settings_title)
        val density = resources.displayMetrics.density
        listView.apply {
            clipToPadding = false
            setPadding(0, (4 * density).toInt(), 0, (24 * density).toInt())
        }
    }

    override fun onResume() {
        super.onResume()
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(listener)
        updateSummaries()
    }

    override fun onPause() {
        super.onPause()
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun updateSummaries() {
        val prefs = preferenceManager.sharedPreferences ?: return
        val cfEnabled = findPreferenceNotNull<SwitchPreference>(TgWsController.PREF_CF_ENABLED).isChecked
        findPreferenceNotNull<SwitchPreference>(TgWsController.PREF_DISABLE_SECURE).isVisible = cfEnabled
        val cfDomainPref = findPreferenceNotNull<EditTextPreference>(TgWsController.PREF_CF_DOMAIN)
        cfDomainPref.isVisible = cfEnabled
        cfDomainPref.summary = cfDomainPref.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: getString(R.string.tg_ws_cf_domain_summary_default)

        val workerPref = findPreferenceNotNull<EditTextPreference>(TgWsController.PREF_CF_WORKER_DOMAINS)
        workerPref.summary = workerPref.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: getString(R.string.tg_ws_cf_worker_summary_default)

        val fakeTlsPref = findPreferenceNotNull<EditTextPreference>(TgWsController.PREF_FAKETLS_DOMAIN)
        fakeTlsPref.summary = fakeTlsPref.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: getString(R.string.tg_ws_faketls_summary_default)

        val secret = TgWsController.ensureSecret(prefs)
        val prefix = if (fakeTlsPref.text.isNullOrBlank()) "dd" else "ee"
        val preview = "$prefix${secret.take(6)}…${secret.takeLast(4)}"
        findPreferenceNotNull<Preference>("tg_ws_secret_action").summary = preview
    }
}
