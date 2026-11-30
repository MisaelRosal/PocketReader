package com.rosales.pocketreader.utils

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Gestiona el permiso de almacenamiento en runtime, recurriendo a Ajustes cuando ya no se puede preguntar. */
object StoragePermission {

    private const val PREFS_NAME = "PocketReaderPrefs"
    private const val KEY_ASKED = "MEDIA_PERMISSION_ASKED"

    /** Permiso que corresponde pedir según la versión del sistema. */
    fun required(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    /** true si el permiso ya está concedido (en total o de forma parcial). */
    fun isGranted(context: Context): Boolean {
        // Android 14+: acceso parcial a imágenes también cuenta como concedido.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            isGranted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        ) {
            return true
        }
        return isGranted(context, required())
    }

    /** true la primera vez que hay que pedir el permiso; marca la pregunta en SharedPreferences. */
    fun needsRequest(context: Context): Boolean {
        if (isGranted(context)) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ASKED, false)) return false
        prefs.edit().putBoolean(KEY_ASKED, true).apply()
        return true
    }

    /** true si el sistema aún puede mostrar su diálogo de permiso. */
    fun canAskAgain(activity: Activity): Boolean =
        activity.shouldShowRequestPermissionRationale(required())

    /** Comprueba si un permiso concreto está concedido. */
    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
}
