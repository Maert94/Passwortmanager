package lokal.passwort

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.Proxy
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Duration
import javax.net.ssl.*

class NasError(val kind: Kind, msg: String) : Exception(msg) { enum class Kind { OFFLINE, AUTH, RIGHTS, CODE, OTHER } }
data class NasLink(val base: String, val pin: String?) // pin = Fingerabdruck eines selbst ausgestellten NAS-Zertifikats

/** Ablage auf der eigenen NAS: File Station (Dsm.kt) oder WebDAV (Nas). */
interface Drive { val link: NasLink; fun get(etag: String?): Nas.Got; fun put(b: ByteArray, etag: String?, isNew: Boolean): Boolean; fun pinFile(): Nas.PinFile?; fun delete(name: String); fun deleteVault() }

/** WebDAV-Ablage auf der eigenen NAS. Dort liegt nur die verschluesselte KDBX-Datei. Gegenstueck: nas.js. */
class Nas(override val link: NasLink, cfg: NasConfig) : Drive {
    class Got(val status: Int, val etag: String?, val bytes: ByteArray?)
    private val url = link.base.toHttpUrl().newBuilder().apply { parts(cfg.folder).forEach { addPathSegment(it) } }.build()
    private val auth = Credentials.basic(cfg.user, cfg.password, Charsets.UTF_8)
    private val http = client(link.pin)

    private fun at(name: String) = url.newBuilder().addPathSegment(name).build()
    private fun <T> call(r: Request.Builder, name: String = FILE, f: (Response) -> T): T {
        val resp = try { http.newCall(r.url(at(name)).header("Authorization", auth).build()).execute() } catch (e: IOException) { throw NasError(NasError.Kind.OFFLINE, "Die NAS ist gerade nicht erreichbar.") }
        return resp.use { when (it.code) {
            401 -> throw NasError(NasError.Kind.AUTH, "Die NAS lehnt Benutzername oder Passwort ab."); 403 -> throw NasError(NasError.Kind.RIGHTS, "Der NAS-Benutzer darf in diesem Ordner nicht lesen und schreiben."); 507 -> throw NasError(NasError.Kind.OTHER, "Auf der NAS ist kein Platz mehr.")
            else -> try { f(it) } catch (e: IOException) { throw NasError(NasError.Kind.OFFLINE, "Die Verbindung zur NAS ist abgebrochen.") } } }
    }
    override fun get(etag: String?): Got = call(Request.Builder().get().apply { if (etag != null) header("If-None-Match", etag) }) { when (it.code) { 304, 404 -> Got(it.code, null, null); 200 -> Got(200, it.header("ETag"), it.body!!.bytes()); else -> throw NasError(NasError.Kind.OTHER, "Die NAS meldet einen Fehler (${it.code}).") } }
    /** false = inzwischen hat ein anderes Geraet geschrieben */
    override fun put(b: ByteArray, etag: String?, isNew: Boolean): Boolean = call(Request.Builder().put(b.toRequestBody("application/octet-stream".toMediaType())).apply { if (isNew) header("If-None-Match", "*") else if (etag != null && !etag.startsWith("W/")) header("If-Match", etag) }) { when {
        it.code == 412 || it.code == 423 -> false; it.code in setOf(404, 405, 409) -> throw NasError(NasError.Kind.OTHER, "Diesen Ordner gibt es auf der NAS nicht, oder er ist nicht für WebDAV freigegeben."); it.isSuccessful -> true; else -> throw NasError(NasError.Kind.OTHER, "Die NAS konnte die Datei nicht speichern (${it.code}).") } }

    // ---- Zahlencode ueber die Synology aendern: Textdatei mit 4 Zahlen im selben Ordner ----
    class PinFile(val name: String, val code: String, val tag: String)
    override fun pinFile(): PinFile? {
        for (n in DAV_NAMES) call(Request.Builder().get().header("Cache-Control", "no-cache"), n) { if (it.code == 200) { val b = it.peekBody(200).bytes(); PinFile(n, digits(b), Session.hash(b + "${it.header("ETag")}|${it.header("Last-Modified")}".toByteArray())) } else null }?.let { return it }
        return null
    }
    override fun delete(name: String) { require(name in DAV_NAMES); call(Request.Builder().delete(), name) { } }

    override fun deleteVault() = call(Request.Builder().delete()) { }

