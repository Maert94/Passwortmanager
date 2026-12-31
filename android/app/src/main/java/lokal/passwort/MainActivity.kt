package lokal.passwort

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.WindowManager
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import kotlinx.coroutines.*
import java.time.LocalDate
import java.util.concurrent.Callable

class MainActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s); enableEdgeToEdge(); window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent { Look { Surface(Modifier.fillMaxSize()) { Root() } } }
    }
    override fun onUserInteraction() { super.onUserInteraction(); Session.touch() }
    override fun onResume() { super.onResume(); Session.alive(); Updates.atStart() }
}

private val Light = lightColorScheme(primary = Color(0xFF0B6E5F), primaryContainer = Color(0xFFD5EBE6), onPrimaryContainer = Color(0xFF06332C), secondaryContainer = Color(0xFFD5EBE6), onSecondaryContainer = Color(0xFF06332C), background = Color(0xFFF6F7F9), surface = Color(0xFFF6F7F9), surfaceContainerHigh = Color.White, surfaceContainer = Color.White, surfaceContainerHighest = Color.White)
private val Dark = darkColorScheme(primary = Color(0xFF4FC4AE), onPrimary = Color(0xFF00201A), primaryContainer = Color(0xFF1F4740), onPrimaryContainer = Color(0xFFD5EBE6), secondaryContainer = Color(0xFF1F4740), onSecondaryContainer = Color(0xFFD5EBE6), background = Color(0xFF15181D), surface = Color(0xFF15181D), surfaceContainerHigh = Color(0xFF1E2229), surfaceContainer = Color(0xFF1E2229), surfaceContainerHighest = Color(0xFF1E2229))
@Composable fun Look(content: @Composable () -> Unit) = MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, content = content)

@Composable fun Badge(s: String) {
    val c = listOf(0xFF4A5A70, 0xFF7A4B8F, 0xFFA34A3A, 0xFF2F6AA8, 0xFF7A6420, 0xFF2F7A48)[(s.hashCode() and 0x7fffffff) % 6]
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color(c)), Alignment.Center) { Text(s.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontWeight = FontWeight.SemiBold) }
}
@Composable fun ListPicker(lists: List<ListInfo>, value: ListInfo, onPick: (ListInfo) -> Unit) = Column {
    Text("Liste", style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { lists.forEach { l -> FilterChip(l.id == value.id, { onPick(l) }, { Text(l.name) }) } }
}
@Composable fun Page(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    if (onBack != null) BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
        if (onBack != null) TextButton(onBack, contentPadding = PaddingValues(0.dp)) { Text("‹ Zurück") }
        Text(title, style = MaterialTheme.typography.headlineSmall); content()
    }
}
fun copy(c: Context, text: String, secret: Boolean) {
    val m = c.getSystemService(ClipboardManager::class.java); val clip = ClipData.newPlainText("Text", text)
    if (secret) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    m.setPrimaryClip(clip)
    if (secret) Handler(Looper.getMainLooper()).postDelayed({ runCatching { m.clearPrimaryClip() } }, 30_000)
}

private sealed interface Nav { data object Home : Nav; data class Show(val id: java.util.UUID) : Nav; data class Edit(val item: Item) : Nav; data object Sync : Nav; data object Options : Nav; data object New : Nav; data object NasPage : Nav; data object Google : Nav; data object TextFile : Nav; data object Folder : Nav; data object PinPage : Nav; data object Recovery : Nav; data object Fill : Nav; data object Locking : Nav; data object Backup : Nav; data object Version : Nav; data object Neu : Nav; data class Import(val bytes: ByteArray, val nas: NasConfig? = null) : Nav }

