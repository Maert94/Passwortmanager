package lokal.passwort

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/** Passwoerter aus dem Google Passwortmanager uebernehmen, ganz ohne PC. */
@Composable
fun ColumnScope.GoogleImport(v: Vault) {
    val c = LocalContext.current; var file by remember { mutableStateOf<Uri?>(null) }; var logins by remember { mutableStateOf<List<Item>?>(null) }; var list by remember { mutableStateOf(v.lists.first()) }; var msg by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }; var done by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) try { err = ""; msg = ""; done = false; logins = Csv.logins(c.contentResolver.openInputStream(u)!!.use { it.readBytes().toString(Charsets.UTF_8) }); file = u } catch (e: IllegalArgumentException) { err = e.message.orEmpty() } catch (_: Exception) { err = "Die Datei konnte nicht gelesen werden." } }
    val l = logins
    if (l == null) {
        Text("1. Öffne in Chrome das Menü und dort „Einstellungen“ und „Google Passwortmanager“.\n2. Tippe dort auf das Zahnrad und auf „Passwörter exportieren“. Speichere die Datei auf dem Handy.\n3. Komm hierher zurück und wähle die Datei aus.")
        Button({ pick.launch(arrayOf("text/csv", "text/comma-separated-values", "text/*", "application/*")) }, Modifier.fillMaxWidth()) { Text("Exportierte Datei auswählen") }
    } else if (!done) {
        Text("${l.size} Logins gefunden."); ListPicker(v.lists, list) { list = it }; Text("Einzelne Logins kannst du danach in eine andere Liste verschieben: in der Übersicht lange drücken und mehrere antippen.", style = MaterialTheme.typography.bodySmall)
        Button({ val before = v.items.size; Session.change { it.addAll(list.id, l) }; val n = Session.vault!!.items.size - before; msg = "$n Logins übernommen." + if (n < l.size) " ${l.size - n} waren schon da." else ""; done = true }, Modifier.fillMaxWidth(), enabled = l.isNotEmpty()) { Text("In „${list.name}“ übernehmen") }
    } else {
        Text("Die exportierte Datei enthält alle Passwörter unverschlüsselt. Lösche sie jetzt.")
        if (file != null) Button({ if (runCatching { DocumentsContract.deleteDocument(c.contentResolver, file!!) }.getOrDefault(false)) { file = null; msg = "Die Datei ist gelöscht." } else err = "Die Datei liess sich nicht von hier löschen. Lösche sie bitte in der App „Dateien“, auch aus dem Papierkorb." }, Modifier.fillMaxWidth()) { Text("Datei jetzt löschen") }
    }
    if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary); Err(err)
}
