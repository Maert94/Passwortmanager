package lokal.passwort

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Braucht den Testserver: bash chrome/test/webdav-server.sh 5005 5006 */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class NasTest {
    private val code = "Grüner-Apfel-77"; private val c = Vault.credentials(code)
    private fun re(v: Vault) = Vault.open(v.bytes(), c)
    private fun Vault.t() = items.filter { !it.trashed }.map { "${it.title}:${it.password}" }.sorted()
    private fun Vault.i(t: String) = items.single { it.title == t }

    @Test fun zusammenfuehren() {
        var a = Vault.create(code); val (p, g) = a.lists.map { it.id }; for (n in listOf("X", "Y", "Z", "W")) a = a.save(Item(listId = p, title = n, password = "1")); a = re(a.addList("Verein")); val l = a.lists.last().id; var b = re(a); assertEquals(a.digest(), b.digest()); Thread.sleep(1100)
        a = a.save(a.i("X").copy(password = "A")).destroyNow(a.i("W").id!!); b = b.save(b.i("Y").copy(password = "B")).move(b.i("Z").id!!, g).save(Item(listId = l, title = "Neu", password = "n")).withNas(NasConfig("h", "f", "u", "p"))
        a = re(a); b = re(b); val m = re(a.merge(b)); val n = re(b.merge(a))
        for (v in listOf(m, n)) { assertEquals(listOf("Neu:n", "X:A", "Y:B", "Z:1"), v.t()); assertEquals(g, v.i("Z").listId); assertEquals("h", v.nas!!.address) }
        assertEquals(m.digest(), n.digest()); assertEquals(m.digest(), m.merge(n).digest())
        val other = Vault.create(code).let { it.save(Item(listId = it.lists[0].id, title = "Fremd", password = "f")) }; assertEquals(m.t() + "Fremd:f", (m.merge(other).t() - "Fremd:f") + "Fremd:f"); assertTrue("Fremd:f" in m.merge(other).t())
    }
    private fun Vault.destroyNow(id: java.util.UUID) = trash(id).destroy(id)

    @Test fun adressen() {
        assertEquals(listOf("https://192.168.1.10:5006", "http://192.168.1.10:5005"), Nas.candidates("192.168.1.10")); assertEquals(listOf("https://ich.synology.me:5006"), Nas.candidates("ich.synology.me")); assertThrows(NasError::class.java) { Nas.candidates("http://ich.synology.me") }
    }
    @Test fun echterServerMitEigenemZertifikat() {
        val dir = File("/tmp/dav/files/handy"); assumeTrue(File("/tmp/dav/run/pid").exists()); dir.mkdirs(); dir.setWritable(true, false); File(dir, "Passwoerter.kdbx").delete()
        val cfg = NasConfig("127.0.0.1", "handy", "tresor", "nas-Geheim1"); val (nas, first) = Nas.connect(cfg); assertEquals(404, first.status); assertTrue(nas.link.base.startsWith("https://")); assertNotNull(nas.link.pin)
        assertThrows(NasError::class.java) { Nas(nas.link.copy(pin = "00"), cfg).get(null) }
        assertEquals(NasError.Kind.AUTH, assertThrows(NasError::class.java) { Nas.connect(cfg.copy(password = "x")) }.kind); assertThrows(NasError::class.java) { Nas(nas.link, cfg.copy(folder = "nix")).put(ByteArray(1), null, true) }
        class Dev(var v: Vault) { var e: String? = null; var d: String? = null; fun sync() = Nas.round(nas, e, d, { Vault.open(it, v.credentials) }, { o -> if (o != null) v = re(v.merge(o)); v.digest() to v.bytes() }) { x, y -> e = x; d = y } }
        val a = Dev(re(Vault.create(code))); a.sync(); val b = Dev(Vault.open(File(dir, "Passwoerter.kdbx").readBytes(), c)); b.sync()
        a.v = re(a.v.save(Item(listId = a.v.lists[0].id, title = "A", password = "1"))); b.v = re(b.v.save(Item(listId = b.v.lists[0].id, title = "B", password = "2"))); val ts = listOf(a, b).map { x -> Thread { x.sync() }.apply { start() } }; ts.forEach { it.join() }; a.sync(); b.sync(); a.sync()
        assertEquals(listOf("A:1", "B:2"), a.v.t()); assertEquals(a.v.t(), b.v.t())
        // echter PC-Kern liest, aendert und fuehrt zusammen
        val js = """import {Vault,credentialsFor} from './src/vault.js';import fs from 'node:fs';const f=process.argv[1],c=await credentialsFor(Buffer.from('${java.util.Base64.getEncoder().encodeToString(code.toByteArray())}','base64').toString());const v=await Vault.open(fs.readFileSync(f),c);const w=await Vault.open(fs.readFileSync(f),c);if(v.digest()!==w.digest())throw 1;v.saveEntry({listId:v.model().lists[1].id,title:'PC',password:'3'});v.setNas({address:'x',folder:'y',user:'u',password:'p'});w.merge(await Vault.open(await v.save(),c));fs.writeFileSync(f,await w.save())"""
        val p = ProcessBuilder("node", "--input-type=module", "-e", js, File(dir, "Passwoerter.kdbx").path).directory(File("../../chrome")).redirectErrorStream(true).start(); val out = p.inputStream.bufferedReader().readText(); assertEquals(out, 0, p.waitFor())
        a.sync(); assertEquals(listOf("A:1", "B:2", "PC:3"), a.v.t()); assertEquals("x", a.v.nas!!.address); val before = File(dir, "Passwoerter.kdbx").lastModified(); a.sync(); b.sync(); assertEquals("Ruhe nach dem Abgleich", before, File(dir, "Passwoerter.kdbx").lastModified())
    }
}
