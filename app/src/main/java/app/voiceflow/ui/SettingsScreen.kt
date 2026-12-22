@file:OptIn(ExperimentalMaterial3Api::class)

package app.voiceflow.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.voiceflow.bubble.BubbleAccessibilityService
import app.voiceflow.llm.Engines
import app.voiceflow.settings.BubbleMode
import app.voiceflow.settings.CleanupStyle
import app.voiceflow.settings.Provider
import app.voiceflow.settings.SettingsStore
import app.voiceflow.settings.SpeechEngine
import app.voiceflow.speech.DownloadState
import app.voiceflow.speech.SpeechModel
import app.voiceflow.VoiceFlowApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SAMPLE =
    "um so I was thinking we could uh meet tuesday at 3 no wait 4 at the coffee shop on main street " +
        "and can you bring the the budget numbers period"

@Composable
fun SettingsScreen(settings: SettingsStore, resumeKey: Int) {
    Scaffold(topBar = { TopAppBar(title = { Text("Voice Flow") }) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SetupSection(resumeKey)
            ProviderSection(settings)
            CleanupSection(settings)
            SpeechSection(settings)
            BubbleSection(settings)
            Text(
                "Privacy: when on-device recognition is on and supported, your voice stays on the phone. " +
                    "The text goes only to the AI service you picked, using your own key.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.padding(8.dp))
        }
    }
}

// region Setup

@Composable
private fun SetupSection(resumeKey: Int) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val micGranted = remember(resumeKey, tick) { granted(context, Manifest.permission.RECORD_AUDIO) }
    val notifGranted = remember(resumeKey, tick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(context, Manifest.permission.POST_NOTIFICATIONS)
    }
    val bubbleOn = remember(resumeKey) { bubbleServiceEnabled(context) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    Section("Setup") {
        SetupRow("Microphone", micGranted, "Allow") { askPermission.launch(Manifest.permission.RECORD_AUDIO) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SetupRow("Notifications (shows while listening)", notifGranted, "Allow") {
                askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        SetupRow("Floating bubble", bubbleOn, "Turn on") {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        if (!bubbleOn) {
            Text(
                "In the list, open Installed apps > Voice Flow bubble and switch it on. " +
                    "If the switch is grayed out, open App info, tap the three-dot menu, " +
                    "choose Allow restricted settings, then try again.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
                )
            }) { Text("Open App info") }
        }
    }
}

@Composable
private fun SetupRow(label: String, done: Boolean, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (done) "✓" else "•", modifier = Modifier.width(24.dp), fontWeight = FontWeight.Bold)
        Text(label, modifier = Modifier.weight(1f))
        if (!done) OutlinedButton(onClick = onClick) { Text(action) }
    }
}

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun bubbleServiceEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    val me = ComponentName(context, BubbleAccessibilityService::class.java)
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
}

// endregion

// region AI provider

