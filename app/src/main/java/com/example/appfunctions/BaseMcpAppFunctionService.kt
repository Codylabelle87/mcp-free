package com.example.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.example.ai.AppCapabilityScanner
import com.example.ai.DeviceActions
import com.example.data.db.McpDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Secondary AppFunctions bridge exporting safe, non-accessibility MCP Bridge actions
 * to Android's intelligence system and compatible AI agents (e.g., Gemini on Android 16+).
 * Never exposes OAuth tokens, refresh tokens, client secrets, or static Bearer tokens.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "McpBridgeAppFunctionService",
    appFunctionXmlFileName = "mcp_bridge_app_function_service",
)
abstract class BaseMcpAppFunctionService : AppFunctionService() {

    /**
     * Reads current Android device model, OS version, battery percentage, charging state,
     * network transport, and media volume percentage.
     *
     * @return Current device status snapshot.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getDeviceStatus(): DeviceStatusResponse = withContext(Dispatchers.IO) {
        val result = DeviceActions.execute(applicationContext, "device_get_status", JSONObject())
        val p = result.payload
        DeviceStatusResponse(
            manufacturer = p.optString("manufacturer"),
            model = p.optString("model"),
            androidVersion = p.optString("androidVersion"),
            batteryPercent = if (p.isNull("batteryPercent")) -1 else p.optInt("batteryPercent", -1),
            isCharging = p.optBoolean("isCharging", false),
            networkTransport = p.optString("networkTransport"),
            mediaVolumePercent = if (p.isNull("mediaVolumePercent")) -1 else p.optInt("mediaVolumePercent", -1),
        )
    }

    /**
     * Lists installed apps visible via targeted Android Intent queries along with their
     * publicly exported control contracts (LAUNCH, SHARE_TEXT, PROCESS_TEXT, NOTE, MAPS,
     * CALENDAR, ALARM, EMAIL, SMS, DIAL, MEDIA, SEARCH, CAMERA, WEB).
     *
     * @param capabilityFilter Optional capability filter name such as NOTE, SHARE_TEXT, or MAPS.
     * @param searchQuery Optional substring filter for app name or package name.
     * @param onlyActionApps When true, omits launch-only apps and returns only apps accepting action Intents.
     * @return Matched controllable apps and their supported Intent contract labels.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun listControllableApps(
        capabilityFilter: String? = null,
        searchQuery: String? = null,
        onlyActionApps: Boolean = false,
    ): ControllableAppsResponse = withContext(Dispatchers.IO) {
        val report = AppCapabilityScanner.scan(applicationContext)
        val filterCap = capabilityFilter?.trim().orEmpty()
        val query = searchQuery?.trim()?.lowercase().orEmpty()
        val matched = report.apps.filter { app ->
            val capOk = filterCap.isEmpty() || app.capabilities.any {
                it.name.equals(filterCap, ignoreCase = true) || it.label.equals(filterCap, ignoreCase = true)
            }
            val richOk = !onlyActionApps || app.actionCapabilityCount > 0
            val qOk = query.isEmpty() ||
                app.appName.lowercase().contains(query) ||
                app.packageName.lowercase().contains(query)
            capOk && richOk && qOk
        }
        ControllableAppsResponse(
            totalMatched = matched.size,
            apps = matched.take(40).map { app ->
                ControllableAppItem(
                    appName = app.appName,
                    packageName = app.packageName,
                    capabilities = app.capabilities.map { it.name },
                )
            },
        )
    }

    /**
     * Launches an installed Android app by display name or package name, optionally opening a deep-link URI.
     *
     * @param appName Display name of the app to launch when packageName is not known.
     * @param packageName Exact Android package name to launch.
     * @param deepLinkUri Optional deep-link URI to pass to the target app.
     * @return Outcome summarizing the launched app.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openApp(
        appName: String? = null,
        packageName: String? = null,
        deepLinkUri: String? = null,
    ): ActionOutcome = withContext(Dispatchers.Main) {
        val name = appName?.trim().orEmpty()
        val pkg = packageName?.trim().orEmpty()
        if (name.isEmpty() && pkg.isEmpty()) {
            throw AppFunctionInvalidArgumentException("Provide either appName or packageName.")
        }
        val args = JSONObject()
            .put("app_name", name)
            .put("package_name", pkg)
            .put("uri", deepLinkUri?.trim().orEmpty())
        val result = DeviceActions.execute(applicationContext, "device_open_app", args)
        if (!result.success) {
            throw AppFunctionElementNotFoundException(result.summary)
        }
        ActionOutcome(
            summary = result.summary,
            target = result.payload.optString("packageName"),
        )
    }

    /**
     * Opens a specific Android Settings page such as wifi, bluetooth, display, sound, battery,
     * apps, location, security, storage, notifications, or general.
     *
     * @param screen Settings screen identifier to open.
     * @param packageName Optional package name used for app_details or notifications settings.
     * @return Outcome describing the opened Settings screen.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openSettingsScreen(
        screen: String,
        packageName: String? = null,
    ): ActionOutcome = withContext(Dispatchers.Main) {
        val clean = screen.trim().ifEmpty { "general" }
        val args = JSONObject()
            .put("screen", clean)
            .put("package_name", packageName?.trim().orEmpty())
        val result = DeviceActions.execute(applicationContext, "device_open_settings", args)
        if (!result.success) {
            throw AppFunctionInvalidArgumentException(result.summary)
        }
        ActionOutcome(summary = result.summary, target = clean)
    }

    /**
     * Starts a countdown timer in the Clock app.
     *
     * @param durationSeconds Timer duration in seconds between 1 and 86400.
     * @param label Optional label for the timer.
     * @return Outcome confirming timer creation.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setTimer(
        durationSeconds: Int,
        label: String? = null,
    ): ActionOutcome = withContext(Dispatchers.Main) {
        if (durationSeconds !in 1..86_400) {
            throw AppFunctionInvalidArgumentException("durationSeconds must be between 1 and 86400.")
        }
        val args = JSONObject()
            .put("seconds", durationSeconds)
            .put("label", label?.trim().orEmpty())
            .put("skip_ui", false)
        val result = DeviceActions.execute(applicationContext, "device_set_timer", args)
        if (!result.success) {
            throw AppFunctionInvalidArgumentException(result.summary)
        }
        ActionOutcome(summary = result.summary, target = "${durationSeconds}s")
    }

    /**
     * Creates an alarm in the Clock app using 24-hour time.
     *
     * @param hour Hour in 24-hour format (0 to 23).
     * @param minute Minute (0 to 59).
     * @param label Optional alarm label.
     * @return Outcome confirming alarm creation.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setAlarm(
        hour: Int,
        minute: Int,
        label: String? = null,
    ): ActionOutcome = withContext(Dispatchers.Main) {
        if (hour !in 0..23 || minute !in 0..59) {
            throw AppFunctionInvalidArgumentException("hour must be 0-23 and minute 0-59.")
        }
        val args = JSONObject()
            .put("hour", hour)
            .put("minute", minute)
            .put("label", label?.trim().orEmpty())
            .put("skip_ui", false)
        val result = DeviceActions.execute(applicationContext, "device_set_alarm", args)
        if (!result.success) {
            throw AppFunctionInvalidArgumentException(result.summary)
        }
        ActionOutcome(summary = result.summary, target = result.payload.optString("time"))
    }

    /**
     * Reads or changes the volume of an Android audio stream.
     *
     * @param stream Audio stream name: music, ring, alarm, or notification.
     * @param percent Optional target volume percentage from 0 to 100. Pass -1 to leave unchanged.
     * @param adjust Optional relative adjustment: up, down, mute, or unmute.
     * @return Resulting volume reading for the audio stream.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun adjustVolume(
        stream: String,
        percent: Int = -1,
        adjust: String? = null,
    ): VolumeResponse = withContext(Dispatchers.Main) {
        val cleanStream = stream.trim().lowercase().ifEmpty { "music" }
        val args = JSONObject().put("stream", cleanStream)
        if (percent in 0..100) args.put("percent", percent)
        if (!adjust.isNullOrBlank()) args.put("adjust", adjust.trim().lowercase())
        val result = DeviceActions.execute(applicationContext, "device_control_volume", args)
        if (!result.success) {
            throw AppFunctionInvalidArgumentException(result.summary)
        }
        val p = result.payload
        VolumeResponse(
            stream = p.optString("stream"),
            percent = p.optInt("percent"),
            level = p.optInt("volume"),
            maxLevel = p.optInt("maxVolume"),
        )
    }

    /**
     * Opens a notes app draft using the CREATE_NOTE intent (or ACTION_SEND fallback).
     *
     * @param text Body text of the note.
     * @param title Optional title of the note.
     * @param packageName Optional target notes app package name.
     * @return Outcome confirming the note draft handoff.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun createNote(
        text: String,
        title: String? = null,
        packageName: String? = null,
    ): ActionOutcome = withContext(Dispatchers.Main) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            throw AppFunctionInvalidArgumentException("Note text cannot be empty.")
        }
        val args = JSONObject()
            .put("text", cleanText)
            .put("title", title?.trim().orEmpty())
            .put("package_name", packageName?.trim().orEmpty())
        val result = DeviceActions.execute(applicationContext, "device_create_note", args)
        if (!result.success) {
            throw AppFunctionInvalidArgumentException(result.summary)
        }
        ActionOutcome(summary = result.summary, target = packageName?.trim().orEmpty())
    }

    /**
     * Returns non-secret metadata for remote MCP servers configured in MCP Bridge.
     * Does not expose OAuth tokens, refresh tokens, client secrets, or API keys.
     *
     * @return Configured MCP server summaries.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun listConfiguredMcpServers(): McpServersResponse = withContext(Dispatchers.IO) {
        val dao = McpDatabase.getInstance(applicationContext).mcpDao()
        val servers = dao.observeServers().first()
        McpServersResponse(
            count = servers.size,
            servers = servers.map { s ->
                ConfiguredServerItem(
                    name = s.name,
                    url = s.url,
                    authMode = s.authMode,
                    status = s.lastStatus,
                    toolCount = s.toolCount,
                )
            },
        )
    }
}
