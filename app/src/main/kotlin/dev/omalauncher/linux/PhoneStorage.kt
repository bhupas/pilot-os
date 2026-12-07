package dev.omalauncher.linux

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import java.io.File

/**
 * The phone's own storage in Linux, as a computer's files are just there: Downloads, Documents, DCIM and the rest at
 * /sdcard, and ~/Phone in the guest's home. Android only lets an app read them with "All files access", which the
 * user turns on in the system's page for it; [Proot] binds the storage from then on.
 */
object PhoneStorage {
    val ROOT = File("/storage/emulated/0")

    fun granted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ROOT.canRead()
        }

    /** The system's page with this app's "All files access" switch; on Android 10, the app's own page. */
    fun allowIntent(context: Context): Intent {
        val pkg = Uri.parse("package:${context.packageName}")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        }
    }

    /** Android 10's runtime permission, the one [allowIntent] stands in for there. */
    fun legacyPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

/**
 * Linux keeps running with the screen off and in the background, as a computer's programs do: Android's battery
 * optimization otherwise stops the launcher's process, and every Linux app with it, when it hasn't been used a while.
 */
object Background {
    fun unrestricted(context: Context): Boolean = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Android's own yes/no for this app, "Allow app to always run in background?"; its settings list if that's refused. */
    fun allowIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))

    fun settingsIntent(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
}
