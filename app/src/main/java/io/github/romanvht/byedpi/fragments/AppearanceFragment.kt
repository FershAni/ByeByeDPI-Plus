package io.github.romanvht.byedpi.fragments

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.switchmaterial.SwitchMaterial
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.utility.AppPalette
import io.github.romanvht.byedpi.utility.AppearanceConfig
import io.github.romanvht.byedpi.utility.AppearanceUtils
import io.github.romanvht.byedpi.utility.CardStyle
import io.github.romanvht.byedpi.utility.PowerButtonShape
import io.github.romanvht.byedpi.utility.SettingsUtils
import io.github.romanvht.byedpi.utility.getPreferences

class AppearanceFragment : Fragment() {

    private var suppressSwitch = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_appearance, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.setTitle(R.string.appearance_title)

        val prefs = requireContext().getPreferences()
        val config = AppearanceUtils.read(prefs)

        // Apply active card style to every container card on this screen
        listOf(
            R.id.preview_card,
            R.id.card_theme_mode,
            R.id.card_palettes,
            R.id.card_button_shape,
            R.id.card_surface_style,
            R.id.card_details,
        ).forEach { id ->
            AppearanceUtils.styleCard(view.findViewById(id), config.cardStyle)
        }

        setupThemeModeButtons(view, config)
        setupAmoledSwitch(view, config)
        buildPaletteGrid(view, config)
        buildShapeRow(view, config)
        buildCardStyleRow(view, config)
        setupDetailSwitches(view, config)
        renderMiniPreview(view, config)

