package com.example.appfunctions

import androidx.appfunctions.AppFunctionSerializable

/** Snapshot of basic Android device health and connectivity. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class DeviceStatusResponse(
    /** Device manufacturer name. */
    val manufacturer: String,
    /** Device hardware model name. */
    val model: String,
    /** Android OS release version string. */
    val androidVersion: String,
    /** Battery percentage from 0 to 100, or -1 if unavailable. */
    val batteryPercent: Int,
    /** Whether the device is currently charging or full. */
    val isCharging: Boolean,
    /** Active network transport label such as Wi-Fi, Cellular, VPN, or Offline. */
    val networkTransport: String,
    /** Current media volume percentage from 0 to 100, or -1 if unavailable. */
    val mediaVolumePercent: Int,
)

/** Describes an installed app and its publicly exported Android Intent capabilities. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ControllableAppItem(
    /** User-visible display name of the app. */
    val appName: String,
    /** Android package identifier of the app. */
    val packageName: String,
    /** List of public Android Intent capability names supported by the app. */
    val capabilities: List<String>,
)

/** Result of scanning installed apps for non-accessibility Android Intent contracts. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ControllableAppsResponse(
    /** Total number of matched visible apps. */
    val totalMatched: Int,
    /** Matching apps and their supported Intent capability contracts. */
    val apps: List<ControllableAppItem>,
)

/** Generic outcome returned by a device control AppFunction. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ActionOutcome(
    /** Human-readable summary of what happened. */
    val summary: String,
    /** Optional package name or target identifier involved in the action. */
    val target: String,
)

/** Current volume reading for an Android audio stream. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class VolumeResponse(
    /** Audio stream name such as music, ring, alarm, or notification. */
    val stream: String,
    /** Current volume percentage from 0 to 100. */
    val percent: Int,
    /** Current raw volume step. */
    val level: Int,
    /** Maximum raw volume step for this stream. */
    val maxLevel: Int,
)

/** Non-secret summary of a remote MCP server configured in MCP Bridge. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ConfiguredServerItem(
    /** Display name of the configured MCP server. */
    val name: String,
    /** Endpoint URL of the configured MCP server. */
    val url: String,
    /** Authentication mode label (OAUTH_PKCE, BEARER_TOKEN, or NONE). */
    val authMode: String,
    /** Last recorded connection status (CONNECTED, AUTH_REQUIRED, DISCONNECTED, ERROR). */
    val status: String,
    /** Number of discovered tools from the last successful connection. */
    val toolCount: Int,
)

/** Read-only list of non-secret MCP server configurations stored locally. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class McpServersResponse(
    /** Total number of configured MCP servers. */
    val count: Int,
    /** Configured server entries without any secrets or tokens. */
    val servers: List<ConfiguredServerItem>,
)
