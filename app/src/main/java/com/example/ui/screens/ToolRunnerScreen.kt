package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.JsonPrettyFormatter
import com.example.data.model.McpTool
import com.example.data.model.ToolCallResult
import com.example.data.model.ToolProperty
import com.example.ui.components.CodeBlockCard
import com.example.ui.components.HttpStatusBadge
import com.example.ui.theme.MonoBodyStyle
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun ToolRunnerScreen(
    tool: McpTool,
    isExecuting: Boolean,
    result: ToolCallResult?,
    errorMessage: String?,
    onExecute: (JSONObject) -> Unit,
    onCopyText: (String, String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    var rawMode by remember(tool.name) { mutableStateOf(tool.properties.isEmpty()) }
    var rawJsonText by remember(tool.name) {
        mutableStateOf(buildSampleJson(tool.properties))
    }
    var localError by remember(tool.name) { mutableStateOf<String?>(null) }
    var showRawResponse by remember(tool.name) { mutableStateOf(false) }

    val formValues = remember(tool.name) {
        mutableStateMapOf<String, String>().apply {
            tool.properties.forEach { prop ->
                prop.defaultValue?.let { put(prop.name, it) }
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("tool_runner_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tool.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (tool.description.isNotBlank()) {
                        Text(
                            text = tool.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = !rawMode,
                    onClick = { rawMode = false; localError = null },
                    label = { Text("Smart Form") },
                    leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.testTag("mode_smart_form_chip"),
                )
                FilterChip(
                    selected = rawMode,
                    onClick = { rawMode = true; localError = null },
                    label = { Text("Raw JSON") },
                    leadingIcon = { Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.testTag("mode_raw_json_chip"),
                )
            }

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (rawMode) {
                        OutlinedTextField(
                            value = rawJsonText,
                            onValueChange = { rawJsonText = it; localError = null },
                            label = { Text("Arguments JSON") },
                            minLines = 5,
                            maxLines = 12,
                            textStyle = MonoBodyStyle,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tool_raw_json_input"),
                        )
                        OutlinedButton(
                            onClick = {
                                rawJsonText = JsonPrettyFormatter.format(rawJsonText.ifBlank { "{}" })
                            },
                            modifier = Modifier.testTag("format_json_button"),
                        ) {
                            Text(stringResource(R.string.action_format_json))
                        }
                    } else if (tool.properties.isEmpty()) {
                        Text(
                            text = "This tool takes no input parameters.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        tool.properties.forEach { prop ->
                            DynamicPropertyInput(
                                property = prop,
                                value = formValues[prop.name].orEmpty(),
                                onValueChange = {
                                    formValues[prop.name] = it
                                    localError = null
                                },
                            )
                        }
                    }
                }
            }

            localError?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Button(
                onClick = {
                    val args = if (rawMode) {
                        try {
                            JSONObject(rawJsonText.ifBlank { "{}" })
                        } catch (e: Exception) {
                            localError = "Invalid JSON: ${e.message}"
                            return@Button
                        }
                    } else {
                        try {
                            buildJsonFromForm(tool.properties, formValues)
                        } catch (e: Exception) {
                            localError = e.message ?: "Invalid argument value"
                            return@Button
                        }
                    }
                    onExecute(args)
                },
                enabled = !isExecuting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("run_tool_button"),
            ) {
                if (isExecuting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Executing ${tool.name}…")
                } else {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_run_tool))
                }
            }

            AnimatedVisibility(visible = errorMessage != null) {
                if (errorMessage != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(visible = result != null) {
                if (result != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (result.isError) "TOOL ERROR" else "RESPONSE",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (result.isError) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.tertiary,
                            )
                            HttpStatusBadge(
                                statusCode = result.statusCode,
                                isError = result.isError,
                                durationMs = result.durationMs,
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !showRawResponse,
                                onClick = { showRawResponse = false },
                                label = { Text("Content") },
                            )
                            FilterChip(
                                selected = showRawResponse,
                                onClick = { showRawResponse = true },
                                label = { Text("Raw JSON") },
                            )
                        }

                        if (showRawResponse || result.blocks.isEmpty()) {
                            CodeBlockCard(
                                title = "json-rpc response",
                                content = result.rawJson,
                                onCopy = { onCopyText("Response JSON", result.rawJson) },
                                accentColor = if (result.isError) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.tertiary,
                                testTag = "copy_tool_response_button",
                            )
                        } else {
                            result.blocks.forEachIndexed { idx, block ->
                                val pretty = JsonPrettyFormatter.format(block.text)
                                CodeBlockCard(
                                    title = "${block.type} block #${idx + 1}",
                                    content = pretty,
                                    onCopy = { onCopyText("Tool output", pretty) },
                                    accentColor = if (result.isError) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            CodeBlockCard(
                title = "input schema",
                content = tool.inputSchemaRaw,
                onCopy = { onCopyText("Input schema", tool.inputSchemaRaw) },
                accentColor = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}

@Composable
private fun DynamicPropertyInput(
    property: ToolProperty,
    value: String,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = property.name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = property.type,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            if (property.required) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = "REQUIRED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
        if (property.description.isNotBlank()) {
            Text(
                text = property.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when {
            property.type == "boolean" -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Switch(
                        checked = value.equals("true", ignoreCase = true),
                        onCheckedChange = { onValueChange(it.toString()) },
                    )
                    Text(
                        text = if (value.equals("true", ignoreCase = true)) "true" else "false",
                        style = MonoBodyStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            property.enumValues.isNotEmpty() -> {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    property.enumValues.forEach { option ->
                        FilterChip(
                            selected = value == option,
                            onClick = { onValueChange(if (value == option && !property.required) "" else option) },
                            label = { Text(option) },
                        )
                    }
                }
            }
            else -> {
                val keyboardType = when (property.type) {
                    "integer", "number" -> KeyboardType.Decimal
                    else -> KeyboardType.Text
                }
                val isComplex = property.type == "object" || property.type == "array"
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    placeholder = {
                        Text(
                            when (property.type) {
                                "object" -> "{\"key\": \"value\"}"
                                "array" -> "[\"item1\"]"
                                else -> property.defaultValue ?: "Enter ${property.type}…"
                            }
                        )
                    },
                    textStyle = MonoBodyStyle,
                    singleLine = !isComplex,
                    minLines = if (isComplex) 2 else 1,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun buildSampleJson(properties: List<ToolProperty>): String {
    if (properties.isEmpty()) return "{}"
    val obj = JSONObject()
    properties.filter { it.required }.forEach { prop ->
        val sample: Any = when (prop.type) {
            "boolean" -> false
            "integer" -> 0
            "number" -> 0.0
            "array" -> JSONArray()
            "object" -> JSONObject()
            else -> prop.defaultValue ?: prop.enumValues.firstOrNull().orEmpty()
        }
        obj.put(prop.name, sample)
    }
    return obj.toString(2)
}

private fun buildJsonFromForm(
    properties: List<ToolProperty>,
    values: Map<String, String>,
): JSONObject {
    val result = JSONObject()
    properties.forEach { prop ->
        val raw = values[prop.name].orEmpty().trim()
        if (raw.isEmpty()) {
            if (prop.type == "boolean" && prop.required) {
                result.put(prop.name, false)
            } else if (prop.required) {
                throw IllegalArgumentException("Required parameter '${prop.name}' cannot be empty.")
            }
            return@forEach
        }
        when (prop.type) {
            "boolean" -> result.put(prop.name, raw.equals("true", ignoreCase = true))
            "integer" -> result.put(prop.name, raw.toLongOrNull() ?: throw IllegalArgumentException("'${prop.name}' must be an integer."))
            "number" -> result.put(prop.name, raw.toDoubleOrNull() ?: throw IllegalArgumentException("'${prop.name}' must be a number."))
            "object" -> result.put(prop.name, JSONObject(raw))
            "array" -> result.put(prop.name, JSONArray(raw))
            else -> result.put(prop.name, raw)
        }
    }
    return result
}
