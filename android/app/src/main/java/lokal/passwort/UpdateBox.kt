package lokal.passwort

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File

/** Version und Update auf Knopfdruck. Auch auf der gesperrten Startseite, damit ein Update immer erreichbar bleibt. */
@Composable
fun UpdateBox(settings: Boolean = false) {
    val c = LocalContext.current; val up = remember { Update(c.applicationContext, Session.prefs) }; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }; var msg by remember { mutableStateOf("") }; var bad by remember { mutableStateOf(false) }; var found by remember { mutableStateOf<Update.Found?>(null) }; var file by remember { mutableStateOf<File?>(null) }; var edit by remember { mutableStateOf(false) }
    fun run(f: suspend () -> Unit) { if (busy) return; busy = true; bad = false; scope.launch { try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message.orEmpty(); bad = true } finally { busy = false } } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Installiert ist Version ${Update.NAME}.", style = MaterialTheme.typography.bodyMedium)
        val f = found
        if (f != null) { Text("Version ${f.name} ist da.", fontWeight = FontWeight.SemiBold); f.news.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) } }
        if (msg.isNotEmpty()) Text(msg, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        if (f == null) OutlinedButton({ msg = "Schaut nach …"; run { found = withContext(Dispatchers.IO) { up.check() }; msg = if (found == null) "Du hast schon die neuste Version." else "" } }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Nach Update suchen") }
        else Button({ run { val x = file?.takeIf { it.isFile } ?: withContext(Dispatchers.IO) { up.load(f) { p -> msg = "Lädt … $p %" } }.also { file = it }; msg = "Android fragt jetzt nach. Beim ersten Mal die Installation aus dieser Quelle erlauben und danach nochmals auf den Knopf tippen."; up.install(c, x) } }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (file != null) "Installieren" else "Laden und installieren (${(f.size + 999_999) / 1_000_000} MB)") }
        if (settings) TextButton({ edit = !edit }, contentPadding = PaddingValues(0.dp)) { Text("Quelle: github.com/${up.repo}") }
        if (settings && edit) {
            var repo by remember { mutableStateOf(up.repo) }; var key by remember { mutableStateOf(up.key) }
            OutlinedTextField(repo, { repo = it }, Modifier.fillMaxWidth(), label = { Text("GitHub-Repository") }, singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))
            CodeField(key, { key = it }, "GitHub-Schlüssel, nur bei privatem Repository")
            OutlinedButton({ try { up.repo = repo; up.key = key; found = null; file = null; edit = false; bad = false; msg = "Gespeichert." } catch (e: Exception) { msg = e.message.orEmpty(); bad = true } }, Modifier.fillMaxWidth()) { Text("Speichern") }
        }
    }
}