@Composable
private fun ProviderSection(settings: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var provider by remember { mutableStateOf(settings.provider) }
    var apiKey by remember(provider) { mutableStateOf(settings.apiKey(provider)) }
    var model by remember(provider) { mutableStateOf(settings.model(provider)) }
    var baseUrl by remember(provider) { mutableStateOf(settings.baseUrl(provider)) }
    var showKey by remember { mutableStateOf(false) }

    var models by remember(provider) { mutableStateOf<List<String>>(emptyList()) }
    var pickerOpen by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var status by remember(provider) { mutableStateOf<String?>(null) }

    var testInput by remember { mutableStateOf(SAMPLE) }
    var testOutput by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    Section("AI service") {
        Text(
            "Bring your own API key. Chat subscriptions like ChatGPT Plus or Claude Pro don't include API access; " +
                "get a key from the provider's developer site.",
            style = MaterialTheme.typography.bodySmall,
        )
        Provider.entries.forEach { p ->
            RadioRow(p.label, selected = p == provider) {
                provider = p
                settings.provider = p
            }
        }

        OutlinedTextField(
            value = apiKey,
            onValueChange = {
                apiKey = it
                settings.setApiKey(provider, it)
            },
            label = { Text(if (provider.keyRequired) "API key" else "API key (optional)") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
            modifier = Modifier.fillMaxWidth(),
        )
        provider.keyPageUrl?.let { url ->
            OutlinedButton(
                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("No key? Get one at ${url.toUri().host}")
            }
        }

        if (provider.usesOpenAiFormat) {
            OutlinedTextField(
                value = baseUrl,
                onValueChange = {
                    baseUrl = it
                    settings.setBaseUrl(provider, it)
                },
                label = { Text("Server address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            if (provider == Provider.LOCAL) {
                Text(
                    "Ollama: http://<your Mac's IP>:11434/v1   LM Studio: http://<IP>:1234/v1",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        OutlinedTextField(
            value = model,
            onValueChange = {
                model = it
                settings.setModel(provider, it)
            },
            label = { Text("Model") },
            placeholder = { Text(provider.modelHint) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (provider.modelPresets.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                provider.modelPresets.forEach { preset ->
                    FilterChip(
                        selected = model == preset.id,
                        onClick = {
                            model = preset.id
                            settings.setModel(provider, preset.id)
                        },
                        label = { Text(preset.label.substringBefore(" (")) },
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                enabled = !loading,
                onClick = {
                    scope.launch {
                        loading = true
                        status = null
                        try {
                            models = withContext(Dispatchers.IO) { Engines.current(settings).listModels() }
                            if (models.isEmpty()) status = "No models returned." else pickerOpen = true
                        } catch (e: Exception) {
                            status = e.message ?: "Couldn't load models."
                        }
                        loading = false
                    }
                },
            ) { Text("Load models") }
            if (loading) CircularProgressIndicator(Modifier.size(24.dp))
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        Text("Try it", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = testInput,
            onValueChange = { testInput = it },
            label = { Text("Messy text, as if spoken") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        Button(
            enabled = !testing,
            onClick = {
                scope.launch {
                    testing = true
                    val t0 = SystemClock.elapsedRealtime()
                    val out = try {
                        withContext(Dispatchers.IO) { Engines.current(settings).clean(testInput, null) }
                    } catch (e: Exception) {
                        "Error: ${e.message}"
                    }
                    val secs = (SystemClock.elapsedRealtime() - t0) / 1000.0
                    testOutput = "$out\n\n(${"%.1f".format(secs)} s)"
                    testing = false
                }
            },
        ) { Text(if (testing) "Working..." else "Clean it up") }
        if (testOutput.isNotEmpty()) {
            Text(testOutput, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (pickerOpen) {
        AlertDialog(
            onDismissRequest = { pickerOpen = false },
            confirmButton = { TextButton(onClick = { pickerOpen = false }) { Text("Close") } },
            title = { Text("Pick a model") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(models) { id ->
                        Text(
                            id,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    model = id
                                    settings.setModel(provider, id)
                                    pickerOpen = false
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            },
        )
    }
}

// endregion

// region Cleanup, speech, bubble

@Composable
private fun CleanupSection(settings: SettingsStore) {
    var enabled by remember { mutableStateOf(settings.cleanupEnabled) }
    var style by remember { mutableStateOf(settings.cleanupStyle) }
    var appContext by remember { mutableStateOf(settings.sendAppContext) }
    var words by remember { mutableStateOf(settings.wordList) }

    Section("Cleanup") {
        SwitchRow("Clean up with AI (off types exactly what was heard)", enabled) {
            enabled = it
            settings.cleanupEnabled = it
        }
        CleanupStyle.entries.forEach { s ->
            RadioRow(s.label, selected = s == style) {
                style = s
                settings.cleanupStyle = s
            }
        }
        SwitchRow("Tell the AI which app you're typing in, to match its tone", appContext) {
            appContext = it
            settings.sendAppContext = it
        }
        OutlinedTextField(
            value = words,
            onValueChange = {
                words = it
                settings.wordList = it
            },
            label = { Text("Your words: names, acronyms, jargon") },
            placeholder = { Text("One per line, e.g.\nClaude\nTacoma") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
    }
}

@Composable
private fun SpeechSection(settings: SettingsStore) {
    val context = LocalContext.current
    val models = (context.applicationContext as VoiceFlowApp).models
    var engine by remember { mutableStateOf(settings.speechEngine) }
    var model by remember { mutableStateOf(settings.whisperModel) }
    var onDevice by remember { mutableStateOf(settings.preferOnDevice) }
    var language by remember { mutableStateOf(settings.languageTag) }
    val installed by models.installed.collectAsState()
    val download by models.download.collectAsState()

    Section("Speech recognition") {
        SpeechEngine.entries.forEach { e ->
            RadioRow(e.label, selected = e == engine) {
                engine = e
                settings.speechEngine = e
            }
        }

        if (engine == SpeechEngine.WHISPER) {
            Text(
                "Whisper runs on your phone, so your voice never leaves it. Your words list steers its spelling. " +
                    "Pick a model and download it once over Wi-Fi.",
                style = MaterialTheme.typography.bodySmall,
            )
            SpeechModel.entries.forEach { m ->
                val tag = if (m in installed) "downloaded" else m.sizeLabel
                RadioRow("${m.label}: ${m.description} ($tag)", selected = m == model) {
                    model = m
                    settings.whisperModel = m
                }
            }
            when (val d = download) {
                is DownloadState.Running -> {
                    Text("Downloading ${d.model.label}: ${(d.fraction * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(progress = { d.fraction }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { models.cancelDownload() }) { Text("Cancel download") }
                }
                else -> {
                    if (d is DownloadState.Failed) {
                        Text(d.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (model in installed) {
                        OutlinedButton(onClick = { models.delete(model) }) { Text("Delete ${model.label} model") }
                    } else {
                        Button(onClick = { models.download(model) }) { Text("Download ${model.label} model (${model.sizeLabel})") }
                    }
                }
            }
        } else {
            SwitchRow("Prefer on-device recognition (private, works offline)", onDevice) {
                onDevice = it
                settings.preferOnDevice = it
            }
            OutlinedTextField(
                value = language,
                onValueChange = {
                    language = it
                    settings.languageTag = it
                },
                label = { Text("Language (blank = phone's language)") },
                placeholder = { Text("en-US") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BubbleSection(settings: SettingsStore) {
    var mode by remember { mutableStateOf(settings.bubbleMode) }
    Section("Bubble") {
        BubbleMode.entries.forEach { m ->
            RadioRow(m.label, selected = m == mode) {
                mode = m
                settings.bubbleMode = m
            }
        }
        Text(
            "Tap to start, tap again to stop. Long-press while listening to cancel. " +
                "Long-press otherwise to open this screen. Drag to move.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// endregion

// region Small building blocks

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// endregion
