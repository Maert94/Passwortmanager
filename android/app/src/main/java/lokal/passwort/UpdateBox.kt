package lokal.passwort

import android.content.Context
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

/** Ein Stand fuer alle Seiten: Startseite, Hinweisfenster und Einstellungen. */
object Updates {
    lateinit var up: Update
    var found by mutableStateOf<Update.Found?>(null); private set
    var busy by mutableStateOf(false); private set
    var ready by mutableStateOf(false); private set
    var msg by mutableStateOf(""); private set
    var bad by mutableStateOf(false); private set
    private val scope = MainScope()
    fun init(c: Context) { up = Update(c, Session.prefs) }
    fun say(t: String, error: Boolean = false) { msg = t; bad = error }
    private fun run(f: suspend () -> Unit) { if (busy) return; busy = true; bad = false; scope.launch { try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { say(e.message.orEmpty(), true) } finally { busy = false } } }
    private suspend fun look() { found = withContext(Dispatchers.IO) { up.check() }; ready = found?.let { withContext(Dispatchers.IO) { up.ready(it) } } != null; Session.prefs.edit().putLong("upd.at", System.currentTimeMillis()).apply() }
    fun check() = run { say("Schaut nach …"); look(); say(if (found == null) "Du hast schon die neuste Version." else "") }
    /** Still beim Start, hoechstens alle 6 Stunden. Fehler (offline) werden nicht gemeldet. */
    fun atStart() { if (found != null || System.currentTimeMillis() - Session.prefs.getLong("upd.at", 0) !in 0..6 * 3600_000L) run { try { look() } catch (e: CancellationException) { throw e } catch (_: Exception) {} } }
    fun install(c: Context) = run { val f = found ?: return@run; val x = withContext(Dispatchers.IO) { up.ready(f) ?: up.load(f) { p -> scope.launch { if (busy) say("Lädt … $p %") } } }; ready = true; say("Android fragt jetzt nach. Beim ersten Mal die Installation aus dieser Quelle erlauben und danach nochmals auf „Installieren“ tippen."); up.install(c, x) }
    fun reset() { found = null; ready = false }
}

/** Version und Update auf Knopfdruck. Auch auf der gesperrten Startseite, damit ein Update immer erreichbar bleibt. */
@Composable
fun UpdateBox(settings: Boolean = false) {
    val c = LocalContext.current; val u = Updates; var edit by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Installiert ist Version ${Update.NAME}.", style = MaterialTheme.typography.bodyMedium)
        val f = u.found
        if (f != null) { Text("Version ${f.name} ist da.", fontWeight = FontWeight.SemiBold); f.news.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) } }
        if (u.msg.isNotEmpty()) Text(u.msg, color = if (u.bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        if (f == null) OutlinedButton({ u.check() }, Modifier.fillMaxWidth(), enabled = !u.busy) { Text("Nach Update suchen") }
        else Button({ u.install(c) }, Modifier.fillMaxWidth(), enabled = !u.busy) { Text(if (u.ready) "Installieren" else "Laden und installieren (${(f.size + 999_999) / 1_000_000} MB)") }
        if (settings) TextButton({ edit = !edit }, contentPadding = PaddingValues(0.dp)) { Text("Quelle: github.com/${u.up.repo}") }
        if (settings && edit) {
            var repo by remember { mutableStateOf(u.up.repo) }; var key by remember { mutableStateOf(u.up.key) }
            OutlinedTextField(repo, { repo = it }, Modifier.fillMaxWidth(), label = { Text("GitHub-Repository") }, singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))
            CodeField(key, { key = it }, "GitHub-Schlüssel, nur bei privatem Repository")
            OutlinedButton({ try { u.up.repo = repo; u.up.key = key; u.reset(); edit = false; u.say("Gespeichert.") } catch (e: Exception) { u.say(e.message.orEmpty(), true) } }, Modifier.fillMaxWidth()) { Text("Speichern") }
        }
    }
}
