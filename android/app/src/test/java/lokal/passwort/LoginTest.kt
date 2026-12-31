package lokal.passwort

import android.content.Context
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class LoginTest {
    private val long = Vault.recoveryCode(); private val c = RuntimeEnvironment.getApplication()
    private val prefs = c.getSharedPreferences("logintest", Context.MODE_PRIVATE); private val dk = KeyGenerator.getInstance("AES").run { init(256); generateKey() }
    private lateinit var store: Store
    @Before fun neu() { prefs.edit().clear().commit(); store = Store(c); store.delete(); store.writeCode(dk, long); store.write(dk, Vault.create(long).withPin("2580").bytes()) }

    @Test fun vierZahlenUndSperre() {
        val l = Login(store, prefs) { null }; assertNotNull(l.withPin(dk, "2580"))
        assertThrows(WrongPin::class.java) { l.withPin(dk, "1111") }; assertTrue(assertThrows(WrongPin::class.java) { l.withPin(dk, "2581") }.message!!.contains("Noch 3 Versuche")); l.withPin(dk, "2580"); assertEquals(0, prefs.getInt(Login.FAILS, 0))
        repeat(4) { assertThrows(WrongPin::class.java) { l.withPin(dk, "0000") } }; assertThrows(PinBlocked::class.java) { l.withPin(dk, "0000") }
        assertThrows("gesperrt, auch der richtige hilft nicht mehr", PinBlocked::class.java) { Login(store, prefs) { null }.withPin(dk, "2580") }
        assertThrows(WrongCode::class.java) { l.withLongCode(dk, "falsch-falsch") }; l.withLongCode(dk, Vault.typed(long.lowercase().replace("-", " "))); l.withPin(dk, "2580")
    }
    @Test fun neuUeberDieSynology() {
        val remote = { v: Vault -> v.withPin("7391") }; val l = Login(store, prefs, remote); repeat(9) { prefs.edit().putInt(Login.FAILS, 5).commit() }
        assertNotNull(l.withPin(dk, "7391")); assertNotNull(Login(store, prefs) { null }.withPin(dk, "7391")); assertThrows(WrongPin::class.java) { Login(store, prefs) { null }.withPin(dk, "2580") }
    }
    @Test fun updateVon11() {
        store.delete(); store.write(dk, Vault.create("Grüner-Apfel-77").bytes()); val l = Login(store, prefs) { null }
        assertThrows(NeedsLongCode::class.java) { l.withPin(dk, "2580") }; assertNull(l.withLongCode(dk, Vault.typed("Grüner-Apfel-77")).pin); assertThrows("ohne Zahlencode nie offen", NeedsLongCode::class.java) { l.withPin(dk, "2580") }
    }
    @Test fun codes() {
        assertNull(Pin.problem("2580")); for (x in listOf("123", "12345", "abcd", "1234", "7777", "4321")) assertNotNull(x, Pin.problem(x)); assertTrue(Regex("([A-HJ-NP-Z2-9]{4}-){4}[A-HJ-NP-Z2-9]{4}").matches(long)); assertEquals("Vier zufällige Wörter hier", Vault.typed("Vier zufällige Wörter hier")); assertEquals("20 Zeichen, nicht umformen, weil I und O drin sind", "IIIIOOOOIIIIOOOOIIII", Vault.typed("IIIIOOOOIIIIOOOOIIII"))
    }
    @Test fun googleImport() {
        val csv = "\uFEFFname,url,username,password,note\r\nShop,https://shop.example/,ich,\"a,\"\"b\",\"z1\nz2\"\r\n,android://abc==@ch.bank.app/,kunde,p2,\r\nleer,https://x.example,,,\r\n"
        val l = Csv.logins(csv); assertEquals(2, l.size); assertEquals("a,\"b", l[0].password); assertEquals("z1\nz2", l[0].notes); assertEquals("androidapp://ch.bank.app", l[1].url); assertThrows(IllegalArgumentException::class.java) { Csv.logins("a,b\n1,2") }
        val many = "name,url,username,password\n" + (1..600).joinToString("\n") { "n$it,https://s$it.example,u,p$it" }; val v0 = Vault.create(long); val t = System.nanoTime(); var v = v0.addAll(v0.lists[0].id, Csv.logins(many)); assertEquals(600, v.items.size); assertEquals(600, v.addAll(v.lists[1].id, Csv.logins(many)).items.size)
        val half = v.items.take(300).map { it.id!! }.toSet(); v = v.moveAll(half, v.lists[1].id); assertEquals(300, v.items.count { it.listId == v.lists[1].id }); println("600 importieren, 300 verschieben ms ${(System.nanoTime() - t) / 1000000}")
        v = v.trashAll(half); assertEquals(300, v.items.count { it.trashed }); v = Vault.open(v.bytes(), Vault.credentials(long)); assertEquals(600, v.items.size)
    }
    @Test fun zahlencodeDateiAufDerNas() {
        assumeTrue(File("/tmp/dav/run/pid").exists()); val dir = File("/tmp/dav/files/handy"); dir.mkdirs(); Nas.PIN_FILES.forEach { File(dir, it).delete() }; val n = Nas.connect(NasConfig("127.0.0.1", "handy", "tresor", "nas-Geheim1")).first
        assertNull(n.pinFile()); val f = File(dir, "Zahlencode.txt"); f.writeBytes("\uFEFF2468\r\n".toByteArray()); assertEquals("2468", n.pinFile()!!.code); f.writeBytes("\uFEFF1357".toByteArray(Charsets.UTF_16LE)); assertEquals("1357", n.pinFile()!!.code)
        f.writeText("mein code ist 1357"); assertNotNull(Pin.problem(n.pinFile()!!.code)); n.delete("Zahlencode.txt"); assertFalse(f.exists()); assertThrows(IllegalArgumentException::class.java) { n.delete("Passwoerter.kdbx") }
    }
    @Test fun updateVonGithub() {
        val apk = ByteArray(5000) { it.toByte() }; val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }; var json = ""; val auth = mutableListOf<String?>(); var paths = ""
        val s = java.net.ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1")); var need: String? = null
        Thread { runCatching { while (true) s.accept().use { k -> val r = k.getInputStream().bufferedReader(); val first = r.readLine(); val h = generateSequence { r.readLine() }.takeWhile { it.isNotEmpty() }.toList(); val a = h.firstOrNull { it.startsWith("Authorization", true) }?.substringAfter(": "); auth += a; paths += first + "\n"
            val body = if (need != null && a != need) null else if ("version.json" in first) json.toByteArray() else if (".apk" in first) apk else null; k.getOutputStream().run { write("HTTP/1.1 ${if (body == null) 404 else 200} x\r\nContent-Length: ${body?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray()); body?.let(::write); flush() } } } }.apply { isDaemon = true }.start()
        fun j(code: Int, size: Int = 5000, sum: String = sha, file: String = "Passwoerter.apk") = """{"code":$code,"name":"9.9","text":["Neu"],"handy":{"file":"$file","size":$size,"sha256":"$sum"}}"""
        val u = Update(c, prefs, "http://127.0.0.1:${s.localPort}"); assertEquals("Maert94/Passwortmanager", u.repo)
        json = j(Update.CODE); assertNull(u.check()); json = j(99); val f = u.check()!!; assertEquals("9.9", f.name); assertEquals(listOf("Neu"), f.news); assertTrue("GET /repos/Maert94/Passwortmanager/contents/version.json?ref=apk" in paths); assertTrue(auth.all { it == null })
        assertTrue(assertThrows(java.io.IOException::class.java) { u.load(f) {} }.message!!.contains("keine App")) // Pruefsumme stimmt, Inhalt nicht
        assertTrue(assertThrows(java.io.IOException::class.java) { u.load(f.copy(sha256 = "00")) {} }.message!!.contains("vollständig")); assertTrue(assertThrows(java.io.IOException::class.java) { u.load(f.copy(size = 9000)) {} }.message!!.contains("vollständig")); assertEquals(0, File(c.cacheDir, "update").list()!!.size)
        json = j(99, file = "../x.apk"); assertThrows(java.io.IOException::class.java) { u.check() }; json = j(99); need = "Bearer abc"; assertTrue(assertThrows(java.io.IOException::class.java) { u.check() }.message!!.contains("Schlüssel")); u.key = " abc "; assertNotNull(u.check())
        u.repo = "https://github.com/Wer/Was.git"; assertEquals("Wer/Was", u.repo); assertThrows(IllegalArgumentException::class.java) { u.repo = "quatsch" }; s.close()
    }
}
