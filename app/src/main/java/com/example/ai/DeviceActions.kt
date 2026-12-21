package com.example.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class DeviceToolSpec(
    val name: String,
    val description: String,
    val requiredParams: List<String> = emptyList(),
)

data class DeviceActionResult(
    val success: Boolean,
    val summary: String,
    val payload: JSONObject,
)

/**
 * Play Creator Program compliant local Android device tools using targeted `<queries>`,
 * zero-permission Intents, normal SET_ALARM permission, AudioManager, ClipboardManager,
 * BatteryManager, and ConnectivityManager.
 * No AccessibilityService, QUERY_ALL_PACKAGES, SEND_SMS, or CALL_LOG permissions are used.
 */
object DeviceActions {

    val toolSpecs: List<DeviceToolSpec> = listOf(
        DeviceToolSpec(
            name = "device_get_status",
            description = "Inspect Android device model, OS version, battery percentage, charging state, and active network transport.",
        ),
        DeviceToolSpec(
            name = "device_list_apps",
            description = "List installed launchable apps (display name and packageName), optionally filtered by a search query.",
        ),
        DeviceToolSpec(
            name = "device_open_app",
            description = "Launch an installed app by display name or packageName, optionally passing a deep-link URI.",
        ),
        DeviceToolSpec(
            name = "device_open_url",
            description = "Open an http or https URL in the browser or a specific app package.",
            requiredParams = listOf("url"),
        ),
        DeviceToolSpec(
            name = "device_open_settings",
            description = "Open an Android Settings screen (general, wifi, bluetooth, display, sound, battery, apps, app_details, network, location, security, storage, notifications, date, airplane, accessibility, developer).",
            requiredParams = listOf("screen"),
        ),
        DeviceToolSpec(
            name = "device_set_alarm",
            description = "Create an alarm in the Clock app using 24-hour hour and minute, optional label, and optional weekday names.",
            requiredParams = listOf("hour", "minute"),
        ),
        DeviceToolSpec(
            name = "device_set_timer",
            description = "Start a countdown timer in the Clock app for the specified number of seconds and optional label.",
            requiredParams = listOf("seconds"),
        ),
        DeviceToolSpec(
            name = "device_create_calendar_event",
            description = "Open the Calendar app pre-filled with a new event (title, optional start/end ISO date-time, location, description, allDay).",
            requiredParams = listOf("title"),
        ),
        DeviceToolSpec(
            name = "device_compose_sms",
            description = "Open the SMS messaging app with a pre-filled recipient and message (user confirms sending).",
            requiredParams = listOf("phone_number", "message"),
        ),
        DeviceToolSpec(
            name = "device_dial_number",
            description = "Open the Phone dialer pre-filled with a phone number (user taps Call).",
            requiredParams = listOf("phone_number"),
        ),
        DeviceToolSpec(
            name = "device_open_maps",
            description = "Search for a place/address in Maps or start turn-by-turn navigation.",
            requiredParams = listOf("query"),
        ),
        DeviceToolSpec(
            name = "device_web_search",
            description = "Launch a web search on the device for the given query.",
            requiredParams = listOf("query"),
        ),
        DeviceToolSpec(
            name = "device_open_media_search",
            description = "Search or play music/video by query in media apps (optionally specifying target packageName).",
            requiredParams = listOf("query"),
        ),
        DeviceToolSpec(
            name = "device_open_camera",
            description = "Launch the system camera app in photo or video mode.",
        ),
        DeviceToolSpec(
            name = "device_control_volume",
            description = "Read or adjust device volume for music, ring, alarm, or notification streams.",
            requiredParams = listOf("stream"),
        ),
        DeviceToolSpec(
            name = "device_discover_controllable_apps",
            description = "Scan every visible installed app and list its publicly exported Android Intent contracts (SHARE_TEXT, PROCESS_TEXT, NOTE, EDIT_TEXT, WEB, MAPS, MEDIA, CALENDAR, ALARM, EMAIL, SMS, DIAL, SEARCH, CAMERA, LAUNCH) without using AccessibilityService or QUERY_ALL_PACKAGES.",
        ),
        DeviceToolSpec(
            name = "device_inspect_app_contracts",
            description = "Inspect all public Android Intent control contracts exposed by a specific app (by display name or packageName).",
        ),
        DeviceToolSpec(
            name = "device_create_note",
            description = "Create a note via the standard CREATE_NOTE intent (e.g., Google Keep/Notes), falling back to ACTION_SEND text/plain. Optionally target package_name.",
            requiredParams = listOf("text"),
        ),
        DeviceToolSpec(
            name = "device_process_text",
            description = "Send text directly to an app's Android PROCESS_TEXT handler (translators, notes, editors, dictionaries). Optionally target package_name.",
            requiredParams = listOf("text"),
        ),
        DeviceToolSpec(
            name = "device_share_text",
            description = "Send text via ACTION_SEND to a specific app packageName or the Android share sheet for user-confirmed sharing.",
            requiredParams = listOf("text"),
        ),
        DeviceToolSpec(
            name = "device_copy_clipboard",
            description = "Copy text or generated output into the Android clipboard.",
            requiredParams = listOf("text"),
        ),
        DeviceToolSpec(
            name = "device_read_clipboard",
            description = "Read the current plain-text content from the Android clipboard while MCP Bridge is in the foreground.",
        ),
        DeviceToolSpec(
            name = "device_compose_email",
            description = "Open the email app with a pre-filled recipient, subject, and body (user confirms sending).",
            requiredParams = listOf("to", "subject", "body"),
        ),
    )