@Composable fun Root() {
    var nav by remember { mutableStateOf<Nav>(Nav.Home) }; val v = Session.vault; val home = { nav = Nav.Home }; val options = { nav = Nav.Options }
    LaunchedEffect(v == null) { if (v == null && nav !is Nav.Sync && nav !is Nav.Import) nav = Nav.Home }
    if (Session.waiting && (v != null || !Session.hasVault)) Session.received?.let { b -> return ImportScreen(b, "Neuer Code", "Für diesen Tresor gilt inzwischen ein anderer langer Code. Gib ihn einmal ein. Dein Zahlencode bleibt.", true) { Session.received = null; Session.waiting = false; home() } }
    when (val n = nav) {
        is Nav.Import -> return if (n.nas != null) ImportScreen(n.bytes, "Tresor von der NAS", "Gib einmal den Wiederherstellungscode (langer Code) dieses Tresors ein.", true, n.nas, home) else ImportScreen(n.bytes, "Sicherung einlesen", "Gib den Wiederherstellungscode (langer Code) dieser Sicherung ein.", false, null, home)
        Nav.NasPage -> if (v != null || !Session.hasVault) return NasScreen(v, home, { nav = Nav.Folder }) { b, c -> nav = Nav.Import(b, c) }
        Nav.Sync -> if (v != null || !Session.hasVault) return SyncScreen(if (v == null) home else options)
        Nav.New -> if (!Session.hasVault) return NewScreen(home)
        else -> {}
    }
    val pick = pickBackup { nav = Nav.Import(it) }
    if (!Session.hasVault) return Welcome({ nav = Nav.New }, { nav = Nav.Sync }, { nav = Nav.NasPage }, pick)
    if (v == null) return UnlockScreen(onLost = { Session.forget() })
    if (Session.needsPin) return PinScreen("Zahlencode festlegen", null)
    when (val n = nav) {
        is Nav.Show -> v.items.find { it.id == n.id }?.let { return Detail(it, v, home) { nav = Nav.Edit(it) } }
        is Nav.Edit -> return Editor(n.item, v) { nav = n.item.id?.let { Nav.Show(it) } ?: Nav.Home }
        Nav.Options -> return Options(v, home) { nav = it }
        Nav.Google -> return Page("Aus Google übernehmen", if (v.items.isEmpty()) home else options) { GoogleImport(v) }
        Nav.Folder -> v.nas?.let { c -> return FolderScreen(remember { c.folder }) { nav = Nav.NasPage } }
        Nav.TextFile -> return TextImport(v, if (v.items.isEmpty()) home else options)
        Nav.Fill -> return FillPage(options); Nav.Backup -> return BackupPage(options, pick); Nav.Locking -> return LockPage(options) { nav = it }
        Nav.Version -> return Page("Version und Update", options) { UpdateBox(true) }; Nav.Neu -> return Page("Was ist neu", options) { NewsList(News.all) }
        Nav.PinPage -> return PinScreen("Zahlencode ändern") { nav = Nav.Locking }
        Nav.Recovery -> return RecoveryScreen { nav = Nav.Locking }
        else -> {}
    }
    Home(v) { nav = it }; Popups()
}

