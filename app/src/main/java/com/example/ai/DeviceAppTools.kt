package com.example.ai

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Play Creator Program compliant app discovery and launching helpers using targeted
 * `<queries>` intent filters and zero-permission Android Intents.
 */
internal object DeviceAppTools {

    private data class LaunchableApp(
        val label: String,
        val packageName: String,
    )

    private fun queryLaunchableApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm).toString().trim().ifBlank { pkg }
                LaunchableApp(label = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun listApps(context: Context, query: String): DeviceActionResult {
        val apps = queryLaunchableApps(context)
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            apps
        } else {
            apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        }
        val capped = filtered.take(60)
        val array = JSONArray().apply {
            capped.forEach { app ->
                put(JSONObject().put("name", app.label).put("packageName", app.packageName))
            }
        }
        return DeviceActionResult(
            success = true,
            summary = if (q.isEmpty()) "Found ${apps.size} launchable apps" else "Found ${filtered.size} matching apps for \"$query\"",
            payload = JSONObject()
                .put("totalCount", filtered.size)
                .put("returnedCount", capped.size)
                .put("apps", array),
        )
    }

    fun openApp(
        context: Context,
        appName: String,
        packageName: String,
        deepLinkUri: String,
    ): DeviceActionResult {
        val apps = queryLaunchableApps(context)
        val cleanPkg = packageName.trim()
        val cleanName = appName.trim()
        val cleanUri = deepLinkUri.trim()

        val target = when {
            cleanPkg.isNotEmpty() -> apps.firstOrNull { it.packageName.equals(cleanPkg, ignoreCase = true) }
                ?: LaunchableApp(label = cleanPkg, packageName = cleanPkg)
            cleanName.isNotEmpty() -> {
                val lower = cleanName.lowercase()
                apps.firstOrNull { it.label.lowercase() == lower }
                    ?: apps.firstOrNull { it.label.lowercase().startsWith(lower) }
                    ?: apps.firstOrNull { it.label.lowercase().contains(lower) || it.packageName.lowercase().contains(lower) }
            }
            else -> null
        }

        if (target == null) {
            return DeviceActionResult(
                success = false,
                summary = "No app matched \"${cleanName.ifEmpty { cleanPkg }}\". Call device_list_apps first.",
                payload = JSONObject()
                    .put("error", "App not found")
                    .put("requested", cleanName.ifEmpty { cleanPkg }),
            )
        }

        if (cleanUri.isNotEmpty()) {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(cleanUri)).apply {
                setPackage(target.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(viewIntent)
                DeviceActionResult(
                    success = true,
                    summary = "Opened ${target.label} with $cleanUri",
                    payload = JSONObject()
                        .put("app", target.label)
                        .put("packageName", target.packageName)
                        .put("uri", cleanUri),
                )
            } catch (_: ActivityNotFoundException) {
                launchByPackage(context, target)
            }
        }

        return launchByPackage(context, target)
    }

    private fun launchByPackage(context: Context, target: LaunchableApp): DeviceActionResult {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(target.packageName)
            ?: return DeviceActionResult(
                success = false,
                summary = "Could not find a launchable entry for ${target.packageName}.",
                payload = JSONObject().put("error", "Package not launchable").put("packageName", target.packageName),
            )
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return DeviceActionResult(
            success = true,
            summary = "Launched ${target.label}",
            payload = JSONObject().put("app", target.label).put("packageName", target.packageName),
        )
    }

    fun openUrl(context: Context, rawUrl: String, targetPackage: String): DeviceActionResult {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
            return DeviceActionResult(
                success = false,
                summary = "Only http:// or https:// URLs are allowed.",
                payload = JSONObject().put("error", "Invalid URL scheme"),
            )
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (targetPackage.isNotBlank()) setPackage(targetPackage.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (targetPackage.isNotBlank()) {
                val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            } else {
                throw ActivityNotFoundException("No browser available to open $trimmed")
            }
        }
        return DeviceActionResult(
            success = true,
            summary = "Opened $trimmed",
            payload = JSONObject().put("openedUrl", trimmed),
        )
    }

    fun openSettings(context: Context, screen: String, targetPackage: String): DeviceActionResult {
        val key = screen.trim().lowercase()
        val intent = if (key == "app_details" && targetPackage.isNotBlank()) {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", targetPackage.trim(), null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            val action = when (key) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display" -> Settings.ACTION_DISPLAY_SETTINGS
                "sound" -> Settings.ACTION_SOUND_SETTINGS
                "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                "network" -> Settings.ACTION_WIRELESS_SETTINGS
                "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                "security" -> Settings.ACTION_SECURITY_SETTINGS
                "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                "notifications" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Settings.ACTION_APP_NOTIFICATION_SETTINGS
                } else {
                    Settings.ACTION_SETTINGS
                }
                "date" -> Settings.ACTION_DATE_SETTINGS
                "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            Intent(action).apply {
                if (key == "notifications" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    putExtra(Settings.EXTRA_APP_PACKAGE, targetPackage.ifBlank { context.packageName })
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
        return DeviceActionResult(
            success = true,
            summary = "Opened Android Settings (${key.ifBlank { "general" }})",
            payload = JSONObject().put("openedSettings", key.ifBlank { "general" }),
        )
    }

    fun openMaps(context: Context, query: String, navigate: Boolean): DeviceActionResult {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return DeviceActionResult(
                success = false,
                summary = "Maps query cannot be empty.",
                payload = JSONObject().put("error", "Empty query"),
            )
        }
        val encoded = Uri.encode(clean)
        val uri = if (navigate) Uri.parse("google.navigation:q=$encoded") else Uri.parse("geo:0,0?q=$encoded")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionResult(
                success = true,
                summary = if (navigate) "Started navigation to $clean" else "Opened Maps for \"$clean\"",
                payload = JSONObject().put("query", clean).put("navigate", navigate),
            )
        } catch (_: ActivityNotFoundException) {
            val webUrl = "https://www.google.com/maps/search/?api=1&query=$encoded"
            openUrl(context, webUrl, "")
        }
    }

    fun webSearch(context: Context, query: String): DeviceActionResult {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return DeviceActionResult(
                success = false,
                summary = "Search query cannot be empty.",
                payload = JSONObject().put("error", "Empty query"),
            )
        }
        val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, clean)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionResult(
                success = true,
                summary = "Searched web for \"$clean\"",
                payload = JSONObject().put("query", clean),
            )
        } catch (_: ActivityNotFoundException) {
            openUrl(context, "https://www.google.com/search?q=${Uri.encode(clean)}", "")
        }
    }

    fun mediaSearch(context: Context, query: String, targetPackage: String): DeviceActionResult {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return DeviceActionResult(
                success = false,
                summary = "Media query cannot be empty.",
                payload = JSONObject().put("error", "Empty query"),
            )
        }
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(SearchManager.QUERY, clean)
            if (targetPackage.isNotBlank()) setPackage(targetPackage.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionResult(
                success = true,
                summary = "Sent media query \"$clean\"${if (targetPackage.isNotBlank()) " to $targetPackage" else ""}",
                payload = JSONObject().put("query", clean).put("packageName", targetPackage),
            )
        } catch (_: ActivityNotFoundException) {
            openUrl(context, "https://www.youtube.com/results?search_query=${Uri.encode(clean)}", "")
        }
    }

    fun openCamera(context: Context, mode: String): DeviceActionResult {
        val isVideo = mode.trim().equals("video", ignoreCase = true)
        val action = if (isVideo) {
            MediaStore.INTENT_ACTION_VIDEO_CAMERA
        } else {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }
        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return DeviceActionResult(
            success = true,
            summary = "Opened camera (${if (isVideo) "video" else "photo"} mode)",
            payload = JSONObject().put("mode", if (isVideo) "video" else "photo"),
        )
    }
}
