package lokal.passwort

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/**
 * Liest eine selbst gefuehrte Textliste: Strichlinie, Titel, Strichlinie, darunter "Feld: Wert" und freie Zeilen.
 * Grundsatz: Was nicht eindeutig zuzuordnen ist, landet in der Notiz. Nichts verschwindet still.
 */
object TextList {
    /** Editor-Dateien kommen als UTF-8, UTF-16 oder im alten Windows-Zeichensatz. */
    fun decode(b: ByteArray): String {
        fun u(i: Int) = b.getOrNull(i)?.toInt()?.and(255)
        return if (u(0) == 0xFF && u(1) == 0xFE) b.toString(Charsets.UTF_16LE).drop(1) else if (u(0) == 0xFE && u(1) == 0xFF) b.toString(Charsets.UTF_16BE).drop(1)
        else try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF") } catch (_: CharacterCodingException) { b.toString(Charset.forName("windows-1252")) }
    }
    private val RULE = Regex("[-–—=_*]{4,}"); private val FIELD = Regex("(\\p{L}[^:\\t]{0,39}?)\\s*:(?!//)\\s*(.*)")
    private val WEB = Regex("(https?://\\S+|(www\\.)?[\\p{L}\\d-]+(\\.[\\p{L}\\d-]+)*\\.\\p{L}{2,}(:\\d+)?(/\\S*)?|(\\d{1,3}\\.){3}\\d{1,3}(:\\d+)?(/\\S*)?)", RegexOption.IGNORE_CASE); private val IP = Regex("(\\d{1,3}\\.){3}\\d{1,3}(:\\d+)?(/.*)?")
    private val SECRET = Regex("passwor[td]|passwort|kennwort|^pw$|\\bpin\\b|\\bpuk\\b", RegexOption.IGNORE_CASE); private val PLAIN_SECRET = Regex("(passwor[td]|kennwort|pw)", RegexOption.IGNORE_CASE)
    private val USER = Regex("^(login|log-in|user|account|admin|e-?mail|mail)\\b|username|konto|benutzer", RegexOption.IGNORE_CASE); private val ADDRESS = Regex("domain|url|adresse|web|homepage|link|seite|server|host|^ip\\b", RegexOption.IGNORE_CASE)
    private fun empty(v: String) = v.all { it == '.' || it == '…' || it.isWhitespace() }
    private fun address(v: String) = if (IP.matches(v)) "http://$v" else v // Geraete im Heimnetz haben oft nur http

    private class Account(var sub: String) { var user = ""; val secrets = mutableListOf<Pair<String, String>>(); val urls = mutableListOf<String>(); val notes = mutableListOf<String>(); val real get() = user.isNotEmpty() || secrets.isNotEmpty() }

    fun logins(text: String): List<Item> {
        val lines = text.lines(); val out = mutableListOf<Item>(); var title = ""; var body = mutableListOf<String>(); var i = 0
        while (i < lines.size) {
            if (RULE.matches(lines[i].trim())) {
                val end = (i + 2..i + 3).firstOrNull { e -> e < lines.size && RULE.matches(lines[e].trim()) && (i + 1 until e).all { lines[it].isNotBlank() && !RULE.matches(lines[it].trim()) } }
                if (end != null) { out += section(title, body); title = (i + 1 until end).joinToString(" ") { lines[it].trim() }; body = mutableListOf(); i = end + 1; continue }
            } else body += lines[i]
            i++
        }
        out += section(title, body)
        require(out.isNotEmpty()) { "In dieser Datei habe ich keine Zugänge gefunden. Erwartet werden Zeilen wie „Login: …“ und „Passwort: …“." }
        return out
    }

