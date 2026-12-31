package lokal.passwort

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Callable
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class CoreTest {
    private val code = "Grüner-Apfel-77"
    @Test fun oeffnetDateiVomPc() {
        val b = File("src/test/pc.kdbx").readBytes(); val t = System.nanoTime(); val v = Vault.open(b, Vault.credentials(code)); println("Oeffnen ms ${(System.nanoTime() - t) / 1000000}")
        assertEquals(listOf("Privat", "Geschäftlich"), v.lists.map { it.name })
        val e = v.items.single(); assertEquals("pä\"<&>ss", e.password); assertEquals("z1\nz2", e.notes); assertEquals(listOf("androidapp://ch.firma"), e.extraUrls); assertEquals(v.lists[1].id, e.listId)
        assertThrows(WrongCode::class.java) { Vault.open(b, Vault.credentials("falsch-falsch")) }; assertThrows(Damaged::class.java) { Vault.open(ByteArray(99), Vault.credentials(code)) }
    }
    @Test fun aendernVerschiebenLoeschen() {
        var v = Vault.create(code); v = v.save(Item(listId = v.lists[0].id, title = "A", username = "u", password = "1", url = "a.example")); val id = v.items[0].id!!
        v = v.save(v.items[0].copy(password = "2", listId = v.lists[1].id, extraUrls = listOf("androidapp://x.y"))); v = Vault.open(v.bytes(), Vault.credentials(code))
        assertEquals("2", v.items[0].password); assertEquals(v.lists[1].id, v.items[0].listId); assertEquals(listOf("androidapp://x.y"), v.items[0].extraUrls)
        assertEquals(1, v.destroy(id).items.size); v = v.trash(id); assertTrue(v.items[0].trashed); assertFalse(v.move(id, v.lists[0].id).items[0].trashed); assertEquals(0, v.destroy(id).items.size)
        assertEquals(3, v.addList("Verein").lists.size); assertThrows(IllegalArgumentException::class.java) { v.addList("privat") }
    }
    @Test fun zuordnung() {
        fun ok(e: String, p: String) = Match.web(e, p) > 0
        assertTrue(ok("https://accounts.google.com", "https://mail.google.com")); assertTrue(ok("google.com", "https://www.google.com")); assertFalse(ok("https://google.com", "https://google.com.evil.ch")); assertFalse(ok("https://a.co.uk", "https://b.co.uk")); assertFalse(ok("https://ich.github.io", "https://boese.github.io"))
        assertFalse(ok("https://bank.ch", "http://bank.ch")); assertTrue(ok("http://192.168.1.1", "http://192.168.1.1")); assertFalse(ok("http://192.168.1.1", "http://192.168.1.2")); assertFalse(ok("", "https://a.ch"))
        val i = Item(url = "https://sbb.ch", extraUrls = listOf("androidapp://ch.sbb")); assertEquals(4, Match.score(i, "androidapp://ch.sbb")); assertEquals(0, Match.score(i, "androidapp://ch.sbb.fake")); assertEquals(0, Match.score(Item(url = "https://ch.sbb"), "androidapp://ch.sbb"))
    }
    private fun f(label: String, type: String? = null, ac: String? = null, input: Int = 0, hints: List<String> = emptyList()) = Field(null, hints, listOfNotNull(type?.let { "type" to it }, ac?.let { "autocomplete" to it }).toMap(), input, label, false, null)
    @Test fun felderErkennen() {
        var r = Fields.detect("t", listOf(f("search", "text"), f("email", "email"), f("pw", "password")))!!; assertEquals("email", r.user!!.label); assertEquals(1, r.pass.size)
        r = Fields.detect("t", listOf(f("Benutzername", input = 1), f("x", input = 0x81)))!!; assertEquals("Benutzername", r.user!!.label); assertEquals("x", r.pass[0].label)
        assertNull(Fields.detect("t", listOf(f("search", "text"), f("code", "text", "one-time-code")))); assertTrue(Fields.detect("t", listOf(f("a", "password", "new-password")))!!.isNew); assertNull(Fields.detect("t", listOf(f("Nachricht", input = 1))))
    }
    @Test fun zweiSchloesser() {
        val s = Store(org.robolectric.RuntimeEnvironment.getApplication()); val chip = KeyGenerator.getInstance("AES").run { init(256); generateKey() }
        val kdbx = File("src/test/pc.kdbx").readBytes(); val dk = s.createDataKey(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, chip) }); s.write(dk, kdbx); assertTrue(s.exists)
        val dir = org.robolectric.RuntimeEnvironment.getApplication().noBackupFilesDir; val raw = File(dir, "vault.bin").readBytes(); assertThrows("ohne Fingerabdruck-Schluessel nicht einmal als KDBX lesbar", Damaged::class.java) { Vault.open(raw, Vault.credentials(code)) }
        val k = File(dir, "key.bin").readBytes(); val again = s.dataKey(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, chip, GCMParameterSpec(128, k, 0, 12)) }); assertArrayEquals(kdbx, s.read(again)); s.delete(); assertFalse(s.exists)
    }
    @Test fun abgleichMitEchtemPcClient() {
        val vault = Vault.create(code).let { it.save(Item(listId = it.lists[0].id, title = "Handy", password = "h1")) }; var now = vault.bytes(); val pair = Pairing.create(); val port = java.net.ServerSocket(0).use { it.localPort }
        val backend = object : SyncBackend { override fun current() = now; override val hasVault = true; override fun rev(b: ByteArray?) = b.contentHashCode().toString(); override fun receive(b: ByteArray): Boolean { Vault.open(b, vault.credentials); now = b; return true }; override fun <T> run(c: Callable<T>): T = c.call() }
        SyncServer(pair, backend, port).use {
            val p = ProcessBuilder("node", "test/phone-sync.mjs", "$port", Pairing.pretty(pair), java.util.Base64.getEncoder().encodeToString(code.toByteArray())).directory(File("../../chrome")).redirectErrorStream(true).start(); val out = p.inputStream.bufferedReader().readText(); assertEquals(out, 0, p.waitFor()); println(out)
            val j = JSONObject(out.trim().lines().last()); assertTrue(j.getString("bad").contains("Kopplungscode stimmt nicht")); assertEquals("Handy:h1", j.getJSONArray("phoneTitles").getString(0)); assertFalse(j.getBoolean("needsCode")); assertTrue(j.getString("stale").contains("noch einmal abgleichen"))
        }
        val v = Vault.open(now, vault.credentials); assertEquals("ü&<x>", v.items.single { it.title == "Vom PC" }.password); assertEquals(2, v.items.size)
    }
}
