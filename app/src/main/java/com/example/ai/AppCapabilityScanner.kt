package com.example.ai

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject

enum class AppCapability(
    val label: String,
    val contractDescription: String,
) {
    LAUNCH("Launch", "Opens app main activity"),
    SHARE_TEXT("Share Text", "Receives text via ACTION_SEND"),
    SHARE_IMAGE("Share Image", "Receives images via ACTION_SEND"),
    PROCESS_TEXT("Process Text", "Handles selected text via PROCESS_TEXT"),
    NOTE("Notes", "Accepts CREATE_NOTE actions"),
    EDIT_TEXT("Edit Text", "Opens/edits plain text files"),
    WEB("Web Links", "Handles http/https links"),
    MAPS("Maps", "Handles geo: map/navigation links"),
    MEDIA("Media", "Accepts MEDIA_PLAY_FROM_SEARCH"),
    CALENDAR("Calendar", "Accepts event INSERT drafts"),
    ALARM("Alarm/Timer", "Handles SET_ALARM / SET_TIMER"),
    EMAIL("Email", "Handles mailto: compose drafts"),
    SMS("SMS", "Handles smsto: compose drafts"),
    DIAL("Dialer", "Handles tel: dial drafts"),
    SEARCH("Search", "Handles WEB_SEARCH queries"),
    CAMERA("Camera", "Handles photo/video capture"),
}

data class ControllableAppInfo(
    val appName: String,
    val packageName: String,
    val capabilities: List<AppCapability>,
) {
    val actionCapabilityCount: Int
        get() = capabilities.count { it != AppCapability.LAUNCH }
}

data class CapabilityScanReport(
    val apps: List<ControllableAppInfo>,
    val countsByCapability: Map<AppCapability, Int>,
)

/**
 * Discovers every installed app and its publicly exported Android Intent contracts
 * strictly without AccessibilityService or QUERY_ALL_PACKAGES.
 */
object AppCapabilityScanner {

    private data class ContractProbe(
        val capability: AppCapability,
        val intent: Intent,
    )

