package lokal.passwort

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.inputmethod.InlineSuggestionsRequest
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Erscheint kurz ueber der anderen App: entsperren, suchen, erzeugen oder ein neues Login speichern. */
class AutofillActivity : ComponentActivity() {
    companion object { const val MODE = "mode" }
    private val target by lazy { intent.getStringExtra("target").orEmpty() }
    private val user by lazy { intent.getParcelableExtra<AutofillId>("u") }
    private val pass by lazy { intent.getParcelableArrayExtra("p").orEmpty().map { it as AutofillId } }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s); enableEdgeToEdge(); window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setResult(RESULT_CANCELED)
        val mode = intent.getStringExtra(MODE)
        setContent { Look { Surface(Modifier.fillMaxSize()) {
            if (Session.vault == null) UnlockScreen(if (mode == "save") "Danach kannst du das Login für ${Match.name(target)} speichern." else "Danach wählst du das Login für ${Match.name(target)}.") { if (mode == "unlock") unlocked() }
            else when (mode) { "save" -> Save(); "new" -> LaunchedEffect(Unit) { fill(null, Vault.generate()) }; else -> Pick() }
        } } }
    }
    private fun finishWith(p: Parcelable) { setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, p)); finish() }
    private fun unlocked() {
        // Genau ein Treffer: gleich eintragen. Sonst zeigt diese Seite die Auswahl.
        Match.find(Session.vault!!.items, target).singleOrNull()?.takeIf { !intent.getBooleanExtra("new", false) }?.let { fill(it.username, it.password) }
    }
    private fun fill(u: String?, p: String) { Session.touch(); finishWith(Fill.dataset(this, user.takeIf { u != null }, pass, u.orEmpty(), p, u.orEmpty(), Match.name(target))) }

    @Composable private fun Pick() {
        var q by remember { mutableStateOf("") }; var ask by remember { mutableStateOf<Item?>(null) }
        val all = Session.vault?.items.orEmpty().filter { !it.trashed }; val hits = remember(all) { Match.find(all, target) }
        val shown = if (q.isBlank()) hits + (all - hits.toSet()) else all.filter { "${it.title} ${it.username} ${it.url}".contains(q.trim(), true) }
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            Text("Login für ${Match.name(target)}", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Suchen") }, singleLine = true)
            LazyColumn(Modifier.weight(1f)) { items(shown, key = { it.id!! }) { e -> Row(e, if (e in hits) "Passt zu dieser Seite" else null) { if (e in hits) fill(e.username, e.password) else ask = e } } }
            if (intent.getBooleanExtra("new", false)) Button({ fill(null, Vault.generate()) }, Modifier.fillMaxWidth()) { Text("Sicheres Passwort erzeugen") }
            TextButton({ finish() }, Modifier.align(Alignment.End)) { Text("Abbrechen") }
        }
        ask?.let { e -> // Schutz vor gefaelschten Seiten: fremde Zuordnung nur nach klarer Rueckfrage
            AlertDialog({ ask = null }, title = { Text("Passt das wirklich?") }, text = { Text("„${e.title}“ ist für ${Match.name(e.url.ifBlank { "eine andere Adresse" })} gespeichert, nicht für ${Match.name(target)}. Trage es nur ein, wenn du dieser ${if (target.startsWith(Match.APP)) "App" else "Seite"} vertraust.") },
                confirmButton = { TextButton({ if (target.startsWith("http://") && Match.url(e.url)?.isHttps == true) { ask = null; return@TextButton }; Session.change { it.save(e.copy(extraUrls = e.extraUrls + target)) }; fill(e.username, e.password) }) { Text("Eintragen und merken") } },
                dismissButton = { TextButton({ ask = null }) { Text("Abbrechen") } })
        }
    }
    @Composable private fun Row(e: Item, hint: String?, onClick: () -> Unit) = ListItem({ Text(e.title.ifEmpty { "(ohne Titel)" }) }, Modifier.clickable(onClick = onClick), supportingContent = { Text(listOfNotNull(e.username.ifEmpty { null }, hint).joinToString(" · ")) }, leadingContent = { Badge(e.title) })

    @Composable private fun Save() {
        val v = Session.vault ?: return; val pw = intent.getStringExtra("pass").orEmpty(); var u by remember { mutableStateOf(intent.getStringExtra("user").orEmpty()) }
        val hits = Match.find(v.items, target); val old = hits.find { it.username.equals(u, true) } ?: hits.singleOrNull()?.takeIf { u.isEmpty() }
        var list by remember { mutableStateOf(v.lists.firstOrNull { it.id.toString() == Session.prefs.getString("list", null) } ?: v.lists.first()) }
        if (old != null && old.password == pw) { LaunchedEffect(Unit) { finish() }; return }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            Text(if (old != null) "Passwort aktualisieren?" else "Login speichern?", style = MaterialTheme.typography.headlineSmall); Text(Match.name(target))
            OutlinedTextField(u, { u = it }, Modifier.fillMaxWidth(), label = { Text("Benutzername") }, singleLine = true)
            if (old == null) ListPicker(v.lists, list) { list = it }
            Button({
                Session.prefs.edit().putString("list", list.id.toString()).apply()
                Session.change { if (old != null) it.save(old.copy(password = pw)) else it.save(Item(listId = list.id, title = Match.name(target), username = u, password = pw, url = target)) }; setResult(RESULT_OK); finish()
            }, Modifier.fillMaxWidth()) { Text(if (old != null) "Aktualisieren" else "Speichern") }
            OutlinedButton({ finish() }, Modifier.fillMaxWidth()) { Text("Nicht jetzt") }
        }
    }
}
