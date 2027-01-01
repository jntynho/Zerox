package com.example.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Accent Theme Color Preset.
 * Defaults to crisp [MaterialYouColorPresets.DEFAULT_ID] (White `#FFFFFF`),
 * followed by a curated set of 9 maximally distinct spectrum accent colours
 * spaced cleanly across the full 360° colour wheel (zero near-duplicate shades),
 * plus `system_dynamic` for Android 12+ Material You dynamic colour.
 *
 * Full light/dark colour roles (`primary`, `secondary`, `tertiary`, `soft`, `onSoft`,
 * `shades`, neutral surfaces) are derived dynamically via [FloridColorEngine].
 */
data class MaterialThemePalette(
    val id: String,
    val name: String,
    val seedHex: String,
    val seedColor: Color
) {
    private val lightColors: FloridColors by lazy(LazyThreadSafetyMode.PUBLICATION) {
        FloridColorEngine.fromSeed(seedColor = seedColor, isDark = false)
    }
    private val darkColors: FloridColors by lazy(LazyThreadSafetyMode.PUBLICATION) {
        FloridColorEngine.fromSeed(seedColor = seedColor, isDark = true)
    }

    val lightPrimary: Color get() = lightColors.primary.base
    val lightSecondary: Color get() = lightColors.secondary.base
    val lightTertiary: Color get() = lightColors.tertiary.base
    val lightContainer: Color get() = lightColors.primary.soft

    val darkPrimary: Color get() = darkColors.primary.base
    val darkSecondary: Color get() = darkColors.secondary.base
    val darkTertiary: Color get() = darkColors.tertiary.base
    val darkContainer: Color get() = darkColors.primary.soft

    fun colorsFor(isDark: Boolean): FloridColors = if (isDark) darkColors else lightColors

    fun colorsFor(isDark: Boolean, tintStrength: SurfaceTintStrength): FloridColors =
        if (tintStrength == SurfaceTintStrength.DEFAULT) {
            colorsFor(isDark)
        } else {
            FloridColorEngine.fromSeed(seedColor = seedColor, isDark = isDark, tintStrength = tintStrength)
        }
}

object MaterialYouColorPresets {
    const val SYSTEM_DYNAMIC_ID = "system_dynamic"
    const val DEFAULT_ID = "white"
    const val DEFAULT_SEED_HEX = "#FFFFFF"

    /**
     * Brand-new curated accent colour presets starting with White (default),
     * followed by 9 distinct hues evenly distributed across the colour wheel
     * so every swatch is unmistakably different (no shade clusters or duplicates).
     */
    val FloridColorsList: List<MaterialThemePalette> = listOf(
        MaterialThemePalette(
            id = DEFAULT_ID,
            name = "White",
            seedHex = DEFAULT_SEED_HEX,
            seedColor = Color(0xFFFFFFFF)
        ),
        MaterialThemePalette(
            id = "scarlet",
            name = "Scarlet",
            seedHex = "#E53935",
            seedColor = Color(0xFFE53935)
        ),
        MaterialThemePalette(
            id = "tangerine",
            name = "Tangerine",
            seedHex = "#F57C00",
            seedColor = Color(0xFFF57C00)
        ),
        MaterialThemePalette(
            id = "sunflower",
            name = "Sunflower",
            seedHex = "#F2C200",
            seedColor = Color(0xFFF2C200)
        ),
        MaterialThemePalette(
            id = "chartreuse",
            name = "Lime",
            seedHex = "#65C41C",
            seedColor = Color(0xFF65C41C)
        ),
        MaterialThemePalette(
            id = "emerald_leaf",
            name = "Emerald",
            seedHex = "#0FA968",
            seedColor = Color(0xFF0FA968)
        ),
        MaterialThemePalette(
            id = "aqua",
            name = "Aqua",
            seedHex = "#00ACC1",
            seedColor = Color(0xFF00ACC1)
        ),
        MaterialThemePalette(
            id = "azure",
            name = "Azure",
            seedHex = "#1E78FF",
            seedColor = Color(0xFF1E78FF)
        ),
        MaterialThemePalette(
            id = "amethyst",
            name = "Violet",
            seedHex = "#7C3AED",
            seedColor = Color(0xFF7C3AED)
        ),
        MaterialThemePalette(
            id = "magenta",
            name = "Magenta",
            seedHex = "#EC2F89",
            seedColor = Color(0xFFEC2F89)
        )
    )

    val DynamicPreset = MaterialThemePalette(
        id = SYSTEM_DYNAMIC_ID,
        name = "Dynamic (System)",
        seedHex = DEFAULT_SEED_HEX,
        seedColor = Color(0xFFFFFFFF)
    )

    val Presets: List<MaterialThemePalette> = listOf(DynamicPreset) + FloridColorsList

    /**
     * Resolves a preset by ID or hex code.
     * Any removed legacy ID (e.g. `florid_red`, `solarized_dark`, `tokyo_night`, etc.)
     * safely falls back to [DEFAULT_ID] (White `#FFFFFF`).
     */
    fun getPreset(idOrHex: String): MaterialThemePalette {
        val normalized = idOrHex.trim()
        if (normalized.equals(SYSTEM_DYNAMIC_ID, ignoreCase = true)) {
            return DynamicPreset
        }
        return FloridColorsList.find {
            it.id.equals(normalized, ignoreCase = true) ||
                it.seedHex.equals(normalized, ignoreCase = true)
        } ?: FloridColorsList.first()
    }

    /** Returns the non-dynamic preset matching [idOrHex], falling back to White. */
    fun getAccentPreset(idOrHex: String): MaterialThemePalette {
        val normalized = idOrHex.trim()
        return FloridColorsList.find {
            it.id.equals(normalized, ignoreCase = true) ||
                it.seedHex.equals(normalized, ignoreCase = true)
        } ?: FloridColorsList.first()
    }
}