    companion object {
        private const val FILE = "Passwoerter.kdbx"
        val PIN_FILES = listOf("zahlencode.txt", "zahlencode.txt.txt")
        private val DAV_NAMES = listOf("Zahlencode.txt", "Zahlencode.txt.txt", "zahlencode.txt")
        fun digits(b: ByteArray) = b.filter { x -> x.toInt() in 0x21..0x7e }.map { x -> x.toInt().toChar() }.joinToString("") // egal ob UTF-8 oder UTF-16
        fun parts(folder: String) = folder.split('/', '\\').map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }.ifEmpty { throw NasError(NasError.Kind.OTHER, "Bitte den Ordner auf der Synology angeben.") }
        fun open(l: NasLink, cfg: NasConfig): Drive = if (l.base.endsWith("/webapi")) Dsm(l, cfg) else Nas(l, cfg)
        private val PRIVATE = Regex("^(10\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.|100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.|127\\.|169\\.254\\.)[\\d.]+$|^[^.]+$|\\.(local|lan|home|internal|fritz\\.box)$", RegexOption.IGNORE_CASE)
        fun candidates(address: String): List<String> {
            val (scheme, host, port) = Regex("^(https?://)?([a-z0-9.-]+)(?::(\\d{1,5}))?$", RegexOption.IGNORE_CASE).find(address.trim().trimEnd('/'))?.destructured ?: throw NasError(NasError.Kind.OTHER, "Bitte nur Name oder Adresse der NAS eingeben, zum Beispiel 192.168.1.10.")
            return buildList { if (scheme.lowercase() != "http://") add("https://$host:${port.ifEmpty { "5006" }}"); if (scheme.lowercase() != "https://" && PRIVATE.containsMatchIn(host)) add("http://$host:${port.ifEmpty { "5005" }}") }
                .ifEmpty { throw NasError(NasError.Kind.OTHER, "Ausserhalb des Heimnetzes geht es nur verschlüsselt mit https://.") }
        }
        private fun builder() = OkHttpClient.Builder().connectTimeout(Duration.ofSeconds(5)).readTimeout(Duration.ofSeconds(20)).writeTimeout(Duration.ofSeconds(20)).followRedirects(false).proxy(Proxy.NO_PROXY)
        fun print(c: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString("") { "%02x".format(it) }
        fun client(pin: String?): OkHttpClient {
            if (pin == null) return builder().build()
            // Genau dieses eine Zertifikat gilt, sonst keines. Darum darf auch der Name abweichen (die NAS wird per IP angesprochen).
            val tm = object : X509TrustManager { override fun getAcceptedIssuers() = emptyArray<X509Certificate>(); override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = throw CertificateException(); override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { if (print(c[0]) != pin) throw CertificateException("Anderes NAS-Zertifikat") } }
            return builder().sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }.socketFactory, tm).hostnameVerifier { _, s -> (s.peerCertificates.firstOrNull() as? X509Certificate)?.let(::print) == pin }.build()
        }
        /** Liest nur das Zertifikat, ohne Zugangsdaten zu senden. */
        fun certificate(base: String): String? {
            var seen: String? = null; val u = base.toHttpUrl()
            val tm = object : X509TrustManager { override fun getAcceptedIssuers() = emptyArray<X509Certificate>(); override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = throw CertificateException(); override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { seen = print(c[0]); throw CertificateException("nur ansehen") } }
            runCatching { java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(u.host, u.port), 5000); s.soTimeout = 5000; (SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }.socketFactory.createSocket(s, u.host, u.port, true) as SSLSocket).startHandshake() } }
            return seen
        }
        /** Zuerst wie Kira ueber die File Station (Port 5001), sonst ueber WebDAV. */
        fun connect(cfg: NasConfig): Pair<Drive, Got> {
            parts(cfg.folder); var why: NasError? = null; val plain = cfg.address.trim().lowercase().startsWith("http://")
            if (!plain) { val u = candidates(cfg.address).first().toHttpUrl(); val typed = Regex(":\\d+/*$").containsMatchIn(cfg.address.trim()); val base = "https://${u.host}:${if (typed) u.port else 5001}/webapi"
                val d = listOf({ Dsm(NasLink(base, null), cfg) }, { if (PRIVATE.containsMatchIn(u.host)) certificate(base)?.let { Dsm(NasLink(base, it), cfg) } else null }).firstNotNullOfOrNull { try { it()?.takeIf { x -> x.probe() } } catch (_: NasError) { null } }
                if (d != null) try { d.login(); d.checkShare(); return d to d.get(null) } catch (e: NasError) { if (e.kind != NasError.Kind.RIGHTS) throw e; why = e } }
            return try { webdav(cfg) } catch (e: NasError) { throw why ?: e }
        }
        fun webdav(cfg: NasConfig): Pair<Nas, Got> {
            for (base in candidates(cfg.address)) {
                try { return Nas(NasLink(base, null), cfg).let { it to it.get(null) } } catch (e: NasError) { if (e.kind != NasError.Kind.OFFLINE) throw e }
                // Im eigenen Netz: selbst ausgestelltes Zertifikat der NAS beim ersten Mal merken
                if (base.startsWith("https") && PRIVATE.containsMatchIn(base.toHttpUrl().host)) certificate(base)?.let { pin -> try { return Nas(NasLink(base, pin), cfg).let { it to it.get(null) } } catch (e: NasError) { if (e.kind != NasError.Kind.OFFLINE) throw e } }
            }
            throw NasError(NasError.Kind.OFFLINE, "Unter dieser Adresse antwortet keine Synology. Ist das Handy im WLAN zu Hause und stimmt die Adresse?")
        }

        /**
         * Eine Abgleich-Runde: holen, zusammenfuehren, nur bei Unterschieden schreiben, zuruecklesen.
         * [absorb] nimmt den fremden Stand auf und liefert (Kennung lokal, Datei lokal).
         */
        fun round(nas: Drive, startEtag: String?, startDigest: String?, open: (ByteArray) -> Vault, absorb: (Vault?) -> Pair<String, ByteArray>, done: (String?, String?) -> Unit) {
            var etag = startEtag; var remote = startDigest
            repeat(6) {
                val r = nas.get(etag); var other: Vault? = null
                if (r.status == 200) { other = try { open(r.bytes!!) } catch (_: WrongCode) { throw NasError(NasError.Kind.CODE, "Auf der NAS gilt inzwischen ein anderer Code.") } catch (_: Damaged) { throw NasError(NasError.Kind.OTHER, "Die Datei auf der NAS ist beschädigt. Lösche sie dort, dann wird sie neu angelegt.") }; remote = other.digest(); etag = r.etag }
                if (r.status == 404) { remote = null; etag = null }
                val (mine, file) = absorb(other); done(etag, remote)
                if (mine == remote) return
                if (nas.put(file, etag, r.status == 404)) etag = null
            }
            throw NasError(NasError.Kind.OFFLINE, "Ein anderes Gerät schreibt gerade. Der Abgleich folgt gleich.")
        }
    }
}
