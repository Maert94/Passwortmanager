package lokal.passwort

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Gleiche Regeln wie match.js in der PC-App. */
object Match {
    private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val ip = Regex("^[0-9.]+$|:")
    fun url(s: String): HttpUrl? = s.trim().let { if (it.isEmpty()) null else (if (scheme.containsMatchIn(it)) it else "https://$it").toHttpUrlOrNull() }
    private fun domain(u: HttpUrl) = if (ip.containsMatchIn(u.host)) null else u.topPrivateDomain()
    fun site(s: String) = url(s)?.let { domain(it) ?: it.host }

    fun web(entryUrl: String, page: String): Int {
        val e = url(entryUrl) ?: return 0
        val p = url(page) ?: return 0
        if (!p.isHttps && e.isHttps) return 0 // nie ein https-Passwort auf unverschluesselter Seite
        if (e.host == p.host) return if (e.port == p.port) 4 else 3
        val d = domain(e) ?: return 0
        if (d != domain(p)) return 0
        return if (e.host.removePrefix("www.") == p.host.removePrefix("www.")) 3 else 1
    }

    /** target ist "https://…" (Seite im Browser) oder "androidapp://paket" (App). */
    fun score(e: Item, target: String) = (listOf(e.url) + e.extraUrls).maxOf {
        if (target.startsWith(APP)) { if (it.trim().trimEnd('/') == target) 4 else 0 } else web(it, target)
    }
    fun find(items: List<Item>, target: String) = items.filter { !it.trashed }.map { score(it, target) to it }.filter { it.first > 0 }
        .sortedWith(compareByDescending<Pair<Int, Item>> { it.first }.thenByDescending { it.second.modified }).map { it.second }

    fun name(target: String) = if (target.startsWith(APP)) target.removePrefix(APP) else site(target) ?: target
    const val APP = "androidapp://"
}