    private fun section(rawTitle: String, body: List<String>): List<Item> {
        val title = if (empty(rawTitle)) "" else rawTitle; val all = mutableListOf<Account>(); var pending = ""
        val blocks = mutableListOf<MutableList<String>>(); var open = false
        for (l in body) if (l.isBlank()) open = false else { if (!open) { blocks += mutableListOf<String>(); open = true }; blocks.last() += l }
        fun field(l: String): MatchResult? = l.trim().let { if (WEB.matches(it)) null else FIELD.matchEntire(it) }
        blocks.forEachIndexed { n, b ->
            if (b.size == 1 && field(b[0]) == null && !WEB.matches(b[0].trim()) && blocks.getOrNull(n + 1)?.let { field(it[0]) } != null) { if (!empty(b[0])) pending = b[0].trim(); return@forEachIndexed } // Ueberschrift mit Leerzeile
            var a = Account(pending).also { all += it }; pending = ""; var waiting: String? = null
            fun next(sub: String) { a = Account(sub).also { all += it } }
            fun take(key: String, v: String) {
                val generic = PLAIN_SECRET.matches(key)
                when {
                    SECRET.containsMatchIn(key) -> a.secrets += (if (generic) "" else key) to v
                    ADDRESS.containsMatchIn(key) && WEB.matches(v) -> a.urls += address(v)
                    USER.containsMatchIn(key) -> {
                        if (a.user.isNotEmpty() && a.secrets.isEmpty()) { a.notes += "$key: $v"; return }
                        if (a.user.isNotEmpty()) next("")
                        a.user = v; val who = key.replace(Regex("^(login|benutzer-?\\s?konto|benutzername|benutzer|konto|username|user|account)\\b[\\s-]*", RegexOption.IGNORE_CASE), "").trim(' ', '(', ')', '-')
                        if (a.sub.isEmpty() && who.isNotEmpty() && who != key) a.sub = who else if (a.sub.isEmpty() && key.startsWith("admin", true)) a.sub = "Admin"
                    }
                    else -> a.notes += "$key: $v"
                }
            }
            b.forEachIndexed { k, raw ->
                val l = raw.trim(); val f = field(raw); val w = waiting; waiting = null
                if (f != null) { val key = f.groupValues[1].trim(); val v = f.groupValues[2].trim(); if (v.isEmpty()) waiting = key else if (!empty(v)) take(key, v) }
                else if (w != null && raw[0].isWhitespace()) { if (!empty(l)) take(w, l) } // Wert steht in der naechsten Zeile
                else if (empty(l)) {}
                else {
                    val heads = b.getOrNull(k + 1)?.let(::field) != null; val web = WEB.matches(l)
                    if (heads && !web && (a.real || a.sub.isNotEmpty())) next(l) else if (heads && !web) a.sub = l else if (web) a.urls += address(l) else a.notes += l
                }
            }
        }
        // Bloecke ohne Login und Passwort (Geraetename, IP, Hinweise) gelten fuer den ganzen Abschnitt
        val info = all.filter { !it.real }; val real = all.filter { it.real }; val infoNotes = info.flatMap { x -> (if (x.sub.isNotEmpty()) listOf(x.sub) else emptyList()) + x.notes } + listOf(pending).filter { it.isNotEmpty() }
        val shared = info.flatMap { it.urls } + listOf(title).filter { WEB.matches(it) }.map(::address)
        fun item(sub: String, user: String, pw: String, urls: List<String>, notes: List<String>): Item { val u = (urls + shared).distinct(); return Item(title = listOf(title, sub).filter { it.isNotEmpty() }.joinToString(" – ").ifEmpty { u.firstOrNull() ?: user.ifEmpty { "Ohne Titel" } }, username = user, password = pw, url = u.firstOrNull().orEmpty(), extraUrls = u.drop(1), notes = (notes + infoNotes).distinct().joinToString("\n")) }
        if (real.isEmpty()) return if (infoNotes.isEmpty() && info.all { it.urls.isEmpty() }) emptyList() else listOf(item("", "", "", emptyList(), emptyList()))
        return real.flatMap { a ->
            val main = a.secrets.firstOrNull { it.first.isEmpty() } ?: a.secrets.firstOrNull(); val rest = a.secrets.toMutableList().also { it.remove(main) }
            val sub = a.sub.ifEmpty { if (a.user.isEmpty()) main?.first.orEmpty() else "" }
            listOf(item(sub, a.user, main?.second.orEmpty(), a.urls, a.notes)) + rest.map { (k, v) -> item(listOf(a.sub, k.ifEmpty { "weiteres Passwort" }).filter { it.isNotEmpty() }.joinToString(" "), "", v, a.urls, a.notes) }
        }
    }
}