@Composable private fun pickBackup(onFile: (ByteArray) -> Unit): () -> Unit {
    val c = LocalContext.current
    val l = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { runCatching { c.contentResolver.openInputStream(it)!!.use { s -> s.readBytes() } }.onSuccess(onFile).onFailure { Session.error = "Die Datei konnte nicht gelesen werden." } } }
    return { l.launch(arrayOf("*/*")) }
}
@Composable private fun Welcome(new: () -> Unit, sync: () -> Unit, nas: () -> Unit, restore: () -> Unit) = Page("Willkommen", null) {
    Text("Deine Passwörter bleiben verschlüsselt auf deinen Geräten. Zum Öffnen brauchst du immer beides: deinen Zahlencode und deinen Fingerabdruck.")
    Button(new, Modifier.fillMaxWidth()) { Text("Neuen Tresor anlegen") }
    OutlinedButton(nas, Modifier.fillMaxWidth()) { Text("Tresor von der Synology holen") }
    OutlinedButton(restore, Modifier.fillMaxWidth()) { Text("Sicherung einlesen") }
    OutlinedButton(sync, Modifier.fillMaxWidth()) { Text("Tresor vom PC übernehmen") }
    HorizontalDivider(); UpdateBox()
}
@Composable private fun NeedFinger(a: Activity): Boolean {
    val p = fingerprintProblem(a) ?: return false
    Err(p); OutlinedButton({ openFingerprintSettings(a) }, Modifier.fillMaxWidth()) { Text("Fingerabdruck einrichten") }; return true
}
private fun checkPin(x: String, y: String) { Pin.problem(x)?.let { error(it) }; check(x == y) { "Die beiden Zahlencodes sind verschieden." } }
@Composable private fun NewScreen(back: () -> Unit) {
    val a = LocalActivity.current!!; val long = remember { Vault.recoveryCode() }; var step by remember { mutableIntStateOf(1) }; var x by remember { mutableStateOf("") }; var y by remember { mutableStateOf("") }; var noted by remember { mutableStateOf(false) }; var err by remember { mutableStateOf("") }
    if (step == 1 || x.isEmpty()) Page("Zahlencode festlegen", back) {
        Text("Mit diesen 4 Zahlen und deinem Fingerabdruck öffnest du die App."); PinField(x, { x = it }, "4 Zahlen"); PinField(y, { y = it }, "Wiederholen"); Err(err)
        if (!NeedFinger(a)) Button({ try { checkPin(x, y); err = ""; step = 2 } catch (e: Exception) { err = e.message.orEmpty() } }, Modifier.fillMaxWidth(), enabled = x.length == 4 && y.length == 4) { Text("Weiter") }
    } else Page("Wiederherstellungscode notieren", { step = 1 }) {
        Text("Schreibe diesen Code auf Papier und bewahre ihn sicher auf:"); RecoveryCard(long)
        Text("Du brauchst ihn nur, wenn du ein neues Handy einrichtest oder eine Sicherung öffnest. Im Alltag reichen Zahlencode und Fingerabdruck. Ohne ihn sind die Passwörter bei einem verlorenen Handy nicht mehr zu retten.")
        Row(Modifier.fillMaxWidth().clickable { noted = !noted }, verticalAlignment = Alignment.CenterVertically) { Checkbox(noted, { noted = it }); Text("Ich habe den Code notiert.") }; Err(err)
        Busy("Tresor anlegen", noted, onError = { err = it.message.orEmpty() }) { err = ""; install(a, long, null, pin = x); back() }
    }
}
@Composable private fun RecoveryCard(code: String) = Card(Modifier.fillMaxWidth()) { Text(code, Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace) }
@Composable private fun RecoveryScreen(back: () -> Unit) = Page("Wiederherstellungscode", back) {
    val code = remember { runCatching { Session.longCode() }.getOrNull() }
    Text("Diesen langen Code brauchst du für ein neues Handy oder zum Öffnen einer Sicherung. Er gehört auf Papier an einen sicheren Ort."); if (code != null) RecoveryCard(code) else Err("Der Code ist gerade nicht lesbar.")
}
@Composable private fun PinScreen(title: String, back: (() -> Unit)?) = Page(title, back) {
    var x by remember { mutableStateOf("") }; var y by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
    Text("Mit diesen 4 Zahlen und deinem Fingerabdruck öffnest du die App."); PinField(x, { x = it }, "4 neue Zahlen"); PinField(y, { y = it }, "Wiederholen"); Err(err)
    Button({ try { checkPin(x, y); Session.setPin(x); back?.invoke() } catch (e: Exception) { err = e.message.orEmpty() } }, Modifier.fillMaxWidth(), enabled = x.length == 4 && y.length == 4) { Text("Speichern") }
}
@Composable private fun ImportScreen(bytes: ByteArray, title: String, text: String, keep: Boolean, nas: NasConfig? = null, back: () -> Unit) = Page(title, back) {
    val a = LocalActivity.current!!; var x by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
    Text(text); if (Session.hasVault) Text(if (keep) "Deine Einträge auf diesem Handy bleiben erhalten." else "Der bisherige Tresor auf diesem Handy wird dadurch ersetzt.", fontWeight = FontWeight.SemiBold)
    CodeField(x, { x = it }, "Wiederherstellungscode"); Err(err)
    if (!NeedFinger(a)) Busy("Übernehmen", x.isNotEmpty(), onError = { err = it.message.orEmpty() }) { err = ""; install(a, x, bytes, keep); if (nas != null) Session.change { it.withNas(nas) }; back() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun Home(v: Vault, go: (Nav) -> Unit) {
    var q by remember { mutableStateOf("") }; var list by remember { mutableStateOf<String?>(null) }; var add by remember { mutableStateOf(false) }; var sel by remember { mutableStateOf(emptySet<java.util.UUID>()) }; var moving by remember { mutableStateOf(false) }
    BackHandler(sel.isNotEmpty() || q.isNotEmpty() || list != null) { if (sel.isNotEmpty()) sel = emptySet() else if (q.isNotEmpty()) q = "" else list = null }
    val shown = v.items.filter { (if (list == "trash") it.trashed else !it.trashed && (list == null || it.listId.toString() == list)) && (q.isBlank() || "${it.title} ${it.username} ${it.url} ${it.notes}".contains(q.trim(), true)) }
    Scaffold(Modifier.imePadding(), floatingActionButton = { if (sel.isEmpty()) ExtendedFloatingActionButton({ go(Nav.Edit(Item(listId = v.lists.firstOrNull { it.id.toString() == list }?.id ?: v.lists.first().id))) }) { Text("+ Neu") } },
        bottomBar = { BottomAppBar { if (sel.isNotEmpty()) { TextButton({ moving = true }, Modifier.weight(1f)) { Text("Verschieben") }; if (list != "trash") TextButton({ val s = sel; Session.change { it.trashAll(s) }; sel = emptySet() }, Modifier.weight(1f)) { Text("Papierkorb") }; TextButton({ sel = emptySet() }, Modifier.weight(1f)) { Text("Abbrechen") } } else { TextButton({ go(Nav.NasPage) }, Modifier.weight(1f)) { Text("Synology") }; TextButton({ go(Nav.Options) }, Modifier.weight(1.3f)) { Text("Einstellungen") }; TextButton({ Session.lock() }, Modifier.weight(1f)) { Text("Sperren") } } } }) { p ->
        Column(Modifier.padding(p).padding(horizontal = 16.dp)) {
            Session.error?.let { Err(it) }
            val n = Session.nas; TextButton({ if (n?.needsCode == true) Session.waiting = true else go(Nav.NasPage) }, contentPadding = PaddingValues(0.dp)) { Text(if (sel.isNotEmpty()) "${sel.size} ausgewählt" else if (v.nas == null) "Mit Synology verbinden" else if (n?.needsCode == true) "Auf der Synology gilt ein neuer langer Code. Hier eingeben" else n?.text ?: "Abgleich läuft …", color = if (n != null && !n.ok) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Suchen") }, singleLine = true)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                FilterChip(list == null, { list = null }, { Text("Alle") }); v.lists.forEach { l -> FilterChip(list == l.id.toString(), { list = l.id.toString() }, { Text(l.name) }) }
                AssistChip({ add = true }, { Text("+ Liste") }); FilterChip(list == "trash", { list = "trash" }, { Text("Papierkorb") })
            }
            if (v.items.isEmpty()) { Text("Noch keine Passwörter.", Modifier.padding(vertical = 16.dp)); Button({ go(Nav.Google) }, Modifier.fillMaxWidth()) { Text("Aus Google übernehmen") }; OutlinedButton({ go(Nav.TextFile) }, Modifier.fillMaxWidth()) { Text("Aus Textdatei übernehmen") } } else if (shown.isEmpty()) Text("Nichts gefunden.", Modifier.padding(16.dp))
            LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) { items(shown, key = { it.id!! }) { e -> ListItem({ Text(e.title.ifEmpty { "(ohne Titel)" }, maxLines = 1) }, Modifier.combinedClickable(onLongClickLabel = "Auswählen", onLongClick = { sel = sel + e.id!! }) { if (sel.isEmpty()) go(Nav.Show(e.id!!)) else sel = if (e.id in sel) sel - e.id!! else sel + e.id!! }, supportingContent = { Text(e.username, maxLines = 1) }, leadingContent = { if (sel.isEmpty()) Badge(e.title) else Checkbox(e.id in sel, null, Modifier.size(40.dp)) }, colors = ListItemDefaults.colors(containerColor = Color.Transparent)) } }
        }
    }
    if (moving) AlertDialog({ moving = false }, title = { Text("Verschieben nach") }, text = { Column { v.lists.forEach { l -> TextButton({ val s = sel; Session.change { it.moveAll(s, l.id) }; sel = emptySet(); moving = false }, Modifier.fillMaxWidth()) { Text(l.name) } } } }, confirmButton = {}, dismissButton = { TextButton({ moving = false }) { Text("Abbrechen") } })
    if (add) { var n by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
        AlertDialog({ add = false }, title = { Text("Neue Liste") }, text = { Column { OutlinedTextField(n, { n = it }, label = { Text("Name") }, singleLine = true); Err(err) } },
            confirmButton = { TextButton({ try { Session.change { it.addList(n) }; add = false } catch (e: Exception) { err = e.message.orEmpty() } }) { Text("Speichern") } }, dismissButton = { TextButton({ add = false }) { Text("Abbrechen") } }) }
}
@Composable private fun Detail(e: Item, v: Vault, back: () -> Unit, edit: () -> Unit) = Page(e.title.ifEmpty { "(ohne Titel)" }, back) {
    val c = LocalContext.current; var show by remember { mutableStateOf(false) }; var note by remember { mutableStateOf("") }; var sure by remember { mutableStateOf(false) }
    @Composable fun line(l: String, t: String, mono: Boolean = false, vararg b: Pair<String, () -> Unit>) { if (t.isNotEmpty()) Column { Text(l, style = MaterialTheme.typography.labelMedium); SelectionContainer { Text(t, style = MaterialTheme.typography.bodyLarge, fontFamily = if (mono) FontFamily.Monospace else null) }; Row { b.forEach { (n, f) -> TextButton(f, contentPadding = PaddingValues(end = 16.dp)) { Text(n) } } } } }
    line("Benutzername", e.username, false, "Kopieren" to { copy(c, e.username, false); note = "Benutzername kopiert." })
    line("Passwort", if (show) e.password else if (e.password.isEmpty()) "" else "••••••••••••", true, (if (show) "Verbergen" else "Anzeigen") to { show = !show }, "Kopieren" to { copy(c, e.password, true); note = "Kopiert. Wird in 30 Sekunden wieder entfernt." })
    line("Adresse", (listOf(e.url) + e.extraUrls).filter { it.isNotEmpty() }.joinToString("\n") { if (it.startsWith(Match.APP)) "App ${it.removePrefix(Match.APP)}" else it }); line("Notizen", e.notes); line("Liste", if (e.trashed) "Papierkorb" else v.lists.find { it.id == e.listId }?.name.orEmpty())
    if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary)
    if (!e.trashed) { Button(edit, Modifier.fillMaxWidth()) { Text("Bearbeiten") }; OutlinedButton({ Session.change { it.trash(e.id!!) }; back() }, Modifier.fillMaxWidth()) { Text("In den Papierkorb") } }
    else { Button({ Session.change { it.move(e.id!!, it.lists.first().id) }; back() }, Modifier.fillMaxWidth()) { Text("Wiederherstellen in „${v.lists.first().name}“") }; OutlinedButton({ if (sure) { Session.change { it.destroy(e.id!!) }; back() } else sure = true }, Modifier.fillMaxWidth()) { Text(if (sure) "Wirklich endgültig löschen?" else "Endgültig löschen") } }
}
@Composable private fun Editor(e: Item, v: Vault, back: () -> Unit) = Page(if (e.id == null) "Neuer Eintrag" else "Bearbeiten", back) {
    var i by remember { mutableStateOf(e) }; var err by remember { mutableStateOf("") }
    @Composable fun f(l: String, t: String, lines: Int = 1, on: (String) -> Unit) = OutlinedTextField(t, on, Modifier.fillMaxWidth(), label = { Text(l) }, singleLine = lines == 1, minLines = lines)
    f("Titel", i.title) { i = i.copy(title = it) }; ListPicker(v.lists, v.lists.find { it.id == i.listId } ?: v.lists.first()) { i = i.copy(listId = it.id) }
    f("Adresse", i.url) { i = i.copy(url = it) }; f("Benutzername", i.username) { i = i.copy(username = it) }; CodeField(i.password, { i = i.copy(password = it) }, "Passwort")
    TextButton({ i = i.copy(password = Vault.generate()) }) { Text("Sicheres Passwort erzeugen") }; f("Notizen", i.notes, 3) { i = i.copy(notes = it) }; Err(err)
    Button({ if (i.title.isBlank() && i.url.isBlank()) err = "Bitte einen Titel oder eine Adresse eingeben." else { Session.change { it.save(i.copy(title = i.title.ifBlank { i.url })) }; back() } }, Modifier.fillMaxWidth()) { Text("Speichern") }
}

@Composable private fun NasScreen(v: Vault?, back: () -> Unit, folder: () -> Unit, needsCode: (ByteArray, NasConfig) -> Unit) = Page("Synology", back) {
    val c = v?.nas
    if (c != null) {
        val base = Session.prefs.getString("nas.base", c.address).orEmpty(); var sure by remember { mutableStateOf(false) }
        Text(Session.nas?.text ?: "Abgleich läuft …", fontWeight = FontWeight.SemiBold, color = if (Session.nas?.ok == false) MaterialTheme.colorScheme.error else Color.Unspecified); Text("${base.removeSuffix("/webapi")}\nOrdner ${c.folder}\nBenutzer ${c.user}")
        if (base.startsWith("http:")) Text("Der Tresor ist immer verschlüsselt. Das Passwort der Synology geht hier aber unverschlüsselt durchs WLAN. Trenne und verbinde neu.", style = MaterialTheme.typography.bodySmall)
        Button({ Session.retryNas() }, Modifier.fillMaxWidth()) { Text("Jetzt abgleichen") }; if (base.endsWith("/webapi")) OutlinedButton(folder, Modifier.fillMaxWidth()) { Text("Ordner ändern") }
        HorizontalDivider(); Text("Zahlencode ändern oder zurücksetzen", style = MaterialTheme.typography.titleMedium); Text("Lege in diesen Ordner eine Textdatei „Zahlencode.txt“, in der nur 4 Zahlen stehen. Beim nächsten Abgleich gilt der neue Zahlencode und die Datei wird gelöscht. Das geht auch, wenn du den alten vergessen hast.")
        HorizontalDivider(); if (sure) Text("Der Tresor bleibt auf dem Handy und auf der Synology. Er wird nur nicht mehr abgeglichen.")
        OutlinedButton({ if (sure) Session.disconnectNas() else sure = true }, Modifier.fillMaxWidth()) { Text(if (sure) "Wirklich trennen" else "Trennen und neu verbinden") }; return@Page
    }
    var a by remember { mutableStateOf("") }; var f by remember { mutableStateOf("passwoerter") }; var u by remember { mutableStateOf("") }; var p by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
    Text("Der verschlüsselte Tresor liegt dann auch auf der Synology. Ohne Verbindung arbeitest du mit der Kopie auf dem Handy weiter.")
    @Composable fun field(l: String, x: String, on: (String) -> Unit) = OutlinedTextField(x, on, Modifier.fillMaxWidth(), label = { Text(l) }, singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Next))
    var seeking by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    field("Adresse, zum Beispiel 192.168.1.10", a) { a = it }
    TextButton({ if (!seeking) { seeking = true; err = ""; scope.launch { try { a = withContext(Dispatchers.IO) { Dsm.search() } } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message.orEmpty() } finally { seeking = false } } } }, contentPadding = PaddingValues(0.dp), enabled = !seeking) { Text(if (seeking) "Sucht im WLAN …" else "Synology im WLAN suchen") }
    field("Ordner auf der Synology", f) { f = it }; field("Benutzer", u) { u = it }; CodeField(p, { p = it }, "Passwort"); Err(err)
    Busy("Verbinden", a.isNotBlank() && f.isNotBlank() && u.isNotBlank() && p.isNotEmpty(), onError = { err = (it.cause ?: it).message.orEmpty() }) { err = ""; val cfg = NasConfig(a.trim(), f.trim(), u.trim(), p); val b = withContext(Dispatchers.IO) { Session.connectNas(cfg) }; if (b != null) needsCode(b, cfg) else back() }
    Text("Nimm am besten einen eigenen Benutzer ohne Adminrechte, der nur in diesen Ordner schreiben und die File Station benutzen darf.", style = MaterialTheme.typography.bodySmall)
}
@Composable private fun SyncScreen(back: () -> Unit) = Page("Abgleich mit dem PC", back) {
    val code = remember { Session.prefs.getString("pair", null) ?: Pairing.create().also { Session.prefs.edit().putString("pair", it).apply() } }; var fresh by remember { mutableStateOf(code) }
    var ip by remember { mutableStateOf(Pairing.address()) }; var status by remember { mutableStateOf("Warte auf den PC …") }; val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(Unit) { while (true) { delay(2000); ip = Pairing.address(); Session.touch() } }
    DisposableEffect(fresh) {
        val main = Handler(Looper.getMainLooper())
        val s = runCatching { SyncServer(fresh, object : SyncBackend {
            override val hasVault get() = Session.hasVault
            override fun current() = Session.current(); override fun rev(b: ByteArray?) = Session.rev(b); override fun receive(b: ByteArray) = Session.receive(b)
            override fun <T> run(c: Callable<T>): T = Session.io.submit(c).get()
        }) { main.post { status = it } } }.onFailure { status = "Der Empfänger konnte nicht gestartet werden. Bitte die App neu öffnen." }.getOrNull()
        onDispose { s?.close() }
    }
    Text("Klicke am PC im Passwortmanager auf „Mit Handy abgleichen“ und gib das hier ein:")
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
        Text("Adresse", style = MaterialTheme.typography.labelMedium); Text(ip ?: "Kein WLAN verbunden", style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
        Text("Kopplungscode", style = MaterialTheme.typography.labelMedium); Text(Pairing.pretty(fresh), style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace) } }
    Text(status, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    Text("Beide Geräte müssen im selben WLAN sein. Lass diese Seite offen, bis der PC fertig ist. Den Kopplungscode merkt sich der PC.", style = MaterialTheme.typography.bodySmall)
    TextButton({ fresh = Pairing.create(); Session.prefs.edit().putString("pair", fresh).apply() }) { Text("Neuen Kopplungscode erzeugen") }
}
@Composable private fun Options(v: Vault, back: () -> Unit, go: (Nav) -> Unit) = Page("Einstellungen", back) {
    val am = LocalContext.current.getSystemService(AutofillManager::class.java); val on = am?.hasEnabledAutofillServices() == true; val f = Updates.found
    @Composable fun row(t: String, sub: String, to: Nav) = ListItem({ Text(t) }, Modifier.clickable { go(to) }, supportingContent = { Text(sub) }, trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) }, colors = ListItemDefaults.colors(containerColor = Color.Transparent))
    Column {
        row("Automatisch ausfüllen", if (on) "Eingeschaltet" else "Noch nicht eingeschaltet", Nav.Fill)
        row("Öffnen und sperren", "Zahlencode, Wiederherstellungscode, ${Session.lockMinutes} Min.", Nav.Locking)
        row("Synology", if (v.nas == null) "Nicht verbunden" else Session.nas?.text ?: "Verbunden", Nav.NasPage)
        row("Aus Google übernehmen", "Exportierte Passwörter einlesen", Nav.Google)
        row("Aus Textdatei übernehmen", "Eigene Liste (.txt) einlesen", Nav.TextFile)
        row("Sicherung", "Verschlüsselt speichern oder einlesen", Nav.Backup)
        row("Version und Update", if (f != null) "Version ${f.name} ist da" else "Version ${Update.NAME} ist installiert", Nav.Version)
        row("Was ist neu", "Neuerungen der letzten Versionen", Nav.Neu)
        row("Direkt mit dem PC abgleichen", "Ohne Synology, im selben WLAN", Nav.Sync)
    }
}
@Composable private fun FillPage(back: () -> Unit) = Page("Automatisch ausfüllen", back) {
    val c = LocalContext.current; val am = c.getSystemService(AutofillManager::class.java); var on by remember { mutableStateOf(am?.hasEnabledAutofillServices() == true) }; var msg by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { on = am?.hasEnabledAutofillServices() == true; delay(1000) } }
    Text(if (on) "1. Eingeschaltet: Android nutzt diese App statt Google." else "1. Wähle diese App als bevorzugten Dienst für Passwörter.")
    if (!on) Button({ runCatching { c.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${c.packageName}"))) }.onFailure { msg = "Bitte in den Android-Einstellungen nach „Autofill“ oder „Passwörter“ suchen." } }, Modifier.fillMaxWidth()) { Text("Jetzt einschalten") }
    Text("2. In Chrome unter „Autofill-Dienste“ die Option „Mit einem anderen Dienst automatisch ausfüllen“ wählen und Chrome neu starten.")
    OutlinedButton({ runCatching { c.startActivity(Intent(Intent.ACTION_APPLICATION_PREFERENCES).addCategory(Intent.CATEGORY_DEFAULT).addCategory(Intent.CATEGORY_APP_BROWSER).addCategory(Intent.CATEGORY_PREFERENCE).setPackage("com.android.chrome").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { msg = "Bitte Chrome öffnen: Menü, Einstellungen, Autofill-Dienste." } }, Modifier.fillMaxWidth()) { Text("Chrome-Einstellung öffnen") }
    if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary)
}
@Composable private fun LockPage(back: () -> Unit, go: (Nav) -> Unit) = Page("Öffnen und sperren", back) {
    var min by remember { mutableIntStateOf(Session.lockMinutes) }
    OutlinedButton({ go(Nav.PinPage) }, Modifier.fillMaxWidth()) { Text("Zahlencode ändern") }; OutlinedButton({ go(Nav.Recovery) }, Modifier.fillMaxWidth()) { Text("Wiederherstellungscode anzeigen") }
    HorizontalDivider(); Text("Automatisch sperren nach", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { listOf(1, 5, 15, 30).forEach { m -> FilterChip(min == m, { min = m; Session.lockMinutes = m }, { Text("$m Min.") }) } }
    Text("Wenn der Bildschirm ausgeht, sperrt sich der Tresor sofort.", style = MaterialTheme.typography.bodySmall)
}
@Composable private fun BackupPage(back: () -> Unit, restore: () -> Unit) = Page("Sicherung", back) {
    val c = LocalContext.current; var msg by remember { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u -> if (u != null) Session.io.execute { val r = runCatching { c.contentResolver.openOutputStream(u)!!.use { it.write(Session.current()!!) } }; Handler(Looper.getMainLooper()).post { msg = if (r.isSuccess) "Verschlüsselte Sicherung gespeichert." else "Die Sicherung konnte nicht gespeichert werden." } } }
    Text("Die Sicherung ist verschlüsselt. Öffnen lässt sie sich mit dem Wiederherstellungscode.")
    OutlinedButton({ save.launch("Passwoerter-${LocalDate.now()}.kdbx") }, Modifier.fillMaxWidth()) { Text("Verschlüsselte Sicherung speichern") }; OutlinedButton(restore, Modifier.fillMaxWidth()) { Text("Sicherung einlesen") }
    if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary)
}
