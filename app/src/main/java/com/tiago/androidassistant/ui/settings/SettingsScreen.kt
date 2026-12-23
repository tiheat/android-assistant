package com.tiago.androidassistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.R
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.SettingsValidator
import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val TEST_TIMEOUT_MS = 30_000L
private const val TEST_PROMPT = "Responda apenas: ok"

private data class Feedback(val text: String, val isError: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember { AppContainer.get(context) }
    val cleartextPolicy = remember(container) { container.cleartextPolicy }
    val scope = rememberCoroutineScope()

    var baseUrl by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var systemPrompt by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf("") }
    var hasStoredKey by remember { mutableStateOf(false) }

    var baseUrlError by remember { mutableStateOf<SettingsFieldError?>(null) }
    var modelError by remember { mutableStateOf<SettingsFieldError?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }

    LaunchedEffect(Unit) {
        val saved = container.settingsRepository.read()
        baseUrl = saved.baseUrl
        model = saved.model
        systemPrompt = saved.systemPrompt
        hasStoredKey = saved.hasApiKey
        // URL http:// salva por build debug/versão anterior: sinaliza já ao abrir em release.
        baseUrlError = SettingsValidator.validateBaseUrl(saved.baseUrl, cleartextPolicy)
            .takeUnless { it == SettingsFieldError.REQUIRED }
    }

    fun validateFields(): Boolean {
        baseUrlError = SettingsValidator.validateBaseUrl(baseUrl, cleartextPolicy)
        modelError = SettingsValidator.validateModel(model)
        return baseUrlError == null && modelError == null
    }

    fun saveSettings() {
        if (isSaving || isTesting) return
        feedback = null
        if (!validateFields()) return
        scope.launch {
            isSaving = true
            try {
                val newKey = apiKeyInput.takeIf { it.isNotBlank() }
                container.settingsRepository.save(
                    baseUrl = baseUrl,
                    model = model,
                    systemPrompt = systemPrompt,
                    apiKey = newKey,
                )
                hasStoredKey = container.settingsRepository.read().hasApiKey
                if (newKey != null) apiKeyInput = ""
                feedback = Feedback(context.getString(R.string.settings_saved), isError = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = Feedback(e.message ?: e.javaClass.simpleName, isError = true)
            } finally {
                isSaving = false
            }
        }
    }

    fun testConnection() {
        if (isSaving || isTesting) return
        feedback = null
        if (!validateFields()) return
        scope.launch {
            isTesting = true
            try {
                val storedKey = container.settingsRepository.read().apiKey
                val key = apiKeyInput.trim().ifEmpty { storedKey }
                val config = LlmConfig(
                    baseUrl = baseUrl.trim(),
                    model = model.trim(),
                    apiKey = key.ifEmpty { null },
                )
                val firstChunk = try {
                    withTimeout(TEST_TIMEOUT_MS) {
                        container.chatClient
                            .streamChat(config, listOf(ChatMessage(role = "user", content = TEST_PROMPT)))
                            .first()
                    }
                } catch (e: NoSuchElementException) {
                    null
                }
                feedback = if (firstChunk != null) {
                    Feedback(
                        context.getString(
                            R.string.settings_test_success,
                            firstChunk.delta.trim().take(60),
                        ),
                        isError = false,
                    )
                } else {
                    Feedback(context.getString(R.string.settings_test_empty_response), isError = false)
                }
            } catch (e: TimeoutCancellationException) {
                feedback = Feedback(LlmException.Timeout().message.orEmpty(), isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = (e as? LlmException.Http)?.userMessage ?: e.message ?: e.javaClass.simpleName
                feedback = Feedback(message, isError = true)
            } finally {
                isTesting = false
            }
        }
    }

    fun removeStoredKey() {
        if (isSaving || isTesting) return
        feedback = null
        scope.launch {
            try {
                container.settingsRepository.clearApiKey()
                hasStoredKey = false
                apiKeyInput = ""
                feedback = Feedback(context.getString(R.string.settings_key_removed), isError = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = Feedback(e.message ?: e.javaClass.simpleName, isError = true)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AssistantRoleSection()

            AlwaysListeningSection()

            OutlinedTextField(
                value = baseUrl,
                onValueChange = {
                    baseUrl = it
                    baseUrlError = null
                },
                label = { Text(stringResource(R.string.settings_base_url_label)) },
                placeholder = { Text(stringResource(R.string.settings_base_url_hint)) },
                singleLine = true,
                isError = baseUrlError != null,
                supportingText = {
                    val errorText = fieldErrorText(baseUrlError)
                    when {
                        errorText != null -> Text(
                            errorText,
                            color = MaterialTheme.colorScheme.error,
                        )
                        cleartextPolicy.allowCleartext && SettingsValidator.isCleartext(baseUrl) -> Text(
                            stringResource(R.string.settings_warning_cleartext_debug),
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = model,
                onValueChange = {
                    model = it
                    modelError = null
                },
                label = { Text(stringResource(R.string.settings_model_label)) },
                placeholder = { Text(stringResource(R.string.settings_model_hint)) },
                singleLine = true,
                isError = modelError != null,
                supportingText = {
                    val errorText = fieldErrorText(modelError)
                    if (errorText != null) {
                        Text(errorText, color = MaterialTheme.colorScheme.error)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { apiKeyInput = it },
                label = { Text(stringResource(R.string.settings_api_key_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                supportingText = {
                    Text(
                        stringResource(
                            if (hasStoredKey) {
                                R.string.settings_api_key_hint_saved
                            } else {
                                R.string.settings_api_key_hint_empty
                            },
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (hasStoredKey) {
                TextButton(
                    onClick = ::removeStoredKey,
                    enabled = !isSaving && !isTesting,
                ) {
                    Text(stringResource(R.string.settings_remove_key))
                }
            }

            OutlinedTextField(
                value = systemPrompt,
                onValueChange = { systemPrompt = it },
                label = { Text(stringResource(R.string.settings_system_prompt_label)) },
                placeholder = { Text(stringResource(R.string.settings_system_prompt_hint)) },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Button(
                    onClick = ::saveSettings,
                    enabled = !isSaving && !isTesting,
                ) {
                    Text(stringResource(R.string.settings_save))
                }
                OutlinedButton(
                    onClick = ::testConnection,
                    enabled = !isSaving && !isTesting,
                ) {
                    Text(
                        stringResource(
                            if (isTesting) R.string.settings_testing else R.string.settings_test_connection,
                        ),
                    )
                }
            }

            feedback?.let { result ->
                Text(
                    text = result.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (result.isError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

@Composable
private fun fieldErrorText(error: SettingsFieldError?): String? = when (error) {
    null -> null
    SettingsFieldError.REQUIRED -> stringResource(R.string.settings_error_required)
    SettingsFieldError.INVALID_URL -> stringResource(R.string.settings_error_invalid_url)
    SettingsFieldError.CLEARTEXT_NOT_ALLOWED -> stringResource(R.string.settings_error_https_required)
}
