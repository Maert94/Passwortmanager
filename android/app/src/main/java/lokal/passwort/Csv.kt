package lokal.passwort

/** Import der Export-Datei des Google Passwortmanagers. Gegenstueck: csv.js. */
object Csv {
    fun parse(text: String): List<List<String>> {
        val s = text.removePrefix("\uFEFF"); val head = s.lineSequence().firstOrNull().orEmpty(); val sep = if (',' !in head && ';' in head) ';' else ','
        val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val cell = StringBuilder(); var q = false; var i = 0
        fun endCell() { row.add(cell.toString()); cell.setLength(0) }
        while (i < s.length) {
            val c = s[i]
            if (q) { if (c == '"') { if (s.getOrNull(i + 1) == '"') { cell.append('"'); i++ } else q = false } else cell.append(c) }
            else if (c == '"' && cell.isEmpty()) q = true
            else if (c == sep) endCell()
            else if (c == '\n' || c == '\r') { if (c == '\r' && s.getOrNull(i + 1) == '\n') i++; endCell(); rows.add(row); row = mutableListOf() }
            else cell.append(c)
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { endCell(); rows.add(row) }
        return rows.filter { r -> r.any { it.isNotEmpty() } }
    }
    private val COLS = mapOf("title" to listOf("name", "title", "titel"), "url" to listOf("url", "website", "login_uri"), "username" to listOf("username", "user name", "login_username", "benutzername"), "password" to listOf("password", "login_password", "passwort"), "notes" to listOf("note", "notes", "notizen"))
    fun logins(text: String): List<Item> {
        val all = parse(text); val h = all.firstOrNull().orEmpty().map { it.trim().lowercase() }; val ix = COLS.mapValues { (_, n) -> h.indexOfFirst { it in n } }
        require(ix["password"]!! >= 0 && (ix["url"]!! >= 0 || ix["title"]!! >= 0)) { "Diese Datei sieht nicht nach einem Passwort-Export aus. Wähle die CSV-Datei aus dem Google Passwortmanager." }
        return all.drop(1).map { r ->
            fun g(k: String) = r.getOrNull(ix[k]!!).orEmpty()
            val url = Regex("^android://[^@]*@([\\w.]+)/?$").find(g("url"))?.let { Match.APP + it.groupValues[1] } ?: g("url")
            Item(title = g("title").ifEmpty { url }, url = url, username = g("username"), password = g("password"), notes = g("notes"))
        }.filter { it.password.isNotEmpty() || it.username.isNotEmpty() }
    }
}
