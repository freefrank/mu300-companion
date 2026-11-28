package dev.mu300.companion

import android.app.Application
import android.content.Context
import dev.mu300.companion.data.AppPrefs
import dev.mu300.companion.ui.Appearance

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Appearance.applyTheme(AppPrefs(this).themeMode)
    }
}

object BuildConfigInfo {
    fun versionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }
}
