package lokal.passwort

import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Gegen einen Nachbau der Synology-Schnittstelle (fake-dsm.py). */
class FakeDsm : AutoCloseable {
    val port = java.net.ServerSocket(0).use { it.localPort }; val dir: File = java.nio.file.Files.createTempDirectory("dsm").toFile(); private var p: Process
    val log get() = File(dir, ".log").takeIf { it.exists() }?.readLines().orEmpty()
    private val keys = java.nio.file.Files.createTempDirectory("dsmkeys").toFile()
    private fun start(): Process {
        ProcessBuilder("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", "$keys/k.pem", "-out", "$keys/c.pem", "-days", "30", "-subj", "/CN=synology").redirectErrorStream(true).start().apply { inputStream.readBytes() }.waitFor()
        return ProcessBuilder("python3", "src/test/fake-dsm.py", "$port", "$keys/c.pem", "$keys/k.pem", dir.path).inheritIO().start().also { p -> repeat(100) { if (runCatching { java.net.Socket("127.0.0.1", port).close() }.isSuccess) return p; Thread.sleep(50) } } }
    init { File(dir, "passwoerter").mkdirs(); File(dir, "home").mkdirs(); File(dir, "fotos").mkdirs(); p = start() }
    fun newCert() { p.destroy(); p.waitFor(); p = start() }
    fun stop() { p.destroy(); p.waitFor() }
    override fun close() { stop(); dir.deleteRecursively(); keys.deleteRecursively() }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class DsmTest {
    private val code = "Grüner-Apfel-77"; private val s = FakeDsm(); private val cfg = NasConfig("127.0.0.1:${s.port}", "passwoerter", "tresor", "nas-Geheim1")
    @After fun aus() = s.close()
    private fun fail(c: NasConfig) = assertThrows(NasError::class.java) { Nas.connect(c) }

    @Test fun verbindenUndAbgleichen() {
        val (d, first) = Nas.connect(cfg); assertTrue(d is Dsm); assertNotNull("eigenes Zertifikat gemerkt", d.link.pin); assertEquals(404, first.status)
        class Dev(val n: Drive, var v: Vault) { var e: String? = null; var g: String? = null; fun sync() = Nas.round(n, e, g, { Vault.open(it, v.credentials) }, { o -> if (o != null) v = v.merge(o); v.digest() to v.bytes() }) { x, y -> e = x; g = y } }
        val a = Dev(d, Vault.create(code)); a.sync(); val f = File(s.dir, "passwoerter/Passwoerter.kdbx"); val b = Dev(Nas.open(d.link, cfg), Vault.open(f.readBytes(), Vault.credentials(code)))
        assertFalse("nie ueberschreiben, was inzwischen da ist", d.put(ByteArray(3), null, true)); assertFalse(d.put(ByteArray(3), "alt", false))
        a.v = a.v.save(Item(title = "A", password = "1")); b.v = b.v.save(Item(title = "B", password = "2")); listOf(a, b).map { x -> Thread { x.sync() }.apply { start() } }.forEach { it.join() }; repeat(2) { a.sync(); b.sync() }
        assertEquals(listOf("A", "B"), a.v.items.map { it.title }); assertEquals(a.v.digest(), b.v.digest()); val n = s.log.count { "upload" in it }; a.sync(); assertEquals("Ruhe nach dem Abgleich", n, s.log.count { "upload" in it }); assertEquals("eine Anmeldung pro Geraet", 2, s.log.count { "login" in it })
        File(s.dir, ".ablauf").writeText(""); a.sync(); assertEquals("abgelaufene Anmeldung erneuert", 3, s.log.count { "login" in it })
        a.v = a.v.save(Item(title = "C")); File(s.dir, ".voll").writeText(""); assertTrue(assertThrows(NasError::class.java) { a.sync() }.message!!.contains("kein Platz"))
    }
    @Test fun zahlencodeDatei() {
        val d = Nas.connect(cfg).first; assertNull(d.pinFile()); val f = File(s.dir, "passwoerter/ZAHLENCODE.txt.txt"); f.writeText("2468\r\n"); val p = d.pinFile()!!; assertEquals("2468", p.code); assertThrows(IllegalArgumentException::class.java) { d.delete("Passwoerter.kdbx") }; d.delete(p.name); assertFalse(f.exists())
    }
    @Test fun falscheEingaben() {
        assertEquals(NasError.Kind.AUTH, fail(cfg.copy(password = "falsch")).kind); assertTrue(fail(cfg.copy(user = "zwei", password = "x")).message!!.contains("zwei Schritten")); assertTrue(fail(cfg.copy(user = "ohne", password = "x")).message!!.contains("File Station"))
        val m = fail(cfg.copy(folder = "tippfehler")).message!!; assertTrue(m, m.contains("Möglich sind: home, passwoerter.")); assertTrue(fail(cfg.copy(folder = "fotos")).message!!.contains("nicht schreiben")); fail(cfg.copy(folder = " / ")); fail(cfg.copy(address = "das ist keine")); assertFalse(File(s.dir, "tippfehler").exists())
        val (d, r) = Nas.connect(cfg.copy(folder = "/home/Drive\\Passwoerter/")); assertEquals(404, r.status); assertTrue(d.put(ByteArray(9), null, true)); assertTrue(File(s.dir, "home/Drive/Passwoerter/Passwoerter.kdbx").exists())
        assertTrue(Dsm.answers("127.0.0.1", s.port, 500)); s.newCert(); assertTrue(assertThrows(NasError::class.java) { d.get(null) }.message!!.contains("Zertifikat")); s.stop(); assertEquals(NasError.Kind.OFFLINE, assertThrows(NasError::class.java) { d.get(null) }.kind)
    }
}
