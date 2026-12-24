package app.gamenative.villa

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.gamenative.ui.component.settings.SettingsMenuLink
import app.gamenative.ui.theme.settingsTileColors
import com.alorma.compose.settings.ui.SettingsGroup
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.UnauthorizedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@Composable
fun SettingsGroupClaude() {
    val context = LocalContext.current
    val present by ClaudeKeyStore.present
    var editing by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        opening = "Apro il rapporto…"
        scope.launch {
            opening = withContext(Dispatchers.IO) {
                try {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { LocalRelay.importReport(it) }
                    "Rapporto aperto: la risposta arriva in Aiuto IA."
                } catch (e: Exception) {
                    Timber.tag("SettingsGroupClaude").w(e, "Cannot open the report")
                    "Questo file non è un rapporto valido."
                }
            }
        }
    }

    SettingsGroup {
        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text("Claude") },
            subtitle = { Text(if (present) "Chiave salvata. Tocca per cambiarla." else "Aggiungi la tua chiave per usare l'aiuto IA.") },
            icon = { Icon(Icons.Filled.Key, contentDescription = null) },
            onClick = { editing = true },
        )
        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text("Apri un rapporto salvato") },
            subtitle = { Text(opening ?: "Fai analizzare a Claude i registri di una partita da un file .zip.") },
            icon = { Icon(Icons.Filled.FolderZip, contentDescription = null) },
            enabled = present,
            onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
        )
    }
    if (editing) ClaudeKeyDialog(present, onClose = { editing = false }, onSave = { ClaudeKeyStore.save(context, it) }, onRemove = { ClaudeKeyStore.clear(context) })
}

@Composable
private fun ClaudeKeyDialog(present: Boolean, onClose: () -> Unit, onSave: (String) -> Unit, onRemove: () -> Unit) {
    // non «saveable»: la chiave non deve finire nello stato salvato dal sistema
    var key by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!checking) onClose() },
        title = { Text("Chiave di Claude") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Incolla la chiave creata sul sito di Claude. Resta cifrata su questo telefono e serve solo a parlare con Claude.")
                OutlinedTextField(
                    value = key,
                    onValueChange = {
                        key = it.trim()
                        problem = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !checking,
                    label = { Text("Chiave") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = problem != null,
                    supportingText = problem?.let { { Text(it) } },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = key.isNotEmpty() && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        problem = check(key)
                        checking = false
                        if (problem == null) {
                            onSave(key)
                            onClose()
                        }
                    }
                },
            ) { Text(if (checking) "Controllo…" else "Salva") }
        },
        dismissButton = {
            if (present) {
                TextButton(
                    enabled = !checking,
                    onClick = {
                        onRemove()
                        onClose()
                    },
                ) { Text("Rimuovi") }
            }
            TextButton(enabled = !checking, onClick = onClose) { Text("Annulla") }
        },
    )
}

/** Una richiesta gratuita (l'elenco dei modelli): dice subito se la chiave è valida. */
private suspend fun check(key: String): String? = withContext(Dispatchers.IO) {
    val client = ClaudeAgent.client(key)
    try {
        client.models().retrieve(ClaudeAgent.MODEL)
        null
    } catch (e: UnauthorizedException) {
        "Claude non riconosce questa chiave."
    } catch (e: PermissionDeniedException) {
        "Questa chiave non può usare il modello che serve."
    } catch (e: AnthropicIoException) {
        "Non riesco a raggiungere Claude. Controlla la connessione."
    } catch (e: Exception) {
        "Controllo non riuscito (${e.javaClass.simpleName})."
    } finally {
        client.close()
    }
}
