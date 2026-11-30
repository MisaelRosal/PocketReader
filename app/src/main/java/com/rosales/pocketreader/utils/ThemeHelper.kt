package com.rosales.pocketreader.utils

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate

/** Gestiona el modo oscuro, siguiendo el sistema salvo que el usuario haya elegido una opción. */
object ThemeHelper {

    private const val PREFS_NAME = "PocketReaderPrefs"
    private const val KEY_DARK_MODE = "DARK_MODE"

    /** ¿Está el modo oscuro activo ahora mismo (por sistema o por preferencia)? */
    fun isDarkModeActive(context: Context): Boolean {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    /** Aplica la preferencia guardada al arrancar; debe llamarse antes de super.onCreate(). */
    fun applySavedMode(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = when {
            !prefs.contains(KEY_DARK_MODE) -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            prefs.getBoolean(KEY_DARK_MODE, false) -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_NO
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    /** Guarda la elección del usuario y la aplica de inmediato. */
    fun setDarkMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DARK_MODE, enabled)
            .apply()

        AppCompatDelegate.setDefaultNightMode(
            if (enabled) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }
}