        view.findViewById<MaterialButton>(R.id.btn_reset_appearance).setOnClickListener {
            AppearanceUtils.reset(prefs)
            SettingsUtils.setTheme("system")
            requireActivity().recreate()
        }
    }

    private fun setupThemeModeButtons(root: View, config: AppearanceConfig) {
        val prefs = requireContext().getPreferences()
        val btnLight = root.findViewById<MaterialButton>(R.id.btn_mode_light)
        val btnDark = root.findViewById<MaterialButton>(R.id.btn_mode_dark)
        val btnAuto = root.findViewById<MaterialButton>(R.id.btn_mode_auto)

        val primary = resolveAttrColor(root, androidx.appcompat.R.attr.colorPrimary, R.color.icon_color)
        val onPrimary = resolveAttrColor(root, com.google.android.material.R.attr.colorOnPrimary, android.R.color.white)
        val secondary = resolveAttrColor(root, R.attr.appTextSecondary, R.color.m3_dark_text_secondary)

        fun styleModeBtn(btn: MaterialButton, selected: Boolean) {
            if (selected) {
                btn.backgroundTintList = ColorStateList.valueOf(primary)
                btn.setTextColor(onPrimary)
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                btn.setTextColor(secondary)
            }
        }

        styleModeBtn(btnLight, config.themeMode == "light")
        styleModeBtn(btnDark, config.themeMode == "dark")
        styleModeBtn(btnAuto, config.themeMode != "light" && config.themeMode != "dark")

        val click = { mode: String ->
            if (config.themeMode != mode) {
                prefs.edit { putString(AppearanceUtils.PREF_THEME, mode) }
                SettingsUtils.setTheme(mode)
                requireActivity().recreate()
            }
        }
        btnLight.setOnClickListener { click("light") }
        btnDark.setOnClickListener { click("dark") }
        btnAuto.setOnClickListener { click("system") }
    }

    private fun setupAmoledSwitch(root: View, config: AppearanceConfig) {
        val prefs = requireContext().getPreferences()
        val row = root.findViewById<View>(R.id.row_amoled)
        val sw = root.findViewById<SwitchMaterial>(R.id.switch_amoled)

        val isNightActive = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val enableControl = isNightActive || config.themeMode == "dark" || config.themeMode == "system"
        row.alpha = if (enableControl) 1f else 0.45f
        sw.isEnabled = enableControl

        suppressSwitch = true
        sw.isChecked = config.amoledBlack
        suppressSwitch = false

        sw.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            prefs.edit { putBoolean(AppearanceUtils.PREF_AMOLED, checked) }
            requireActivity().recreate()
        }
        row.setOnClickListener {
            if (sw.isEnabled) sw.toggle()
        }
    }

    private fun buildPaletteGrid(root: View, config: AppearanceConfig) {
        val container = root.findViewById<LinearLayout>(R.id.palette_grid_container)
        container.removeAllViews()

        val prefs = requireContext().getPreferences()
        val density = resources.displayMetrics.density
        val palettes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AppPalette.entries
        } else {
            AppPalette.entries.filter { it != AppPalette.DYNAMIC }
        }
        val activePalette = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && config.palette == AppPalette.DYNAMIC) {
            AppPalette.INDIGO
        } else {
            config.palette
        }

        val primary = resolveAttrColor(root, androidx.appcompat.R.attr.colorPrimary, R.color.icon_color)
        val strokeColor = resolveAttrColor(root, R.attr.appCardStroke, R.color.m3_dark_stroke)
        val surfaceElev = resolveAttrColor(root, R.attr.appSurfaceElevated, R.color.m3_dark_elevated)
        val iconBg = resolveAttrColor(root, R.attr.appIconContainerBg, R.color.m3_dark_icon_bg)
        val textPrimary = resolveAttrColor(root, R.attr.appTextPrimary, R.color.m3_dark_text_primary)

        val rows = palettes.chunked(4)
        rows.forEachIndexed { rowIdx, rowItems ->
            val rowLayout = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowIdx > 0) topMargin = (8 * density).toInt()
                }
            }

            rowItems.forEachIndexed { colIdx, palette ->
                val isSelected = palette == activePalette
                val tile = MaterialCardView(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = (6 * density).toInt()
                    }
                    radius = 14f * density
                    cardElevation = 0f
                    setCardBackgroundColor(if (isSelected) iconBg else surfaceElev)
                    strokeWidth = ((if (isSelected) 2f else 1f) * density).toInt().coerceAtLeast(1)
                    this.strokeColor = if (isSelected) primary else strokeColor
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (palette != activePalette) {
                            prefs.edit { putString(AppearanceUtils.PREF_PALETTE, palette.id) }
                            requireActivity().recreate()
                        }
                    }
                }

                val inner = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    val pV = (10 * density).toInt()
                    val pH = (4 * density).toInt()
                    setPadding(pH, pV, pH, pV)
                }

                val dotSize = (30 * density).toInt()
                val dotContainer = FrameLayout(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(dotSize, dotSize)
                    background = if (palette == AppPalette.DYNAMIC) {
                        GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(0xFF60A5FA.toInt(), 0xFFA78BFA.toInt(), 0xFF34D399.toInt()),
                        ).apply { shape = GradientDrawable.OVAL }
                    } else {
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(palette.swatchColorHex)
                        }
                    }
                }

                if (isSelected) {
                    val check = TextView(requireContext()).apply {
                        text = "✓"
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        gravity = Gravity.CENTER
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                        )
                    }
                    dotContainer.addView(check)
                }

                val label = TextView(requireContext()).apply {
                    text = getString(paletteLabelRes(palette))
                    setTextColor(textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = (6 * density).toInt()
                    }
                }

                inner.addView(dotContainer)
                inner.addView(label)
                tile.addView(inner)
                rowLayout.addView(tile)
            }

            // Fill trailing empty slots if fewer than 4 items in last row
            repeat(4 - rowItems.size) {
                rowLayout.addView(View(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                        marginStart = (6 * density).toInt()
                    }
                })
            }

            container.addView(rowLayout)
        }
    }

    private fun buildShapeRow(root: View, initialConfig: AppearanceConfig) {
        val container = root.findViewById<LinearLayout>(R.id.shape_row_container)
        val prefs = requireContext().getPreferences()

        fun render(selected: PowerButtonShape) {
            container.removeAllViews()
            val density = resources.displayMetrics.density
            val primary = resolveAttrColor(root, androidx.appcompat.R.attr.colorPrimary, R.color.icon_color)
            val strokeColor = resolveAttrColor(root, R.attr.appCardStroke, R.color.m3_dark_stroke)
            val surfaceElev = resolveAttrColor(root, R.attr.appSurfaceElevated, R.color.m3_dark_elevated)
            val iconBg = resolveAttrColor(root, R.attr.appIconContainerBg, R.color.m3_dark_icon_bg)
            val textPrimary = resolveAttrColor(root, R.attr.appTextPrimary, R.color.m3_dark_text_primary)

            PowerButtonShape.entries.forEachIndexed { idx, shape ->
                val isSelected = shape == selected
                val tile = MaterialCardView(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = (8 * density).toInt()
                    }
                    radius = 14f * density
                    cardElevation = 0f
                    setCardBackgroundColor(if (isSelected) iconBg else surfaceElev)
                    strokeWidth = ((if (isSelected) 2f else 1f) * density).toInt().coerceAtLeast(1)
                    this.strokeColor = if (isSelected) primary else strokeColor
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        prefs.edit { putString(AppearanceUtils.PREF_BUTTON_SHAPE, shape.id) }
                        render(shape)
                        renderMiniPreview(root, AppearanceUtils.read(prefs))
                    }
                }

                val inner = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    val pad = (10 * density).toInt()
                    setPadding(pad, pad, pad, pad)
                }

                val previewHolder = FrameLayout(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (28 * density).toInt(),
                    )
                }
                val shapeView = View(requireContext()).apply {
                    val (wDp, hDp, radDp) = when (shape) {
                        PowerButtonShape.CIRCLE -> Triple(24f, 24f, 12f)
                        PowerButtonShape.SQUIRCLE -> Triple(24f, 24f, 7f)
                        PowerButtonShape.PILL -> Triple(44f, 20f, 10f)
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        (wDp * density).toInt(),
                        (hDp * density).toInt(),
                        Gravity.CENTER,
                    )
                    background = GradientDrawable().apply {
                        setColor(primary)
                        cornerRadius = radDp * density
                    }
                }
                previewHolder.addView(shapeView)

                val label = TextView(requireContext()).apply {
                    text = getString(
                        when (shape) {
                            PowerButtonShape.CIRCLE -> R.string.appearance_shape_circle
                            PowerButtonShape.SQUIRCLE -> R.string.appearance_shape_squircle
                            PowerButtonShape.PILL -> R.string.appearance_shape_pill
                        }
                    )
                    setTextColor(textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = (6 * density).toInt()
                    }
                }

                inner.addView(previewHolder)
                inner.addView(label)
                tile.addView(inner)
                container.addView(tile)
            }
        }

        render(initialConfig.buttonShape)
    }

    private fun buildCardStyleRow(root: View, config: AppearanceConfig) {
        val container = root.findViewById<LinearLayout>(R.id.card_style_row_container)
        container.removeAllViews()
        val prefs = requireContext().getPreferences()
        val density = resources.displayMetrics.density

        val primary = resolveAttrColor(root, androidx.appcompat.R.attr.colorPrimary, R.color.icon_color)
        val strokeColor = resolveAttrColor(root, R.attr.appCardStroke, R.color.m3_dark_stroke)
        val surfaceElev = resolveAttrColor(root, R.attr.appSurfaceElevated, R.color.m3_dark_elevated)
        val iconBg = resolveAttrColor(root, R.attr.appIconContainerBg, R.color.m3_dark_icon_bg)
        val cardBg = resolveAttrColor(root, R.attr.appCardBg, R.color.m3_dark_card)
        val textPrimary = resolveAttrColor(root, R.attr.appTextPrimary, R.color.m3_dark_text_primary)

        CardStyle.entries.forEachIndexed { idx, style ->
            val isSelected = style == config.cardStyle
            val tile = MaterialCardView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = (8 * density).toInt()
                }
                radius = 14f * density
                cardElevation = 0f
                setCardBackgroundColor(if (isSelected) iconBg else surfaceElev)
                strokeWidth = ((if (isSelected) 2f else 1f) * density).toInt().coerceAtLeast(1)
                this.strokeColor = if (isSelected) primary else strokeColor
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (style != config.cardStyle) {
                        prefs.edit { putString(AppearanceUtils.PREF_CARD_STYLE, style.id) }
                        requireActivity().recreate()
                    }
                }
            }

            val inner = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                val pad = (10 * density).toInt()
                setPadding(pad, pad, pad, pad)
            }

            val previewHolder = FrameLayout(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (28 * density).toInt(),
                )
            }
            val miniCard = MaterialCardView(requireContext()).apply {
                layoutParams = FrameLayout.LayoutParams(
                    (36 * density).toInt(),
                    (22 * density).toInt(),
                    Gravity.CENTER,
                )
                radius = 7f * density
                when (style) {
                    CardStyle.OUTLINED -> {
                        setCardBackgroundColor(Color.TRANSPARENT)
                        this.strokeWidth = (1.5f * density).toInt().coerceAtLeast(1)
                        this.strokeColor = primary
                        cardElevation = 0f
                    }
                    CardStyle.TONAL -> {
                        setCardBackgroundColor(iconBg)
                        this.strokeWidth = 0
                        cardElevation = 0f
                    }
                    CardStyle.ELEVATED -> {
                        setCardBackgroundColor(cardBg)
                        this.strokeWidth = (1f * density).toInt()
                        this.strokeColor = strokeColor
                        cardElevation = 4f * density
                    }
                }
            }
            previewHolder.addView(miniCard)

            val label = TextView(requireContext()).apply {
                text = getString(
                    when (style) {
                        CardStyle.OUTLINED -> R.string.appearance_card_outlined
                        CardStyle.TONAL -> R.string.appearance_card_tonal
                        CardStyle.ELEVATED -> R.string.appearance_card_elevated
                    }
                )
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = (6 * density).toInt()
                }
            }

            inner.addView(previewHolder)
            inner.addView(label)
            tile.addView(inner)
            container.addView(tile)
        }
    }

    private fun setupDetailSwitches(root: View, config: AppearanceConfig) {
        val prefs = requireContext().getPreferences()
        val chipsRow = root.findViewById<View>(R.id.row_chips)
        val chipsSw = root.findViewById<SwitchMaterial>(R.id.switch_chips)
        val pulseRow = root.findViewById<View>(R.id.row_pulse)
        val pulseSw = root.findViewById<SwitchMaterial>(R.id.switch_pulse)

        suppressSwitch = true
        chipsSw.isChecked = config.showStatusChips
        pulseSw.isChecked = config.pulseHalo
        suppressSwitch = false

        chipsSw.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            prefs.edit { putBoolean(AppearanceUtils.PREF_SHOW_CHIPS, checked) }
            renderMiniPreview(root, AppearanceUtils.read(prefs))
        }
        chipsRow.setOnClickListener { chipsSw.toggle() }

        pulseSw.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            prefs.edit { putBoolean(AppearanceUtils.PREF_PULSE_HALO, checked) }
            renderMiniPreview(root, AppearanceUtils.read(prefs))
        }
        pulseRow.setOnClickListener { pulseSw.toggle() }
    }

    private fun renderMiniPreview(root: View, config: AppearanceConfig) {
        val density = resources.displayMetrics.density
        val stage = root.findViewById<FrameLayout>(R.id.preview_stage)
        val halo = root.findViewById<View>(R.id.preview_halo)
        val powerCard = root.findViewById<MaterialCardView>(R.id.preview_power_card)
        val powerLabel = root.findViewById<TextView>(R.id.preview_power_label)
        val chipsRow = root.findViewById<View>(R.id.preview_chips_row)

        val haloColor = resolveAttrColor(root, R.attr.appIconContainerBg, R.color.m3_dark_icon_bg)
        val stageLp = stage.layoutParams
        val haloLp = halo.layoutParams as FrameLayout.LayoutParams
        val cardLp = powerCard.layoutParams as FrameLayout.LayoutParams

        when (config.buttonShape) {
            PowerButtonShape.CIRCLE -> {
                stageLp.height = (94 * density).toInt()
                haloLp.width = (84 * density).toInt()
                haloLp.height = (84 * density).toInt()
                cardLp.width = (62 * density).toInt()
                cardLp.height = (62 * density).toInt()
                powerCard.radius = 31f * density
                powerLabel.visibility = View.GONE
                halo.background = GradientDrawable().apply {
                    setColor(haloColor)
                    cornerRadius = 42f * density
                }
            }
            PowerButtonShape.SQUIRCLE -> {
                stageLp.height = (94 * density).toInt()
                haloLp.width = (84 * density).toInt()
                haloLp.height = (84 * density).toInt()
                cardLp.width = (62 * density).toInt()
                cardLp.height = (62 * density).toInt()
                powerCard.radius = 18f * density
                powerLabel.visibility = View.GONE
                halo.background = GradientDrawable().apply {
                    setColor(haloColor)
                    cornerRadius = 24f * density
                }
            }
            PowerButtonShape.PILL -> {
                stageLp.height = (68 * density).toInt()
                haloLp.width = (188 * density).toInt()
                haloLp.height = (56 * density).toInt()
                cardLp.width = (170 * density).toInt()
                cardLp.height = (44 * density).toInt()
                powerCard.radius = 22f * density
                powerLabel.visibility = View.VISIBLE
                halo.background = GradientDrawable().apply {
                    setColor(haloColor)
                    cornerRadius = 28f * density
                }
            }
        }
        stage.layoutParams = stageLp
        halo.layoutParams = haloLp
        powerCard.layoutParams = cardLp
        halo.alpha = if (config.pulseHalo) 0.9f else 0.45f
        chipsRow.visibility = if (config.showStatusChips) View.VISIBLE else View.GONE
    }

    private fun paletteLabelRes(palette: AppPalette): Int = when (palette) {
        AppPalette.DYNAMIC -> R.string.appearance_palette_dynamic
        AppPalette.INDIGO -> R.string.appearance_palette_indigo
        AppPalette.EMERALD -> R.string.appearance_palette_emerald
        AppPalette.AZURE -> R.string.appearance_palette_azure
        AppPalette.AMBER -> R.string.appearance_palette_amber
        AppPalette.RUBY -> R.string.appearance_palette_ruby
        AppPalette.VIOLET -> R.string.appearance_palette_violet
        AppPalette.GRAPHITE -> R.string.appearance_palette_graphite
    }

    private fun resolveAttrColor(view: View, attr: Int, fallbackColorRes: Int): Int =
        MaterialColors.getColor(view, attr, ContextCompat.getColor(requireContext(), fallbackColorRes))
}
