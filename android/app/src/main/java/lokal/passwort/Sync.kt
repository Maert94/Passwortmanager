package lokal.passwort

import org.json.JSONObject
import java.io.InputStream
import java.net.*
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Callable
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val SYNC_PORT = 47615

object Pairing {
    private const val ABC = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    fun create() = SecureRandom().let { r -> String(CharArray(16) { ABC[r.nextInt(32)] }) }
    fun pretty(c: String) = c.chunked(4).joinToString("-")
    fun address(): String? = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
        .sortedByDescending { it.name.startsWith("wlan") }.flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
}

interface SyncBackend { fun current(): ByteArray?; val hasVault: Boolean; fun rev(b: ByteArray?): String; fun receive(b: ByteArray): Boolean; fun <T> run(c: Callable<T>): T }

/** Laeuft nur, solange der Abgleich-Bildschirm offen ist. Gegenstueck: sync.js in der PC-App. */
class SyncServer(pairing: String, private val backend: SyncBackend, port: Int = SYNC_PORT, private val onEvent: (String) -> Unit = {}) : AutoCloseable {
    private val c2s = key(pairing, "c2s"); private val s2c = key(pairing, "s2c")
    private var sid = ""
    private var ctr = 0L
    private val socket = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) }
    private val thread = Thread { while (!socket.isClosed) { val s = try { socket.accept() } catch (_: SocketException) { break }; try { s.use(::serve) } catch (_: Exception) {} } }.apply { isDaemon = true; start() }
    override fun close() = socket.close()

    private fun key(p: String, dir: String) = SecretKeySpec(Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(p.toByteArray(), "HmacSHA256")); doFinal("lpm-sync-v1|$dir".toByteArray()) }, "AES")
    private fun line(i: InputStream): String { val b = StringBuilder(); while (true) { val c = i.read(); if (c < 0 || c == 10) break; if (c != 13) b.append(c.toChar()); require(b.length < 8192) }; return b.toString() }

    private fun serve(s: Socket) {
        s.soTimeout = 15000
        val i = s.getInputStream().buffered(); val first = line(i); var len = -1
        while (true) { val l = line(i); if (l.isEmpty()) break; if (l.startsWith("content-length:", true)) len = l.substringAfter(':').trim().toInt() }
        fun answer(code: Int, body: ByteArray = ByteArray(0)) { s.getOutputStream().run { write("HTTP/1.1 $code X\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush() } }
        if (!first.startsWith("POST /sync ")) return answer(404)
        if (len !in 28..MAX) return answer(413)
        val raw = ByteArray(len); java.io.DataInputStream(i).readFully(raw)
        val m = try { JSONObject(String(Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, c2s, GCMParameterSpec(128, raw, 0, 12)); doFinal(raw, 12, len - 12) })) } catch (_: AEADBadTagException) { return answer(403) }
        val r = JSONObject().put("nonce", m.getString("nonce"))
        try { backend.run(Callable { handle(m, r) }) } catch (e: Exception) { r.put("error", "FEHLER").put("message", (e.cause ?: e).message ?: "Unbekannter Fehler auf dem Handy.") }
        answer(200, Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, s2c); iv + doFinal(r.toString().toByteArray()) })
    }
    private fun handle(m: JSONObject, r: JSONObject) {
        val op = m.getString("op")
        // Aufgezeichnete Nachrichten lassen sich nicht erneut abspielen: Sitzung und Zaehler muessen stimmen.
        if (op == "hello") { ctr = m.getLong("ctr"); sid = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }); r.put("sid", sid).put("hasVault", backend.hasVault).put("rev", backend.rev(backend.current())); return }
        require(m.optString("sid") == sid && m.getLong("ctr") > ctr) { "Veraltete Anfrage. Bitte noch einmal abgleichen." }
        ctr = m.getLong("ctr")
        val now = backend.current()
        check(now != null || !backend.hasVault) { "Der Tresor auf dem Handy ist gesperrt. Bitte dort entsperren." }
        when (op) {
            "get" -> { now?.let { r.put("vault", Base64.getEncoder().encodeToString(it)) }; r.put("rev", backend.rev(now)) }
            "put" -> {
                check(m.optString("baseRev") == backend.rev(now)) { "Auf dem Handy wurde gerade etwas geändert. Bitte noch einmal abgleichen." }
                val ok = backend.receive(Base64.getDecoder().decode(m.getString("vault")))
                r.put("ok", true).put("needsCode", !ok && now != null)
                onEvent(if (ok) "Fertig. Handy und PC sind auf demselben Stand." else "Tresor empfangen.")
            }
            else -> error("Unbekannte Anfrage.")
        }
    }
    private companion object { const val MAX = 32 * 1024 * 1024 }
}
