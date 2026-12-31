package lokal.passwort

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Passwoerter aus dem Google Passwortmanager uebernehmen, ganz ohne PC. */
@Composable
fun ColumnScope.GoogleImport(v: Vault) {
    val c = LocalContext.current; var file by remember { mutableStateOf<Uri?>(null) }; var logins by remember { mutableStateOf<List<Item>?>(null) }; var list by remember { mutableStateOf(v.lists.first()) }; var msg by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }; var done by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) try { err = ""; msg = ""; done = false; logins = Csv.logins(c.contentResolver.openInputStream(u)!!.use { TextList.decode(it.readBytes()) }); file = u } catch (e: IllegalArgumentException) { err = e.message.orEmpty() } catch (_: Exception) { err = "Die Datei konnte nicht gelesen werden." } }
    val l = logins
    if (l == null) {
        Text("1. Öffne in Chrome das Menü und dort „Einstellungen“ und „Google Passwortmanager“.\n2. Tippe dort auf das Zahnrad und auf „Passwörter exportieren“. Speichere die Datei auf dem Handy.\n3. Komm hierher zurück und wähle die Datei aus.")
        Button({ pick.launch(arrayOf("text/csv", "text/comma-separated-values", "text/*", "application/*")) }, Modifier.fillMaxWidth()) { Text("Exportierte Datei auswählen") }
    } else if (!done) {
        Text("${l.size} Logins gefunden."); ListPicker(v.lists, list) { list = it }; Text("Einzelne Logins kannst du danach in eine andere Liste verschieben: in der Übersicht lange drücken und mehrere antippen.", style = MaterialTheme.typography.bodySmall)
        Button({ val before = v.items.size; Session.change { it.addAll(list.id, l) }; val n = Session.vault!!.items.size - before; msg = "$n Logins übernommen." + if (n < l.size) " ${l.size - n} waren schon da." else ""; done = true }, Modifier.fillMaxWidth(), enabled = l.isNotEmpty()) { Text("In „${list.name}“ übernehmen") }
    } else {
        file?.let { DeleteFile(it) }
    }
    if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary); Err(err)
}

/** Nach dem Einlesen: die unverschluesselte Datei gleich loeschen. */
@Composable
private fun DeleteFile(uri: Uri) {
    val c = LocalContext.current; var gone by remember { mutableStateOf(false) }; var err by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (gone) { Text("Die Datei ist gelöscht.", color = MaterialTheme.colorScheme.primary); return@Column }
        Text("Prüfe zuerst kurz, ob alles übernommen ist. Lösche danach die Datei, sie enthält alle Passwörter unverschlüsselt.")
        Button({ if (runCatching { DocumentsContract.deleteDocument(c.contentResolver, uri) }.getOrDefault(false)) gone = true else err = "Die Datei liess sich nicht von hier löschen. Lösche sie bitte in der App „Eigene Dateien“, auch aus dem Papierkorb." }, Modifier.fillMaxWidth()) { Text("Datei jetzt löschen") }; Err(err)
        Text("Denke auch an Kopien am PC, in Mails oder in einer Cloud.", style = MaterialTheme.typography.bodySmall)
    }
}

