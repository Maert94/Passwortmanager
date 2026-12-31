package lokal.passwort

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Ablage ueber die File-Station-Schnittstelle der Synology, wie in Kira: kein Zusatzpaket noetig, nur HTTPS (Port 5001).
 * Benutzt werden nur Anmelden, Auflisten, Herunterladen, Hochladen und das Loeschen der Zahlencode-Datei.
 */
class Dsm(override val link: NasLink, private val cfg: NasConfig) : Drive {
    private val base = link.base.toHttpUrl(); private val http = Nas.client(link.pin)
    private val folder = "/" + Nas.parts(cfg.folder).joinToString("/")
    private var apis: JSONObject? = null; private var sid = ""
    private class Code(val code: Int) : Exception()

    private fun <T> send(cgi: String, query: Map<String, String>, body: RequestBody, f: (Response) -> T): T {
        val url = base.newBuilder().apply { cgi.split('/').forEach { addPathSegment(it) }; query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val r = try { http.newCall(Request.Builder().url(url).post(body).apply { if (sid.isNotEmpty()) header("Cookie", "id=$sid") }.build()).execute() } catch (_: javax.net.ssl.SSLException) { throw NasError(NasError.Kind.OTHER, "Das Zertifikat der Synology ist ein anderes als beim Verbinden. Wurde es erneuert, dann verbinde unter „Synology“ neu.") } catch (_: IOException) { throw NasError(NasError.Kind.OFFLINE, "Die Synology ist gerade nicht erreichbar.") }
        return r.use { try { f(it) } catch (_: IOException) { throw NasError(NasError.Kind.OFFLINE, "Die Verbindung zur Synology ist abgebrochen.") } }
    }
    private fun form(vararg p: Pair<String, String>) = FormBody.Builder(Charsets.UTF_8).apply { p.forEach { (k, v) -> add(k, v) } }.build()
    private fun json(r: Response): JSONObject { if (r.code != 200) throw NasError(NasError.Kind.OTHER, "Die Synology meldet Code ${r.code}."); return try { JSONObject(r.body!!.string()) } catch (_: JSONException) { throw NasError(NasError.Kind.OTHER, "Unter dieser Adresse antwortet keine Synology.") } }
    private fun code(j: JSONObject) = j.optJSONObject("error")?.optInt("code", 100) ?: 100
    /** true = hier antwortet eine Synology. Sendet keine Zugangsdaten. */
    fun probe(): Boolean = try { apis = send("query.cgi", emptyMap(), form("api" to "SYNO.API.Info", "version" to "1", "method" to "query", "query" to listOf(AUTH, LIST, DOWN, UP, DEL).joinToString(","))) { if (it.code == 200) json(it) else null }?.optJSONObject("data"); apis?.has(AUTH) == true } catch (e: NasError) { if (e.kind == NasError.Kind.OFFLINE) throw e; false }
    private fun cgi(api: String): String { if (apis == null && !probe()) throw NasError(NasError.Kind.OTHER, "Unter dieser Adresse antwortet keine Synology."); return apis!!.optJSONObject(api)?.optString("path")?.takeIf { Regex("[A-Za-z0-9_/-]+\\.cgi").matches(it) } ?: throw NasError(NasError.Kind.RIGHTS, "Die File Station ist auf der Synology nicht verfügbar.") }
    fun login() {
        val path = cgi(AUTH); val v = apis!!.getJSONObject(AUTH).optInt("maxVersion", 3).coerceIn(3, 6)
        val j = send(path, emptyMap(), form("api" to AUTH, "version" to "$v", "method" to "login", "account" to cfg.user, "passwd" to cfg.password, "session" to "FileStation", "format" to "sid"), ::json)
        if (!j.optBoolean("success")) when (val k = code(j)) {
            400 -> throw NasError(NasError.Kind.AUTH, "Benutzername oder Passwort stimmt nicht."); 401 -> throw NasError(NasError.Kind.AUTH, "Dieser Benutzer ist auf der Synology deaktiviert.")
            402, 105 -> throw NasError(NasError.Kind.RIGHTS, "Diesem Benutzer fehlt auf der Synology die Berechtigung für die Anwendung „File Station“.")
            403, 404, 406 -> throw NasError(NasError.Kind.AUTH, "Dieser Benutzer verlangt eine Bestätigung in zwei Schritten. Nimm dafür einen eigenen Benutzer ohne Adminrechte und ohne diese Pflicht.")
            407 -> throw NasError(NasError.Kind.AUTH, "Die Synology hat dein Handy nach mehreren Fehlversuchen gesperrt. Gib es in DSM unter Sicherheit, Konto wieder frei."); in 408..410 -> throw NasError(NasError.Kind.AUTH, "Das Passwort dieses Benutzers ist abgelaufen. Setze auf der Synology ein neues.")
            else -> throw NasError(NasError.Kind.OTHER, "Die Anmeldung bei der Synology hat nicht geklappt (Code $k).")
        }
        sid = j.getJSONObject("data").getString("sid")
    }
    /** Abgelaufene Anmeldung einmal erneuern, uebrige Fehler verstaendlich melden. */
    private fun <T> call(f: () -> T): T {
        repeat(2) { n -> if (sid.isEmpty()) login(); try { return f() } catch (e: Code) { if (n == 0 && e.code in setOf(106, 107, 119)) sid = "" else throw when (e.code) {
            105, 407 -> NasError(NasError.Kind.OTHER, "Der Benutzer darf im Ordner „${folder.drop(1)}“ nicht lesen und schreiben."); 408 -> NasError(NasError.Kind.OTHER, "Den Ordner „${folder.drop(1)}“ gibt es auf der Synology nicht."); 415, 416, 1804 -> NasError(NasError.Kind.OTHER, "Auf der Synology ist kein Platz mehr."); else -> NasError(NasError.Kind.OTHER, "Die Synology meldet Fehler ${e.code}.") } } }
        error("unerreichbar")
    }
    private fun ask(api: String, method: String, vararg p: Pair<String, String>): JSONObject { val j = send(cgi(api), emptyMap(), form("api" to api, "version" to "2", "method" to method, "_sid" to sid, *p), ::json); if (!j.optBoolean("success")) throw Code(code(j)); return j.optJSONObject("data") ?: JSONObject() }
    private fun path(name: String) = JSONArray().put("$folder/$name").toString().replace("\\/", "/")

    /** Dateinamen im Tresor-Ordner; null = der Ordner fehlt noch und wird beim Hochladen angelegt. */
    private fun names(): List<String>? = call { val out = mutableListOf<String>(); try { while (true) { val d = ask(LIST, "list", "folder_path" to folder, "offset" to "${out.size}", "limit" to "1000"); val a = d.getJSONArray("files"); for (i in 0 until a.length()) out += a.getJSONObject(i).getString("name"); if (a.length() == 0 || out.size >= d.optInt("total")) break }; out } catch (e: Code) { if (e.code == 408) null else throw e } }
    private fun load(name: String, small: Boolean): ByteArray = call { send(cgi(DOWN), emptyMap(), form("api" to DOWN, "version" to "2", "method" to "download", "_sid" to sid, "path" to path(name), "mode" to "download")) { r ->
        if (r.header("Content-Type").orEmpty().contains("json")) throw Code(code(json(r))); if (r.code != 200) throw NasError(NasError.Kind.OTHER, "Die Synology meldet beim Laden Code ${r.code}.")
        if (small) r.peekBody(200).bytes() else r.body!!.bytes() } }
    private fun current(): ByteArray? = if (names()?.contains(FILE) == true) load(FILE, false) else null

    /** Als Kennung dient der Inhalt selbst: Die Zeitangaben der Synology sind nur sekundengenau. */
    override fun get(etag: String?): Nas.Got { val b = current() ?: return Nas.Got(404, null, null); val h = Session.hash(b); return if (h == etag) Nas.Got(304, h, null) else Nas.Got(200, h, b) }
    override fun put(b: ByteArray, etag: String?, isNew: Boolean): Boolean {
        val now = current()?.let(Session::hash); if (isNew && now != null || !isNew && etag != null && now != etag) return false
        return try { call { upload(b, !isNew) }; true } catch (e: Exists) { false }
    }
    private class Exists : Exception()
    private fun upload(b: ByteArray, overwrite: Boolean) {
        // Aufbau wie bei einem Browser-Formular; die Datei muss zuletzt kommen
        val mark = "----lpm" + java.util.UUID.randomUUID().toString().replace("-", ""); fun field(k: String, v: String) = "--$mark\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n"
        val head = field("path", folder) + field("create_parents", "true") + field("overwrite", "$overwrite") + "--$mark\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$FILE\"\r\nContent-Type: application/octet-stream\r\n\r\n"
        val j = send(cgi(UP), linkedMapOf("api" to UP, "version" to "2", "method" to "upload", "_sid" to sid), (head.toByteArray() + b + "\r\n--$mark--\r\n".toByteArray()).toRequestBody("multipart/form-data; boundary=$mark".toMediaType()), ::json)
        if (!j.optBoolean("success")) { val k = code(j); if (!overwrite && k in setOf(414, 1805)) throw Exists(); throw Code(k) }
    }
    override fun pinFile(): Nas.PinFile? { val n = names().orEmpty().firstOrNull { it.lowercase() in Nas.PIN_FILES } ?: return null; val b = load(n, true); return Nas.PinFile(n, Nas.digits(b), Session.hash(b)) }
    override fun delete(name: String) { require(name.lowercase() in Nas.PIN_FILES); call { ask(DEL, "delete", "path" to path(name)) } }

    override fun deleteVault() { call { ask(DEL, "delete", "path" to path(FILE)) } }
    /** Unterordner zum Auswaehlen; ohne Pfad die gemeinsamen Ordner. */
    fun folders(p: String): List<String> = if (p.isEmpty()) shares() else call { val out = mutableListOf<String>(); var off = 0
        while (true) { val d = ask(LIST, "list", "folder_path" to "/$p", "offset" to "$off", "limit" to "1000"); val a = d.getJSONArray("files"); for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.optBoolean("isdir") && it.getString("name")[0] !in "#@.") out += it.getString("name") }; off += a.length(); if (a.length() == 0 || off >= d.optInt("total")) break }; out.sortedBy { it.lowercase() } }

    /** Gemeinsame Ordner, in die dieser Benutzer schreiben darf. */
    fun shares(): List<String> = call { val a = ask(LIST, "list_share", "additional" to "[\"perm\"]").getJSONArray("shares"); List(a.length()) { a.getJSONObject(it) }.filter { it.optJSONObject("additional")?.optJSONObject("perm")?.optString("share_right") != "RO" }.map { it.getString("name") } }
    fun checkShare() { val s = shares(); val top = Nas.parts(cfg.folder).first(); if (s.none { it.equals(top, true) }) throw NasError(NasError.Kind.OTHER, if (s.isEmpty()) "Dieser Benutzer darf auf der Synology in keinen Ordner schreiben." else "In einen Ordner „$top“ darf dieser Benutzer nicht schreiben. Möglich sind: ${s.joinToString(", ")}.") }

    companion object {
        private const val FILE = "Passwoerter.kdbx"; private const val AUTH = "SYNO.API.Auth"; private const val LIST = "SYNO.FileStation.List"; private const val DOWN = "SYNO.FileStation.Download"; private const val UP = "SYNO.FileStation.Upload"; private const val DEL = "SYNO.FileStation.Delete"
        fun answers(host: String, port: Int, wait: Int): Boolean { Socket().use { it.connect(InetSocketAddress(host, port), wait) }; val b = "https://$host:$port/webapi"; val pin = Nas.certificate(b) ?: return false; return Dsm(NasLink(b, pin), NasConfig("", "x", "", "")).probe() }
        /** Fragt auf Knopfdruck alle Adressen des eigenen WLANs nach einer Synology. */
        fun search(): String {
            val nets = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("rmnet") }.flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && it.isSiteLocalAddress }.map { it.hostAddress!!.substringBeforeLast('.') }.distinct()
            if (nets.isEmpty()) error("Verbinde dein Handy zuerst mit dem WLAN zu Hause.")
            val hit = ConcurrentLinkedQueue<String>(); val ex = Executors.newFixedThreadPool(48)
            for (n in nets) for (i in 1..254) ex.execute { if (hit.isEmpty() && runCatching { answers("$n.$i", 5001, 700) }.getOrDefault(false)) hit.add("$n.$i") }
            ex.shutdown(); ex.awaitTermination(40, TimeUnit.SECONDS); ex.shutdownNow(); return hit.peek() ?: error("Keine Synology gefunden. Trag die Adresse von Hand ein.")
        }
    }
}