    fun isDeviceTool(name: String): Boolean = toolSpecs.any { it.name == name }

    fun execute(context: Context, name: String, args: JSONObject): DeviceActionResult {
        return try {
            when (name) {
                "device_get_status" -> getDeviceStatus(context)
                "device_list_apps" -> DeviceAppTools.listApps(context, args.optString("query"))
                "device_open_app" -> DeviceAppTools.openApp(
                    context = context,
                    appName = args.optString("app_name"),
                    packageName = args.optString("package_name"),
                    deepLinkUri = args.optString("uri"),
                )
                "device_open_url" -> DeviceAppTools.openUrl(
                    context = context,
                    rawUrl = args.optString("url"),
                    targetPackage = args.optString("package_name"),
                )
                "device_open_settings" -> DeviceAppTools.openSettings(
                    context = context,
                    screen = args.optString("screen"),
                    targetPackage = args.optString("package_name"),
                )
                "device_set_alarm" -> setAlarm(context, args)
                "device_set_timer" -> setTimer(context, args)
                "device_create_calendar_event" -> createCalendarEvent(context, args)
                "device_compose_sms" -> composeSms(
                    context = context,
                    phoneNumber = args.optString("phone_number"),
                    message = args.optString("message"),
                )
                "device_dial_number" -> dialNumber(context, args.optString("phone_number"))
                "device_open_maps" -> DeviceAppTools.openMaps(
                    context = context,
                    query = args.optString("query"),
                    navigate = args.optBoolean("navigate", false),
                )
                "device_web_search" -> DeviceAppTools.webSearch(context, args.optString("query"))
                "device_open_media_search" -> DeviceAppTools.mediaSearch(
                    context = context,
                    query = args.optString("query"),
                    targetPackage = args.optString("package_name"),
                )
                "device_open_camera" -> DeviceAppTools.openCamera(context, args.optString("mode", "photo"))
                "device_control_volume" -> controlVolume(context, args)
                "device_discover_controllable_apps" -> AppCapabilityScanner.discoverToolResult(
                    context = context,
                    capabilityFilter = args.optString("capability"),
                    query = args.optString("query"),
                    onlyRichApps = args.optBoolean("only_rich_apps", false),
                )
                "device_inspect_app_contracts" -> AppCapabilityScanner.inspectAppToolResult(
                    context = context,
                    appName = args.optString("app_name"),
                    packageName = args.optString("package_name"),
                )
                "device_create_note" -> createNote(
                    context = context,
                    title = args.optString("title"),
                    text = args.optString("text"),
                    targetPackage = args.optString("package_name"),
                )
                "device_process_text" -> processText(
                    context = context,
                    text = args.optString("text"),
                    targetPackage = args.optString("package_name"),
                )
                "device_share_text" -> shareText(
                    context = context,
                    text = args.optString("text"),
                    title = args.optString("title").ifBlank { "Share from MCP Bridge" },
                    targetPackage = args.optString("package_name"),
                )
                "device_copy_clipboard" -> copyClipboard(
                    context = context,
                    label = args.optString("label").ifBlank { "MCP Bridge" },
                    text = args.optString("text"),
                )
                "device_read_clipboard" -> readClipboard(context)
                "device_compose_email" -> composeEmail(
                    context = context,
                    to = args.optString("to"),
                    subject = args.optString("subject"),
                    body = args.optString("body"),
                )
                else -> DeviceActionResult(
                    success = false,
                    summary = "Unknown device tool: $name",
                    payload = JSONObject().put("error", "Unknown device tool: $name"),
                )
            }
        } catch (e: Exception) {
            DeviceActionResult(
                success = false,
                summary = e.message ?: "Device action failed",
                payload = JSONObject().put("error", e.message ?: "Device action failed"),
            )
        }
    }