/** Eigene Textliste einlesen, mit Vorschau: abwaehlen, Liste zuordnen, dann uebernehmen. */
@Composable
fun TextImport(v: Vault, back: () -> Unit) {
    val c = LocalContext.current; var file by remember { mutableStateOf<Uri?>(null) }; var found by remember { mutableStateOf<List<Item>?>(null) }; var err by remember { mutableStateOf("") }; var done by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) try { err = ""; val b = c.contentResolver.openInputStream(u)!!.use { it.readBytes() }; require(b.size < 5_000_000) { "Diese Datei ist zu gross für eine Textliste." }; found = TextList.logins(TextList.decode(b)); file = u } catch (e: IllegalArgumentException) { err = e.message.orEmpty() } catch (_: Exception) { err = "Die Datei konnte nicht gelesen werden." } }
    val l = found
    if (l != null && done.isEmpty()) return TextPreview(v, l, { found = null }) { done = it }
    Page("Aus Textdatei übernehmen", back) {
        if (done.isNotEmpty()) { Text(done, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold); file?.let { DeleteFile(it) }; OutlinedButton(back, Modifier.fillMaxWidth()) { Text("Fertig") } }
        else {
            Text("Wähle deine Textdatei (.txt). Vor dem Übernehmen siehst du eine Vorschau und kannst Einträge abwählen."); Text("So muss die Datei aufgebaut sein:")
            Text("----------\nHosting AG\n----------\nDomain:   beispiel.ch\nLogin:    max\nPasswort: geheim", fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            Text("Mehrere Zugänge unter einem Titel trennst du mit einer Leerzeile. Weitere Angaben kommen in die Notiz.", style = MaterialTheme.typography.bodySmall)
            Button({ pick.launch(arrayOf("text/plain", "text/*", "application/octet-stream")) }, Modifier.fillMaxWidth()) { Text("Textdatei auswählen") }; Err(err)
        }
    }
}
@Composable
fun TextPreview(v: Vault, l: List<Item>, back: () -> Unit, onDone: (String) -> Unit) {
    BackHandler(onBack = back)
    var on by remember { mutableStateOf(l.indices.toSet()) }; var lists by remember { mutableStateOf(l.map { v.lists.first() }) }; var show by remember { mutableStateOf(false) }; var menu by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        TextButton(back, contentPadding = PaddingValues(0.dp)) { Text("‹ Zurück") }; Text("${l.size} Einträge gefunden", style = MaterialTheme.typography.headlineSmall)
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton({ on = if (on.size == l.size) emptySet() else l.indices.toSet() }) { Text(if (on.size == l.size) "Alle abwählen" else "Alle auswählen") }; Spacer(Modifier.weight(1f)); TextButton({ show = !show }) { Text(if (show) "Passwörter verbergen" else "Passwörter anzeigen") } }
        LazyColumn(Modifier.weight(1f)) { itemsIndexed(l) { i, e ->
            Row(Modifier.fillMaxWidth().clickable { on = if (i in on) on - i else on + i }.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                Checkbox(i in on, null, Modifier.padding(end = 12.dp, top = 2.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.title, fontWeight = FontWeight.SemiBold); val s = MaterialTheme.typography.bodySmall
                    if (e.username.isNotEmpty()) Text(e.username, style = s); Text(if (e.password.isEmpty()) "Ohne Passwort" else if (show) e.password else "••••••••", style = s, color = if (e.password.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    (listOf(e.url) + e.extraUrls).filter { it.isNotEmpty() }.forEach { Text(it, style = s) }; if (e.notes.isNotEmpty()) Text("Notiz: " + if (show) e.notes else e.notes.lines().joinToString(", ") { it.substringBefore(':') }, style = s)
                }
                Box { TextButton({ menu = i }) { Text(lists[i].name + " ▾") }; DropdownMenu(menu == i, { menu = null }) { v.lists.forEach { x -> DropdownMenuItem({ Text(x.name) }, { lists = lists.toMutableList().also { it[i] = x }; menu = null }) } } }
            }
            HorizontalDivider()
        } }
        Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Text("Alle nach:"); v.lists.take(3).forEach { x -> TextButton({ lists = l.map { x } }) { Text(x.name) } } }
        Button({ val before = Session.vault!!.items.size; val sel = on.sorted(); Session.change { s -> sel.groupBy({ lists[it].id }, { l[it] }).entries.fold(s) { a, (id, x) -> a.addAll(id, x, true) } }; val n = Session.vault!!.items.size - before; onDone("$n Einträge übernommen." + if (n < sel.size) " ${sel.size - n} waren schon da." else "") }, Modifier.fillMaxWidth().padding(bottom = 8.dp), enabled = on.isNotEmpty()) { Text("${on.size} übernehmen") }
    }
}
