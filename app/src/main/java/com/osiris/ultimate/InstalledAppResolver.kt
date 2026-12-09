package com.osiris.ultimate

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.Locale

internal data class LaunchableApp(
    val label: String,
    val packageName: String,
    val activityName: String
) {
    fun createIntent(): Intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        setClassName(packageName, activityName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** Finds launchable apps by visible launcher label; chat text never supplies a package or intent. */
internal object InstalledAppResolver {
    fun find(context: Context, requestedName: String): List<LaunchableApp> {
        val query = requestedName.trim().lowercase(Locale.ROOT)
        if (query.isBlank()) return emptyList()
        val packageManager = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        val apps = resolved.mapNotNull { info ->
            val activity = info.activityInfo ?: return@mapNotNull null
            val label = info.loadLabel(packageManager)?.toString()?.trim().orEmpty()
            if (label.isBlank() || activity.packageName.isBlank() || activity.name.isBlank()) {
                null
            } else {
                LaunchableApp(label, activity.packageName, activity.name)
            }
        }.distinctBy { it.packageName }
        val exact = apps.filter { it.label.lowercase(Locale.ROOT) == query }
        return (if (exact.isNotEmpty()) exact else apps.filter {
            it.label.lowercase(Locale.ROOT).contains(query)
        }).sortedBy { it.label.lowercase(Locale.ROOT) }
    }
}
