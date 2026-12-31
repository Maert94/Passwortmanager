package lokal.passwort

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Alle Zugaenge hier sind erfunden. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class TextListTest {
    private val r = "------------------------------------------"; private fun h(t: String) = "$r\n$t\n$r\n"
    private fun Item.s() = listOf(title, username, password, url).joinToString("|")
    private val liste = "Meine Zugänge\n\n" + h("Hosting AG") + "Domain:\t\t\tbeispiel.ch\nLogin:\t\t\t12345\nPasswort:\t\tGeheim:1!\n\n" +
        h("beispiel.ch") + "MariaDB\nPasswort:\t\tGeheim2\nPort:\t\t\t3306\n\nWordpress\nKonto:\t\t\troot\nPasswort:\t\tGeheim3\n\n" +
        h("Netz Muster") + "Gerätename:\tKiste\nIP:\t\t192.0.2.7\nQuickConnect ID:\tmuster7\n\nAdmin-Konto:\tchef\nPasswort:\tAä ö#4\nRouterpasswort:\tR-5\n\nBenutzer-Konto Anna:\tanna\nPasswort:\tP6\nhttps://portal.example:8443/a?b=c:d\n\n" +
        h("Mail") + "privat\nLogin:\tich@mail.example\nPasswort:\tM7\n\nLogin:\tbuero@mail.example\nPasswort:\tM8\nLogin:\tdritt@mail.example\nPasswort:\tM9\n\n" +
        h("...") + "Login:\t\t...\nPasswort:\t...\n\n" + h("Vorlage") + "Domain:\t...\nLogin:\t…\nPasswort:\t\n\n" + h("Nur Notiz") + "Kundennummer: 77\nAnruf vor 10 Uhr\n"

    @Test fun ganzeListe() {
        val l = TextList.logins(liste); println(l.joinToString("\n") { it.s() + "|" + it.notes.replace("\n", "/") })
        assertEquals(listOf("Hosting AG|12345|Geheim:1!|beispiel.ch", "beispiel.ch – MariaDB||Geheim2|beispiel.ch", "beispiel.ch – Wordpress|root|Geheim3|beispiel.ch", "Netz Muster – Admin|chef|Aä ö#4|http://192.0.2.7", "Netz Muster – Admin Routerpasswort||R-5|http://192.0.2.7", "Netz Muster – Anna|anna|P6|https://portal.example:8443/a?b=c:d",
            "Mail – privat|ich@mail.example|M7|", "Mail|buero@mail.example|M8|", "Mail|dritt@mail.example|M9|", "Nur Notiz|||"), l.filter { it.title != "Ohne Titel" }.map { it.s() })
        assertTrue(l.any { it.notes == "Meine Zugänge" }); assertEquals("Port: 3306", l.first { "MariaDB" in it.title }.notes); assertTrue(l.first { it.username == "chef" }.notes.contains("QuickConnect ID: muster7")); assertEquals("Kundennummer: 77\nAnruf vor 10 Uhr", l.last().notes)
        assertTrue("fuellt auf der Seite aus", Match.score(l.first { it.username == "root" }, "https://www.beispiel.ch/wp-login.php") > 0)
    }
    @Test fun nichtsGehtVerloren() { // jedes echte Wort hinter einem Feld taucht irgendwo wieder auf
        val all = TextList.logins(liste).joinToString("\n") { listOf(it.title, it.username, it.password, it.url, it.extraUrls, it.notes).joinToString("\n") }
        liste.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("---") }.map { if ("\t" in it) it.substringAfterLast("\t") else it }.filter { x -> x.any { it != '.' && it != '…' } && !x.endsWith(":") && x != "Vorlage" }.forEach { assertTrue("fehlt: $it", it in all) }
    }
    @Test fun zeichensaetzeUndSonderfaelle() {
        val t = h("Bäcker") + "Login:\tmax\nPasswort:\tÄß€1\n"; for (b in listOf(t.toByteArray(), "\uFEFF$t".toByteArray(), byteArrayOf(-1, -2) + t.toByteArray(Charsets.UTF_16LE), t.replace("\n", "\r\n").toByteArray(java.nio.charset.Charset.forName("windows-1252")))) assertEquals("Bäcker|max|Äß€1|", TextList.logins(TextList.decode(b)).single().s())
        assertEquals("X|a|b|", TextList.logins(h("X") + "Passwort: b\nLogin: a").single().s()); assertEquals("X|a|b c|", TextList.logins(h("X") + "Login:\n\ta\nPasswort:\n\tb c").single().s())
        assertEquals(listOf("X||1|", "X – weiteres Passwort||2|"), TextList.logins(h("X") + "Passwort: 1\nPasswort: 2").map { it.s() }); assertEquals("X – WLAN|u|3|", TextList.logins(h("X") + "WLAN\n\nLogin: u\nPasswort: 3").single().s()); assertEquals("X|u||", TextList.logins(h("X") + "Login: u\nPasswort: ...").single().s())
        assertEquals("X – WLAN-Kennwort||4|", TextList.logins(h("X") + "WLAN-Kennwort: 4").single().s()); assertEquals("shop.example|u|5|shop.example", TextList.logins("shop.example\nLogin: u\nPasswort: 5").single().s())
        for (x in listOf("", "nur\n\n\n", h("...") + "Login: ...", r)) if (x != "nur\n\n\n") assertThrows(x, IllegalArgumentException::class.java) { TextList.logins(x) }
    }
    @Test fun uebernehmen() {
        var v = Vault.create("Grüner-Apfel-77"); val l = TextList.logins(h("A") + "Passwort: gleich\n" + h("B") + "Passwort: gleich"); v = v.addAll(v.lists[0].id, l, true); assertEquals("gleiches Passwort, anderer Titel: beide", 2, v.items.size); assertEquals(2, v.addAll(v.lists[0].id, l, true).items.size)
    }
}
