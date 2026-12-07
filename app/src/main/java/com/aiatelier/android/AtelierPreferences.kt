package com.aiatelier.android

import android.content.Context

internal enum class AtelierTheme(val label: Int) {
    SYSTEM(R.string.settings_system), LIGHT(R.string.settings_light), DARK(R.string.settings_dark),
}

internal enum class AtelierLanguage(val label: Int, val tag: String?) {
    SYSTEM(R.string.settings_system, null), VIETNAMESE(R.string.settings_vietnamese, "vi"),
    ENGLISH(R.string.settings_english, "en"),
}

internal data class AtelierSettings(
    val theme: AtelierTheme = AtelierTheme.SYSTEM,
    val language: AtelierLanguage = AtelierLanguage.SYSTEM,
    val format: ExportFormat = ExportFormat.PNG,
    val jpegQuality: Int = 95,
)

internal class AtelierPreferences(context: Context) {
    private val store = context.getSharedPreferences("atelier-settings", Context.MODE_PRIVATE)

    fun language() = AtelierLanguage.entries.firstOrNull {
        it.name == store.getString("language", null)
    } ?: AtelierLanguage.SYSTEM

    fun read() = AtelierSettings(
        theme = AtelierTheme.entries.firstOrNull { it.name == store.getString("theme", null) }
            ?: AtelierTheme.SYSTEM,
        language = language(),
        format = ExportFormat.entries.firstOrNull { it.name == store.getString("format", null) }
            ?: ExportFormat.PNG,
        jpegQuality = store.getInt("jpeg-quality", 95).coerceIn(1, 100),
    )

    fun save(settings: AtelierSettings) {
        store.edit().putString("theme", settings.theme.name).putString("language", settings.language.name)
            .remove("quick").putString("format", settings.format.name)
            .putInt("jpeg-quality", settings.jpegQuality).apply()
    }
}
