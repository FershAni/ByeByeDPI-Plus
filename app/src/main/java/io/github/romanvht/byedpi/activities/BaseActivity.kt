package io.github.romanvht.byedpi.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.utility.AppearanceUtils
import io.github.romanvht.byedpi.utility.SettingsUtils
import io.github.romanvht.byedpi.utility.getPreferences
import io.github.romanvht.byedpi.utility.getStringNotNull

abstract class BaseActivity : AppCompatActivity() {

    private var appliedThemeSignature: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getPreferences()

        val lang = prefs.getStringNotNull("language", "system")
        SettingsUtils.setLang(lang)

        val config = AppearanceUtils.applyTheme(this)
        appliedThemeSignature = config.themeSignature

        super.onCreate(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        val currentSignature = AppearanceUtils.themeSignature(getPreferences())
        if (appliedThemeSignature.isNotEmpty() && currentSignature != appliedThemeSignature) {
            recreate()
        }
    }

    protected fun setupToolbar() {
        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
    }
}
