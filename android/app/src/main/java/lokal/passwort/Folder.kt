package lokal.passwort

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Anderen Ordner auf der Synology waehlen oder neu anlegen. Der Tresor zieht mit um. */
@Composable
fun FolderScreen(current: String, load: suspend (String) -> List<String> = { p -> withContext(Dispatchers.IO) { Session.nasFolders(p) } }, move: suspend (String) -> String = { p -> withContext(Dispatchers.IO) { Session.moveNas(p) } }, back: () -> Unit) = Page("Ordner ändern", back) {
    var path by remember { mutableStateOf("") }; var dirs by remember { mutableStateOf<List<String>?>(null) }; var new by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }; var done by remember { mutableStateOf("") }; var moving by remember { mutableStateOf(false) }
    LaunchedEffect(path) { dirs = null; err = ""; try { dirs = load(path) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = (e.cause ?: e).message.orEmpty(); dirs = emptyList() } }
    if (done.isNotEmpty()) { Text(done, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold); Button(back, Modifier.fillMaxWidth()) { Text("Fertig") }; return@Page }
    Text("Der Tresor liegt jetzt in „$current“."); Text(if (path.isEmpty()) "Tippe den gemeinsamen Ordner an:" else "Gewählt: $path", fontWeight = FontWeight.SemiBold)
    if (path.isNotEmpty() && !moving) TextButton({ path = path.substringBeforeLast('/', ""); new = "" }, contentPadding = PaddingValues()) { Text("‹ Eine Ebene höher") }
    val d = dirs
    Column { if (d == null) Text("Lädt …") else if (d.isEmpty() && err.isEmpty() && path.isNotEmpty()) Text("Keine Unterordner.", style = MaterialTheme.typography.bodySmall)
        d?.forEach { n -> ListItem({ Text(n) }, Modifier.clickable(enabled = !moving) { path = if (path.isEmpty()) n else "$path/$n"; new = "" }, trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) }, colors = ListItemDefaults.colors(containerColor = Color.Transparent)) } }
    if (path.isNotEmpty()) {
        OutlinedTextField(new, { new = it }, Modifier.fillMaxWidth(), label = { Text("Neuer Unterordner (freiwillig)") }, singleLine = true, enabled = !moving)
        val target = if (new.isBlank()) path else "$path/${new.trim()}"
        Busy("Tresor hierher verschieben", d != null, onError = { moving = false; err = (it.cause ?: it).message.orEmpty() }) { err = ""; moving = true; if (Regex("[/\\\\:*?\"<>|]|^[.#@]").containsMatchIn(new.trim())) error("Der Ordnername enthält ein Zeichen, das nicht geht."); done = move(target) }
        Text("Neuer Ort: $target", style = MaterialTheme.typography.bodySmall)
    }
    Err(err)
}
