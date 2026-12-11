package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.ai.provider.ByoChatMessage
import com.example.data.ai.provider.ByoModelConfig
import com.example.data.ai.provider.ByoModelConfigStore
import com.example.data.ai.provider.OpenAiCompatibleClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lets the developer point Luna's chat and agent loop at any OpenAI-compatible endpoint
 * (OpenAI, OpenRouter, Ollama / LM Studio / llama.cpp / vLLM on the LAN, ...). Saved settings apply to the
 * very next request; clearing them returns to the built-in Gemini backend.
 */
@Composable
fun ModelEndpointDialog(
    store: ByoModelConfigStore,
    onDismiss: () -> Unit
) {
    val existing = remember { store.load() }
    var baseUrl by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(existing?.model.orEmpty()) }
    var apiKey by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun draft(): ByoModelConfig = ByoModelConfig(
        baseUrl = baseUrl.trim(),
        model = model.trim(),
        apiKey = apiKey.trim().ifEmpty { existing?.apiKey.orEmpty() }
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("model_endpoint_dialog"),
        title = { Text("AI model endpoint") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (existing != null) {
                        "Using ${existing.describe()}. Luna's chat and agent planning go to this endpoint."
                    } else {
                        "Using built-in Gemini. Point Luna at any OpenAI-compatible endpoint to use your own model."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    placeholder = { Text("http://192.168.1.20:11434/v1") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().testTag("model_endpoint_url")
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model") },
                    placeholder = { Text("llama3.1, gpt-4o-mini, ...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("model_endpoint_model")
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (existing?.apiKey.isNullOrBlank()) "API key (optional for local servers)" else "API key (saved - leave blank to keep)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().testTag("model_endpoint_key")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !busy && draft().isUsable,
                        onClick = {
                            val cfg = draft()
                            busy = true
                            status = "Testing..."
                            scope.launch {
                                status = withContext(Dispatchers.IO) {
                                    try {
                                        val reply = OpenAiCompatibleClient(cfg).complete(
                                            messages = listOf(ByoChatMessage("user", "Reply with the single word: ready")),
                                            timeoutMs = 20_000L
                                        )
                                        "Connected to ${cfg.describe()}. Reply: ${reply.take(60)}"
                                    } catch (e: Exception) {
                                        "Failed: ${e.message ?: e.javaClass.simpleName}"
                                    }
                                }
                                busy = false
                            }
                        },
                        modifier = Modifier.testTag("model_endpoint_test")
                    ) { Text("Test") }
                    TextButton(
                        enabled = !busy && existing != null,
                        onClick = {
                            store.clear()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("model_endpoint_clear")
                    ) { Text("Use Gemini") }
                }
                if (status.isNotBlank()) {
                    Text(text = status, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val cfg = draft()
                    if (!cfg.isUsable) {
                        status = "Enter a valid http(s) URL and a model name."
                    } else {
                        try {
                            store.save(cfg)
                            onDismiss()
                        } catch (e: Exception) {
                            status = "Could not save: ${e.message ?: e.javaClass.simpleName}"
                        }
                    }
                },
                modifier = Modifier.testTag("model_endpoint_save")
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
