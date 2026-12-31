package lokal.passwort

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

object News {
    val all = listOf(
        "1.5.0" to listOf("Ordner auf der Synology ändern: auswählen oder neu anlegen, der Tresor zieht mit um."),
        "1.4.0" to listOf("Eigene Textliste (.txt) einlesen, mit Vorschau zum Prüfen, Abwählen und Zuordnen."),
        "1.3.0" to listOf("Synology verbinden wie bei Kira: Suchen, anmelden, fertig. Auf der Synology braucht es kein Zusatzpaket mehr.", "Einstellungen als Liste mit Untermenüs.", "Neue Versionen werden beim Start gemeldet. Installiert wird erst, wenn du es bestätigst.", "Die Tastatur verdeckt in der Übersicht keine Einträge mehr."),
        "1.2.0" to listOf("Öffnen mit 4 Zahlen und Fingerabdruck.", "Zahlencode über die Synology ändern oder zurücksetzen.", "Google-Passwörter direkt am Handy übernehmen.", "Mehrere Einträge auf einmal verschieben.", "Updates per Knopfdruck."),
        "1.1.0" to listOf("Tresor auf der Synology, mit Kopie auf dem Handy."),
    )
    /** Alles seit der zuletzt gesehenen Version. Bei der ersten Einrichtung gibt es nichts zu zeigen. */
    fun unseen(seen: String?, hasVault: Boolean) = if (seen == all[0].first || seen == null && !hasVault) emptyList() else all.takeWhile { it.first != seen }.let { if (it.size == all.size) all.take(1) else it }
}
@Composable fun NewsList(l: List<Pair<String, List<String>>>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { l.forEach { (v, t) -> Text("Version $v" + if (v == Update.NAME) " (installiert)" else "", style = MaterialTheme.typography.titleMedium); t.forEach { Text("• $it") } } }

/** Auf der Startseite: Neuerungen nach einem Update und der Hinweis auf eine neue Version, je einmal. */
@Composable fun Popups() {
    val p = Session.prefs; var news by remember { mutableStateOf(News.unseen(p.getString("seen", null), Session.hadVault)) }; var asked by remember { mutableStateOf(p.getInt("upd.asked", 0)) }
    LaunchedEffect(Unit) { if (news.isEmpty()) p.edit().putString("seen", Update.NAME).apply() }
    val f = Updates.found
    if (news.isNotEmpty()) { val ok = { p.edit().putString("seen", Update.NAME).apply(); news = emptyList() }; AlertDialog(ok, title = { Text("Was ist neu") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { NewsList(news) } }, confirmButton = { TextButton(ok) { Text("Alles klar") } }) }
    else if (f != null && f.code > asked) { val later = { p.edit().putInt("upd.asked", f.code).apply(); asked = f.code }
        AlertDialog({ if (!Updates.busy) later() }, title = { Text("Neue Version") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { UpdateBox() } }, confirmButton = { TextButton(later) { Text(if (Updates.ready) "Schliessen" else "Später") } }) }
}