    private fun buildProbes(): List<ContractProbe> = listOf(
        ContractProbe(
            AppCapability.LAUNCH,
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        ),
        ContractProbe(
            AppCapability.SHARE_TEXT,
            Intent(Intent.ACTION_SEND).setType("text/plain"),
        ),
        ContractProbe(
            AppCapability.SHARE_IMAGE,
            Intent(Intent.ACTION_SEND).setType("image/*"),
        ),
        ContractProbe(
            AppCapability.PROCESS_TEXT,
            Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"),
        ),
        ContractProbe(
            AppCapability.NOTE,
            Intent("com.google.android.gms.actions.CREATE_NOTE").setType("text/plain"),
        ),
        ContractProbe(
            AppCapability.EDIT_TEXT,
            Intent(Intent.ACTION_EDIT).setType("text/plain"),
        ),
        ContractProbe(
            AppCapability.WEB,
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),
        ),
        ContractProbe(
            AppCapability.MAPS,
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=coffee")),
        ),
        ContractProbe(
            AppCapability.MEDIA,
            Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH),
        ),
        ContractProbe(
            AppCapability.CALENDAR,
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI),
        ),
        ContractProbe(
            AppCapability.ALARM,
            Intent(AlarmClock.ACTION_SET_ALARM),
        ),
        ContractProbe(
            AppCapability.ALARM,
            Intent(AlarmClock.ACTION_SET_TIMER),
        ),
        ContractProbe(
            AppCapability.EMAIL,
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")),
        ),
        ContractProbe(
            AppCapability.SMS,
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        ),
        ContractProbe(
            AppCapability.DIAL,
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:5550100")),
        ),
        ContractProbe(
            AppCapability.SEARCH,
            Intent(Intent.ACTION_WEB_SEARCH),
        ),
        ContractProbe(
            AppCapability.CAMERA,
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        ),
        ContractProbe(
            AppCapability.CAMERA,
            Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA),
        ),
    )

    fun scan(context: Context): CapabilityScanReport {
        val pm = context.packageManager
        val namesByPkg = mutableMapOf<String, String>()
        val capsByPkg = mutableMapOf<String, MutableSet<AppCapability>>()

        buildProbes().forEach { probe ->
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(probe.intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe.intent, 0)
            }
            resolved.forEach { info ->
                val pkg = info.activityInfo?.packageName ?: return@forEach
                if (pkg == context.packageName) return@forEach
                val caps = capsByPkg.getOrPut(pkg) { linkedSetOf() }
                caps.add(probe.capability)
                if (pkg !in namesByPkg) {
                    val appLabel = try {
                        info.activityInfo.applicationInfo?.loadLabel(pm)?.toString()
                    } catch (_: Exception) {
                        null
                    }
                    val actLabel = try {
                        info.loadLabel(pm).toString()
                    } catch (_: Exception) {
                        null
                    }
                    namesByPkg[pkg] = appLabel?.trim().takeUnless { it.isNullOrBlank() }
                        ?: actLabel?.trim().takeUnless { it.isNullOrBlank() }
                        ?: pkg
                }
            }
        }

        val apps = capsByPkg.entries
            .map { (pkg, caps) ->
                ControllableAppInfo(
                    appName = namesByPkg[pkg] ?: pkg,
                    packageName = pkg,
                    capabilities = caps.sortedBy { it.ordinal },
                )
            }
            .sortedWith(
                compareByDescending<ControllableAppInfo> { it.actionCapabilityCount }
                    .thenBy { it.appName.lowercase() }
            )

        val counts = mutableMapOf<AppCapability, Int>()
        AppCapability.entries.forEach { cap ->
            val c = apps.count { cap in it.capabilities }
            if (c > 0) counts[cap] = c
        }

        return CapabilityScanReport(
            apps = apps,
            countsByCapability = counts,
        )
    }

    fun discoverToolResult(
        context: Context,
        capabilityFilter: String,
        query: String,
        onlyRichApps: Boolean,
    ): DeviceActionResult {
        val report = scan(context)
        val capEnum = AppCapability.entries.firstOrNull {
            it.name.equals(capabilityFilter.trim(), ignoreCase = true) ||
                it.label.equals(capabilityFilter.trim(), ignoreCase = true)
        }
        val q = query.trim().lowercase()

        val filtered = report.apps.filter { app ->
            val matchesCap = capEnum == null || capEnum in app.capabilities
            val matchesRich = !onlyRichApps || app.actionCapabilityCount > 0
            val matchesQuery = q.isEmpty() ||
                app.appName.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            matchesCap && matchesRich && matchesQuery
        }

        val capped = filtered.take(80)
        val appsJson = JSONArray().apply {
            capped.forEach { app ->
                put(
                    JSONObject()
                        .put("app", app.appName)
                        .put("packageName", app.packageName)
                        .put("capabilities", JSONArray(app.capabilities.map { it.name }))
                )
            }
        }

        val summaryCounts = JSONObject().apply {
            report.countsByCapability.forEach { (cap, count) ->
                put(cap.name, count)
            }
        }

        val richCount = report.apps.count { it.actionCapabilityCount > 0 }
        return DeviceActionResult(
            success = true,
            summary = "Found ${filtered.size} controllable apps ($richCount with action contracts beyond launch)",
            payload = JSONObject()
                .put("totalVisibleApps", report.apps.size)
                .put("richControllableApps", richCount)
                .put("matchedCount", filtered.size)
                .put("returnedCount", capped.size)
                .put("capabilityCounts", summaryCounts)
                .put("apps", appsJson),
        )
    }

    fun inspectAppToolResult(
        context: Context,
        appName: String,
        packageName: String,
    ): DeviceActionResult {
        val report = scan(context)
        val cleanPkg = packageName.trim()
        val cleanName = appName.trim().lowercase()

        val match = when {
            cleanPkg.isNotEmpty() -> report.apps.firstOrNull { it.packageName.equals(cleanPkg, ignoreCase = true) }
            cleanName.isNotEmpty() -> report.apps.firstOrNull { it.appName.lowercase() == cleanName }
                ?: report.apps.firstOrNull { it.appName.lowercase().startsWith(cleanName) }
                ?: report.apps.firstOrNull {
                    it.appName.lowercase().contains(cleanName) || it.packageName.lowercase().contains(cleanName)
                }
            else -> null
        } ?: return DeviceActionResult(
            success = false,
            summary = "No visible app matched \"${cleanPkg.ifEmpty { appName }}\".",
            payload = JSONObject().put("error", "App not found"),
        )

        val capsDetail = JSONArray().apply {
            match.capabilities.forEach { cap ->
                put(
                    JSONObject()
                        .put("capability", cap.name)
                        .put("label", cap.label)
                        .put("description", cap.contractDescription)
                )
            }
        }

        return DeviceActionResult(
            success = true,
            summary = "${match.appName}: ${match.capabilities.size} public Intent contract${if (match.capabilities.size == 1) "" else "s"}",
            payload = JSONObject()
                .put("app", match.appName)
                .put("packageName", match.packageName)
                .put("capabilities", capsDetail),
        )
    }
}
