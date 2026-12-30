package com.example.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Accent Theme Color Preset.
 * Defaults to crisp [MaterialYouColorPresets.DEFAULT_ID] (White `#FFFFFF`),
 * followed by popular classic and modern accent colours plus `system_dynamic`
 * for Android 12+ Material You dynamic colour.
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
     * Curated accent colour presets starting with White (default), preserving all
     * original Florid IDs for backward compatibility, plus popular modern accents.
     */
    val FloridColorsList: List<MaterialThemePalette> = listOf(
        MaterialThemePalette(
            id = DEFAULT_ID,
            name = "White",
            seedHex = DEFAULT_SEED_HEX,
            seedColor = Color(0xFFFFFFFF)
        ),
        MaterialThemePalette(
            id = "florid_red",
            name = "Florid Red",
            seedHex = "#F33333",
            seedColor = Color(0xFFF33333)
        ),
        MaterialThemePalette(
            id = "crimson",
            name = "Crimson",
            seedHex = "#DC143C",
            seedColor = Color(0xFFDC143C)
        ),
        MaterialThemePalette(
            id = "rose",
            name = "Rose",
            seedHex = "#F43F5E",
            seedColor = Color(0xFFF43F5E)
        ),
        MaterialThemePalette(
            id = "florid_pink",
            name = "Pink",
            seedHex = "#E43676",
            seedColor = Color(0xFFE43676)
        ),
        MaterialThemePalette(
            id = "coral",
            name = "Coral",
            seedHex = "#FF6B4A",
            seedColor = Color(0xFFFF6B4A)
        ),
        MaterialThemePalette(
            id = "florid_orange",
            name = "Orange",
            seedHex = "#FB8C00",
            seedColor = Color(0xFFFB8C00)
        ),
        MaterialThemePalette(
            id = "amber",
            name = "Amber",
            seedHex = "#F59E0B",
            seedColor = Color(0xFFF59E0B)
        ),
        MaterialThemePalette(
            id = "gold",
            name = "Gold",
            seedHex = "#EAB308",
            seedColor = Color(0xFFEAB308)
        ),
        MaterialThemePalette(
            id = "lime",
            name = "Lime",
            seedHex = "#84CC16",
            seedColor = Color(0xFF84CC16)
        ),
        MaterialThemePalette(
            id = "florid_green",
            name = "Green",
            seedHex = "#0F9D58",
            seedColor = Color(0xFF0F9D58)
        ),
        MaterialThemePalette(
            id = "emerald",
            name = "Emerald",
            seedHex = "#10B981",
            seedColor = Color(0xFF10B981)
        ),
        MaterialThemePalette(
            id = "florid_teal",
            name = "Teal",
            seedHex = "#00BFA5",
            seedColor = Color(0xFF00BFA5)
        ),
        MaterialThemePalette(
            id = "cyan",
            name = "Cyan",
            seedHex = "#06B6D4",
            seedColor = Color(0xFF06B6D4)
        ),
        MaterialThemePalette(
            id = "sky",
            name = "Sky Blue",
            seedHex = "#0EA5E9",
            seedColor = Color(0xFF0EA5E9)
        ),
        MaterialThemePalette(
            id = "florid_blue",
            name = "Blue",
            seedHex = "#0063F7",
            seedColor = Color(0xFF0063F7)
        ),
        MaterialThemePalette(
            id = "florid_indigo",
            name = "Indigo",
            seedHex = "#4D45EE",
            seedColor = Color(0xFF4D45EE)
        ),
        MaterialThemePalette(
            id = "violet",
            name = "Violet",
            seedHex = "#7C3AED",
            seedColor = Color(0xFF7C3AED)
        ),
        MaterialThemePalette(
            id = "florid_purple",
            name = "Purple",
            seedHex = "#8E24AA",
            seedColor = Color(0xFF8E24AA)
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
     * Any legacy saved ID (e.g. `solarized_dark`, `tokyo_night`, etc.) safely falls back
     * to [DEFAULT_ID] (White `#FFFFFF`).
     */
    fun getPreset(idOrHex: String): MaterialThemePalette {
        val normalized = idOrHex.trim()
        return Presets.find {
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
