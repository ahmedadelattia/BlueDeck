package com.bluedeck.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.bluedeck.BuildConfig
import com.bluedeck.data.update.AppUpdater
import com.bluedeck.ui.components.SettingsSection
import kotlinx.coroutines.launch

/** Android has to allow this app to install updates once; sends the owner to that switch if it doesn't. */
private fun canInstall(context: android.content.Context): Boolean {
    if (context.packageManager.canRequestPackageInstalls()) return true
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
    AppUpdater.message.value = "Allow BlueDeck to install apps, then tap Install again."
    return false
}

@Composable
internal fun AppUpdateSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var repo by rememberSaveable { mutableStateOf(AppUpdater.repo(context)) }
    var token by remember { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(AppUpdater.hasToken(context)) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var found by remember { mutableStateOf<AppUpdater.Release?>(null) }
    val message by AppUpdater.message.collectAsState()

    SettingsSection(title = "") {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Installed: version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = repo, onValueChange = { repo = it; AppUpdater.setRepo(context, it) },
                label = { Text("Release repository (owner/name)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it },
                label = { Text(if (hasToken) "Access token (saved; paste to replace)" else "Access token") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Leave the token empty for a public repository. For a private one, use a fine-grained GitHub token that can only read its contents.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                enabled = !busy && repo.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                onClick = {
                    if (token.isNotBlank()) { AppUpdater.setToken(context, token); token = ""; hasToken = true }
                    busy = true
                    AppUpdater.message.value = "Checking…"
                    scope.launch {
                        runCatching { AppUpdater.check(context) }
                            .onSuccess { found = it; AppUpdater.message.value = if (it == null) "You have the latest version" else null }
                            .onFailure { AppUpdater.message.value = it.message ?: "Couldn't check" }
                        busy = false
                    }
                }
            ) { Text("Check for updates") }
            found?.let { release ->
                Text(release.name, style = MaterialTheme.typography.titleSmall)
                if (release.notes.isNotBlank()) Text(release.notes.take(600), style = MaterialTheme.typography.bodySmall)
                Button(
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    onClick = {
                        if (!canInstall(context)) return@Button
                        busy = true
                        scope.launch {
                            runCatching { AppUpdater.downloadAndInstall(context, release) { progress = it } }
                                .onFailure { AppUpdater.message.value = it.message ?: "Download failed" }
                            progress = null
                            busy = false
                        }
                    }
                ) { Text("Install update") }
            }
            progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** On opening the app, offers a newer release if one is out. Quiet when nothing is set up or the check fails. */
@Composable
fun AppUpdatePrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (AppUpdater.dueForCheck(context)) found = runCatching { AppUpdater.check(context) }.getOrNull()
    }
    val release = found ?: return
    AlertDialog(
        onDismissRequest = { if (!busy) found = null },
        title = { Text("Update available") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(release.name)
                progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (!canInstall(context)) { error = "Allow BlueDeck to install apps, then tap Install again."; return@TextButton }
                busy = true
                error = null
                scope.launch {
                    runCatching { AppUpdater.downloadAndInstall(context, release) { progress = it } }
                        .onFailure { error = it.message ?: "Download failed" }
                    busy = false
                }
            }) { Text("Install") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { found = null }) { Text("Later") } }
    )
}
