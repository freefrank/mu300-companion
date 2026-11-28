package dev.mu300.companion.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.os.LocaleListCompat
import dev.mu300.companion.data.ThemeMode

private val Light = lightColorScheme(
    primary = Color(0xFF006A60),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9EF2E4),
    onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF4A635F),
    secondaryContainer = Color(0xFFCCE8E2),
    tertiary = Color(0xFF456179),
    tertiaryContainer = Color(0xFFCCE5FF),
    background = Color(0xFFF4FBF8),
    surface = Color(0xFFF4FBF8),
    surfaceVariant = Color(0xFFDAE5E1),
    surfaceContainer = Color(0xFFE9EFEC),
    surfaceContainerHigh = Color(0xFFE3EAE7),
    error = Color(0xFFBA1A1A),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF82D5C8),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF005048),
    onPrimaryContainer = Color(0xFF9EF2E4),
    secondary = Color(0xFFB1CCC6),
    secondaryContainer = Color(0xFF334B47),
    tertiary = Color(0xFFADCAE6),
    tertiaryContainer = Color(0xFF2D4960),
    background = Color(0xFF0E1513),
    surface = Color(0xFF0E1513),
    surfaceVariant = Color(0xFF3F4946),
    surfaceContainer = Color(0xFF1A2120),
    surfaceContainerHigh = Color(0xFF252B2A),
    error = Color(0xFFFFB4AB),
)

/** Follows the night mode AppCompat applied (system, or the app's own choice), with Material You where offered. */
@Composable
fun Mu300Theme(dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

object Appearance {
    fun applyTheme(mode: ThemeMode) {
        AppCompatDelegate.setDefaultNightMode(
            when (mode) {
                ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            }
        )
    }

    /** Languages the app ships; "" follows the system. */
    val LANGUAGES = listOf("", "en", "zh-CN", "tr")

    fun currentLanguage(): String = AppCompatDelegate.getApplicationLocales().toLanguageTags().let { tags ->
        LANGUAGES.firstOrNull { it.isNotEmpty() && tags.startsWith(it, ignoreCase = true) }
            ?: LANGUAGES.firstOrNull { it.isNotEmpty() && tags.substringBefore('-') == it.substringBefore('-') && tags.isNotEmpty() }
            ?: ""
    }

    fun setLanguage(context: Context, tag: String) {
        // kept by the app as well: below Android 13 AppCompat's choice reaches activities only, not the
        // application context the ViewModel and the widget use
        context.getSharedPreferences("mu300", Context.MODE_PRIVATE).edit().putString("lang", tag).apply()
        AppCompatDelegate.setApplicationLocales(
            if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag)
        )
    }

    /** [context] in the app's chosen language (unchanged when it follows the system). */
    fun localized(context: Context): Context {
        val tag = context.getSharedPreferences("mu300", Context.MODE_PRIVATE).getString("lang", "") ?: ""
        if (tag.isEmpty()) return context
        val conf = Configuration(context.resources.configuration)
        conf.setLocales(LocaleList.forLanguageTags(tag))
        return context.createConfigurationContext(conf)
    }
}
