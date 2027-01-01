package com.darmix.darmixmp3

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings

object DownloadPermissions {

    fun pending(context: Context): Array<String> {
        val app = context.applicationContext as DarmixMp3App
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                val missing = !granted(context, Manifest.permission.POST_NOTIFICATIONS)
                if (missing && !app.settings.notificationsRequested) {
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    emptyArray()
                }
            }
            !canSave(context) -> arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            else -> emptyArray()
        }
    }

    fun onResult(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (context.applicationContext as DarmixMp3App).settings.notificationsRequested = true
        }
    }

    fun canSave(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            granted(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)

    fun openSettings(activity: Activity) {
        if (activity.shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) return
        activity.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.packageName, null)
            )
        )
    }

    private fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