    private fun getDeviceStatus(context: Context): DeviceActionResult {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val transport = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Connected"
        }

        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mediaPct = audio?.let {
            val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / max
        }

        val json = JSONObject().apply {
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("androidVersion", Build.VERSION.RELEASE)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("batteryPercent", if (batteryPct >= 0) batteryPct else JSONObject.NULL)
            put("isCharging", isCharging)
            put("networkTransport", transport)
            put("mediaVolumePercent", mediaPct ?: JSONObject.NULL)
        }
        return DeviceActionResult(
            success = true,
            summary = "${Build.MODEL} · Android ${Build.VERSION.RELEASE} · ${if (batteryPct >= 0) "$batteryPct%" else "?"} · $transport",
            payload = json,
        )
    }

    private fun setAlarm(context: Context, args: JSONObject): DeviceActionResult {
        val hour = args.optInt("hour", -1)
        val minute = args.optInt("minute", -1)
        if (hour !in 0..23 || minute !in 0..59) {
            return DeviceActionResult(
                success = false,
                summary = "Alarm hour must be 0-23 and minute 0-59.",
                payload = JSONObject().put("error", "Invalid time"),
            )
        }
        val label = args.optString("label")
        val skipUi = args.optBoolean("skip_ui", false)
        val daysArr = args.optJSONArray("days")
        val dayInts = parseWeekdays(daysArr)

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            if (dayInts.isNotEmpty()) putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(dayInts))
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        val formatted = String.format(Locale.US, "%02d:%02d", hour, minute)
        return DeviceActionResult(
            success = true,
            summary = "Set alarm for $formatted${if (label.isNotBlank()) " ($label)" else ""}",
            payload = JSONObject().put("time", formatted).put("label", label).put("skipUi", skipUi),
        )
    }

    private fun parseWeekdays(arr: JSONArray?): List<Int> {
        if (arr == null) return emptyList()
        val out = mutableListOf<Int>()
        for (i in 0 until arr.length()) {
            when (arr.optString(i).trim().lowercase().take(3)) {
                "sun" -> out.add(Calendar.SUNDAY)
                "mon" -> out.add(Calendar.MONDAY)
                "tue" -> out.add(Calendar.TUESDAY)
                "wed" -> out.add(Calendar.WEDNESDAY)
                "thu" -> out.add(Calendar.THURSDAY)
                "fri" -> out.add(Calendar.FRIDAY)
                "sat" -> out.add(Calendar.SATURDAY)
            }
        }
        return out.distinct()
    }

    private fun setTimer(context: Context, args: JSONObject): DeviceActionResult {
        val seconds = args.optInt("seconds", -1)
        if (seconds <= 0 || seconds > 86_400) {
            return DeviceActionResult(
                success = false,
                summary = "Timer duration must be between 1 and 86400 seconds.",
                payload = JSONObject().put("error", "Invalid timer duration"),
            )
        }
        val label = args.optString("label")
        val skipUi = args.optBoolean("skip_ui", false)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return DeviceActionResult(
            success = true,
            summary = "Started ${seconds}s timer${if (label.isNotBlank()) " ($label)" else ""}",
            payload = JSONObject().put("seconds", seconds).put("label", label),
        )
    }

    private fun createCalendarEvent(context: Context, args: JSONObject): DeviceActionResult {
        val title = args.optString("title").trim()
        if (title.isEmpty()) {
            return DeviceActionResult(
                success = false,
                summary = "Calendar event title cannot be empty.",
                payload = JSONObject().put("error", "Empty title"),
            )
        }
        val startMs = parseDateTimeMs(args.optString("start_iso"))
        val endMs = parseDateTimeMs(args.optString("end_iso"))
        val location = args.optString("location")
        val description = args.optString("description")
        val allDay = args.optBoolean("all_day", false)

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (location.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            if (description.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, description)
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            if (startMs != null) {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs ?: (startMs + 3_600_000L))
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return DeviceActionResult(
            success = true,
            summary = "Opened Calendar draft: $title",
            payload = JSONObject().put("title", title).put("location", location).put("allDay", allDay),
        )
    }

    private fun parseDateTimeMs(raw: String): Long? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'" to true,
            "yyyy-MM-dd'T'HH:mm:ss" to false,
            "yyyy-MM-dd'T'HH:mm" to false,
            "yyyy-MM-dd HH:mm" to false,
            "yyyy-MM-dd" to false,
        )
        for ((pattern, isUtc) in patterns) {
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                if (isUtc) fmt.timeZone = TimeZone.getTimeZone("UTC")
                fmt.parse(clean)?.time?.let { return it }
            } catch (_: Exception) {
                // try next pattern
            }
        }
        return null
    }

    private fun composeSms(context: Context, phoneNumber: String, message: String): DeviceActionResult {
        val number = phoneNumber.trim()
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return DeviceActionResult(
            success = true,
            summary = "Opened SMS draft to ${number.ifBlank { "(recipient)" }}",
            payload = JSONObject().put("phoneNumber", number).put("messageLength", message.length),
        )
    }

    private fun dialNumber(context: Context, phoneNumber: String): DeviceActionResult {
        val number = phoneNumber.trim()
        if (number.isEmpty()) {
            return DeviceActionResult(
                success = false,
                summary = "Phone number cannot be empty.",
                payload = JSONObject().put("error", "Empty phone number"),
            )
        }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return DeviceActionResult(
            success = true,
            summary = "Opened dialer with $number",
            payload = JSONObject().put("phoneNumber", number),
        )
    }

    private fun controlVolume(context: Context, args: JSONObject): DeviceActionResult {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val streamName = args.optString("stream", "music").trim().lowercase()
        val streamType = when (streamName) {
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            else -> AudioManager.STREAM_MUSIC
        }
        val max = audio.getStreamMaxVolume(streamType).coerceAtLeast(1)
        val adjust = args.optString("adjust").trim().lowercase()
        val hasPercent = args.has("percent") && !args.isNull("percent")

        when {
            hasPercent -> {
                val pct = args.optInt("percent", 50).coerceIn(0, 100)
                val targetVol = ((pct / 100.0) * max).toInt().coerceIn(0, max)
                audio.setStreamVolume(streamType, targetVol, AudioManager.FLAG_SHOW_UI)
            }
            adjust == "up" -> audio.adjustStreamVolume(streamType, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            adjust == "down" -> audio.adjustStreamVolume(streamType, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            adjust == "mute" -> audio.adjustStreamVolume(streamType, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            adjust == "unmute" -> audio.adjustStreamVolume(streamType, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
        }

        val current = audio.getStreamVolume(streamType)
        val currentPct = (current * 100) / max
        return DeviceActionResult(
            success = true,
            summary = "$streamName volume is now $currentPct% ($current/$max)",
            payload = JSONObject()
                .put("stream", streamName)
                .put("volume", current)
                .put("maxVolume", max)
                .put("percent", currentPct),
        )
    }

    private fun createNote(
        context: Context,
        title: String,
        text: String,
        targetPackage: String,
    ): DeviceActionResult {
        if (text.isBlank()) {
            return DeviceActionResult(
                success = false,
                summary = "Note text cannot be empty.",
                payload = JSONObject().put("error", "Empty note"),
            )
        }
        val noteIntent = Intent("com.google.android.gms.actions.CREATE_NOTE").apply {
            type = "text/plain"
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
            if (targetPackage.isNotBlank()) setPackage(targetPackage.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(noteIntent)
            DeviceActionResult(
                success = true,
                summary = "Opened note draft${if (targetPackage.isNotBlank()) " in $targetPackage" else ""}",
                payload = JSONObject().put("title", title).put("length", text.length).put("packageName", targetPackage),
            )
        } catch (_: android.content.ActivityNotFoundException) {
            shareText(context, if (title.isNotBlank()) "$title\n\n$text" else text, "Save note", targetPackage)
        }
    }

    private fun processText(
        context: Context,
        text: String,
        targetPackage: String,
    ): DeviceActionResult {
        if (text.isBlank()) {
            return DeviceActionResult(
                success = false,
                summary = "Text cannot be empty.",
                payload = JSONObject().put("error", "Empty text"),
            )
        }
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            if (targetPackage.isNotBlank()) setPackage(targetPackage.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            val target = if (targetPackage.isNotBlank()) intent else {
                Intent.createChooser(intent, "Process text with…").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(target)
            DeviceActionResult(
                success = true,
                summary = "Sent ${text.length} chars to PROCESS_TEXT${if (targetPackage.isNotBlank()) " ($targetPackage)" else ""}",
                payload = JSONObject().put("length", text.length).put("packageName", targetPackage),
            )
        } catch (_: android.content.ActivityNotFoundException) {
            DeviceActionResult(
                success = false,
                summary = "No app handles PROCESS_TEXT${if (targetPackage.isNotBlank()) " for $targetPackage" else ""}.",
                payload = JSONObject().put("error", "No PROCESS_TEXT handler"),
            )
        }
    }

    private fun shareText(
        context: Context,
        text: String,
        title: String,
        targetPackage: String,
    ): DeviceActionResult {
        if (text.isBlank()) {
            return DeviceActionResult(
                success = false,
                summary = "Share text cannot be empty.",
                payload = JSONObject().put("error", "Empty text"),
            )
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (targetPackage.isNotBlank()) {
                setPackage(targetPackage.trim())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return if (targetPackage.isNotBlank()) {
            try {
                context.startActivity(sendIntent)
                DeviceActionResult(
                    success = true,
                    summary = "Sent ${text.length} chars to $targetPackage",
                    payload = JSONObject().put("sharedChars", text.length).put("packageName", targetPackage),
                )
            } catch (_: android.content.ActivityNotFoundException) {
                val fallback = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(
                    Intent.createChooser(fallback, title).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                )
                DeviceActionResult(
                    success = true,
                    summary = "$targetPackage didn't accept text; opened share sheet",
                    payload = JSONObject().put("sharedChars", text.length).put("fallbackChooser", true),
                )
            }
        } else {
            val chooser = Intent.createChooser(sendIntent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            DeviceActionResult(
                success = true,
                summary = "Opened share sheet (${text.length} chars)",
                payload = JSONObject().put("sharedChars", text.length),
            )
        }
    }

    private fun copyClipboard(context: Context, label: String, text: String): DeviceActionResult {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        return DeviceActionResult(
            success = true,
            summary = "Copied ${text.length} chars to clipboard",
            payload = JSONObject().put("copiedChars", text.length).put("label", label),
        )
    }

    private fun readClipboard(context: Context): DeviceActionResult {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        } else {
            ""
        }
        return DeviceActionResult(
            success = true,
            summary = if (text.isEmpty()) "Clipboard is empty" else "Read ${text.length} chars from clipboard",
            payload = JSONObject().put("text", text).put("length", text.length),
        )
    }

    private fun composeEmail(
        context: Context,
        to: String,
        subject: String,
        body: String,
    ): DeviceActionResult {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            if (to.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(to.trim()))
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return DeviceActionResult(
            success = true,
            summary = "Opened email draft to ${to.ifBlank { "(recipient)" }}",
            payload = JSONObject().put("to", to).put("subject", subject),
        )
    }
}
