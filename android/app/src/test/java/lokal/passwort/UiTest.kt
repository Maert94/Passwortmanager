package lokal.passwort

import android.graphics.Bitmap
import android.service.autofill.FillResponse
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "de-w400dp-h840dp-xhdpi") @GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiTest {
    @get:Rule val r = createAndroidComposeRule<MainActivity>()
    private fun shot(n: String) { System.getenv("SHOTS")?.let { d -> r.waitForIdle(); r.runOnUiThread { val w = r.activity.window.decorView; val b = Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888); w.draw(android.graphics.Canvas(b)); File(d, "$n.png").outputStream().use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) } } } }
    private fun shot2(n: String) { System.getenv("SHOTS")?.let { d -> val w = r.activity.window.decorView; val b = Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888); w.draw(android.graphics.Canvas(b)); File(d, "$n.png").outputStream().use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) } } }
    private fun zurueck() { r.waitForIdle(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); r.runOnUiThread { r.activity.onBackPressedDispatcher.onBackPressed() }; r.waitForIdle() }
    private fun login() { Session.prefs.edit().clear().commit(); var v = Vault.create("Grüner-Apfel-77").withPin("2580"); val (p, g) = v.lists; v = v.save(Item(listId = p.id, title = "Galaxus", username = "maxi@example.ch", password = "geheim-1", url = "https://galaxus.example")).save(Item(listId = g.id, title = "Büro-Portal", username = "m.muster", password = "geheim-2", url = "https://portal.example")); r.runOnUiThread { val k = KeyGenerator.getInstance("AES").run { init(256); generateKey() }; Session.store.writeCode(k, "Grüner-Apfel-77"); Session.store.write(k, v.bytes()); Session.open(v, k) }; r.waitForIdle() }
    @After fun zu() { repeat(2) { val f = Session.io.submit {}; while (!f.isDone) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) } }; r.runOnUiThread { Session.lock() } }

    @Test fun startSeite() {
        r.onNodeWithText("Installiert ist Version ${Update.NAME}.").assertExists(); r.onNodeWithText("Nach Update suchen").assertExists(); shot("a-start"); assertTrue(r.activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(r.activity.getSystemService(android.hardware.biometrics.BiometricManager::class.java)).apply { setCanAuthenticate(true); setAuthenticatorType(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG) }
        r.onNodeWithText("Neuen Tresor anlegen").performClick(); r.onNodeWithText("4 Zahlen").performTextInput("2580"); r.onNodeWithText("Wiederholen").performTextInput("2581"); shot("a-neu"); r.onNodeWithText("Weiter").performClick(); r.onNodeWithText("Die beiden Zahlencodes sind verschieden.").assertExists()
        r.onNodeWithText("Wiederholen").performTextReplacement("2580"); r.onNodeWithText("Weiter").performClick(); shot("a-notieren"); r.onNodeWithText("Tresor anlegen").assertIsNotEnabled(); r.onNodeWithText("Ich habe den Code notiert.").performClick(); r.onNodeWithText("Tresor anlegen").assertIsEnabled()
    }
    @Test fun zurueckTasteUndPopups() {
        login(); r.onNodeWithText("Suchen").performTextInput("gala"); r.onNodeWithText("Büro-Portal").assertDoesNotExist(); zurueck(); r.onNodeWithText("Büro-Portal").assertExists(); r.onNodeWithText("Geschäftlich").performClick(); zurueck(); r.onNodeWithText("Galaxus").assertExists(); assertFalse(r.activity.isFinishing)
        assertEquals(Update.NAME, News.all[0].first); assertEquals(emptyList<Any>(), News.unseen(null, false)); assertEquals(1, News.unseen(null, true).size); assertEquals(emptyList<Any>(), News.unseen(Update.NAME, true)); assertEquals(News.all.map { it.first }.takeWhile { it != "1.2.0" }, News.unseen("1.2.0", true).map { it.first })
        r.runOnUiThread { Updates.javaClass.getDeclaredMethod("setFound", Update.Found::class.java).apply { isAccessible = true }.invoke(Updates, Update.Found(99, "9.9", listOf("Etwas Neues"), "x.apk", 24_000_000, "00")) }; r.waitForIdle(); r.onNodeWithText("Laden und installieren (24 MB)").assertExists(); shot("a-popup"); r.onNodeWithText("Später").performClick(); r.onNodeWithText("Neue Version").assertDoesNotExist(); assertEquals(99, Session.prefs.getInt("upd.asked", 0)); r.runOnUiThread { Updates.reset() }
    }
    @Test fun abgelehntesPasswortNurEinmal() {
        FakeDsm().use { d -> login(); r.runOnUiThread { Session.change { it.withNas(NasConfig("127.0.0.1:${d.port}", "passwoerter", "tresor", "falsch")) } }
            fun warte(x: () -> Boolean) { val t = System.currentTimeMillis(); while (!x()) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20); assertTrue("Zeit abgelaufen: ${Session.nas?.text}", System.currentTimeMillis() - t < 10000) } }
            warte { Session.nas?.ok == false }; repeat(3) { r.runOnUiThread { Session.syncNas() }; Thread.sleep(200); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }; assertEquals("sonst sperrt die Synology das Handy", 1, d.log.count { "login" in it }); r.onNodeWithText("Synology").performClick(); r.onNodeWithText("Trennen und neu verbinden").performScrollTo().assertExists()
            r.runOnUiThread { Session.disconnectNas() }; warte { Session.vault?.nas == null } }
    }
    @Test fun textlisteVorschau() {
        login(); var fertig = ""; val l = TextList.logins((1..60).joinToString("\n") { "--------\nFirma $it\n--------\nDomain:\tf$it.example\nLogin:\tkonto$it\nPasswort:\tgeheim$it\nPort:\t$it" }); r.runOnUiThread { r.activity.setContent { Look { androidx.compose.material3.Surface { TextPreview(Session.vault!!, l, {}) { fertig = it } } } } }; r.waitForIdle()
        r.onNodeWithText("60 Einträge gefunden").assertExists(); r.onNodeWithText("geheim1").assertDoesNotExist(); r.onNodeWithText("Firma 2").performClick(); r.onNodeWithText("59 übernehmen").assertExists(); r.onAllNodesWithText("Geschäftlich").onFirst().performClick(); r.onAllNodesWithText("Geschäftlich ▾").onFirst().performClick(); r.onAllNodesWithText("Privat").onLast().performClick(); shot("a-vorschau"); r.onNodeWithText("Passwörter anzeigen").performClick(); r.onNodeWithText("geheim1").assertExists()
        r.onNodeWithText("59 übernehmen").performClick(); assertEquals("59 Einträge übernommen.", fertig); assertEquals(61, Session.vault!!.items.size); assertTrue(Session.vault!!.items.none { it.title == "Firma 2" })
    }
    @Test fun ordnerWechseln() {
        FakeDsm().use { d -> login(); fun f(p: String): File { return File(d.dir, p) }; val c = Vault.credentials("Grüner-Apfel-77"); File(d.dir, "passwoerter/Alt/#recycle").mkdirs()
            fun <T> neben(x: () -> T): Result<T> { var e: Result<T>? = null; Thread { e = runCatching(x) }.start(); val t = System.currentTimeMillis(); while (e == null) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10); assertTrue("Zeit abgelaufen", System.currentTimeMillis() - t < 15000) }; return e!! }
            fun warte(x: () -> Boolean) { val t = System.currentTimeMillis(); while (!x()) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20); assertTrue("Zeit abgelaufen: ${Session.nas?.text}", System.currentTimeMillis() - t < 10000) } }
            fun text(x: Result<*>) = x.exceptionOrNull()!!.let { it.cause ?: it }.message!!
            assertNull(neben { Session.connectNas(NasConfig("127.0.0.1:${d.port}", "passwoerter", "tresor", "nas-Geheim1")) }.getOrThrow()); warte { Session.nas?.ok == true && f("passwoerter/Passwoerter.kdbx").exists() }
            assertEquals(listOf("home", "passwoerter"), neben { Session.nasFolders("") }.getOrThrow()); assertEquals(listOf("Alt"), neben { Session.nasFolders("passwoerter") }.getOrThrow()); assertEquals(emptyList<String>(), neben { Session.nasFolders("passwoerter/Alt") }.getOrThrow())
            // Fehlbedienung: gleicher Ordner, kein Schreibrecht, fremder Tresor, kein Platz. Danach ist alles wie vorher.
            assertTrue(text(neben { Session.moveNas("/passwoerter/") }).contains("schon")); assertTrue(text(neben { Session.moveNas("fotos/x") }).contains("nicht schreiben")); f("home/Fremd").mkdirs(); f("home/Fremd/Passwoerter.kdbx").writeBytes(Vault.create("ganz-anderer-Code").bytes()); assertTrue(text(neben { Session.moveNas("home/Fremd") }).contains("anderer Tresor"))
            f(".voll").writeText(""); assertTrue(text(neben { Session.moveNas("home/Neu") }).contains("Platz")); f(".voll").delete(); assertEquals("passwoerter", Session.vault!!.nas!!.folder); assertTrue(f("passwoerter/Passwoerter.kdbx").exists())
            // Aenderung eines anderen Geraets am alten Ort geht beim Umzug nicht verloren
            f("passwoerter/Passwoerter.kdbx").let { it.writeBytes(Vault.open(it.readBytes(), c).save(Item(title = "Anderes Gerät", password = "x")).bytes()) }
            val m = neben { Session.moveNas("home/Drive/Tresor Neu") }.getOrThrow(); assertFalse(m, "Kopie" in m); assertFalse(f("passwoerter/Passwoerter.kdbx").exists()); val neu = f("home/Drive/Tresor Neu/Passwoerter.kdbx")
            fun stand() = runCatching { Vault.open(neu.readBytes(), c) }.getOrNull()
            warte { Session.nas?.ok == true && stand()?.nas?.folder == "home/Drive/Tresor Neu" }; assertEquals(3, stand()!!.items.size); assertEquals(3, Session.vault!!.items.size)
            val pf = f("home/Drive/Tresor Neu/Zahlencode.txt"); pf.writeText("7391"); r.runOnUiThread { Session.syncNas() }; warte { !pf.exists() && stand()?.pin?.matches("7391") == true }; assertFalse("am alten Ort entsteht nichts neu", f("passwoerter/Passwoerter.kdbx").exists())
            warte { Session.nas?.ok == true } }
        var ziel = ""; r.runOnUiThread { r.activity.setContent { Look { androidx.compose.material3.Surface { FolderScreen("passwoerter", { p -> if (p.isEmpty()) listOf("home", "passwoerter") else listOf("Alt") }, { ziel = it; "Der Tresor liegt jetzt in „$it“." }) {} } } } }; r.waitForIdle()
        r.onNodeWithText("Tresor hierher verschieben").assertDoesNotExist(); r.onNodeWithText("passwoerter").performClick(); r.onNodeWithText("Neuer Unterordner (freiwillig)").performTextInput("a/b"); r.onNodeWithText("Tresor hierher verschieben").performClick(); r.onNodeWithText("Zeichen", substring = true).assertExists(); assertEquals("", ziel); r.onNodeWithText("Neuer Unterordner (freiwillig)").performTextReplacement("Tresor"); shot("a-ordner"); r.onNodeWithText("Tresor hierher verschieben").performClick(); r.waitForIdle(); assertEquals("passwoerter/Tresor", ziel); r.onNodeWithText("Fertig").assertExists()
    }
    @Test fun mehrereVerschiebenUndZahlencode() {
        login(); r.onNodeWithText("Galaxus").performTouchInput { longClick() }; r.onNodeWithText("1 ausgewählt").assertExists(); r.onNodeWithText("Büro-Portal").performClick(); shot("a-auswahl"); r.onNodeWithText("Verschieben").performClick(); r.onAllNodesWithText("Privat").onLast().performClick()
        assertEquals(1, Session.vault!!.items.map { it.listId }.toSet().size); r.onNodeWithText("Einstellungen").performClick(); r.onNodeWithText("Öffnen und sperren").performClick(); r.onNodeWithText("Wiederherstellungscode anzeigen").performScrollTo().performClick(); r.onNodeWithText("Grüner-Apfel-77").assertExists(); r.onNodeWithText("‹ Zurück").performClick()
        r.onNodeWithText("Zahlencode ändern").performScrollTo().performClick(); r.onNodeWithText("4 neue Zahlen").performTextInput("9x0y7z3"); r.onNodeWithText("Wiederholen").performTextInput("9073"); r.onNodeWithText("Speichern").performClick(); assertTrue(Session.vault!!.pin!!.matches("9073"))
        zurueck(); r.onNodeWithText("Version und Update").performClick(); r.onNodeWithText("Nach Update suchen").assertExists(); shot("a-update"); zurueck(); r.onNodeWithText("Was ist neu").performScrollTo().performClick(); shot("a-neues"); zurueck(); r.onNodeWithText("Sicherung").assertExists(); r.onNodeWithText("Aus Textdatei übernehmen").performClick(); r.onNodeWithText("Textdatei auswählen").assertExists(); shot("a-text"); zurueck(); zurueck(); r.onNodeWithText("Suchen").assertExists(); r.runOnUiThread { Session.needsPin = true }; r.onNodeWithText("Zahlencode festlegen").assertExists()
    }
    @Test fun listenUndEintrag() {
        login(); shot("a-liste"); r.onNodeWithText("Geschäftlich").performClick(); r.onNodeWithText("Galaxus").assertDoesNotExist(); r.onNodeWithText("Büro-Portal").performClick(); r.onNodeWithText("geheim-2").assertDoesNotExist(); r.onNodeWithText("Anzeigen").performClick(); r.onNodeWithText("geheim-2").assertExists(); shot("a-eintrag")
        r.onNodeWithText("Bearbeiten").performScrollTo().performClick(); r.onNodeWithText("Benutzername").performTextReplacement("neu"); shot("a-bearbeiten"); r.onNodeWithText("Speichern").performScrollTo().performClick(); assertEquals("neu", Session.vault!!.items.single { it.title == "Büro-Portal" }.username)
        r.runOnUiThread { Session.lock() }; r.waitForIdle(); r.onNodeWithText("Tresor entsperren").assertExists(); shot("a-entsperren"); r.onNodeWithText("Zahlencode vergessen?").performClick(); r.onNodeWithText("Wiederherstellungscode").assertExists(); r.onNodeWithText("neu").assertDoesNotExist()
    }
    @Test fun einstellungenUndAbgleich() { login(); r.onNodeWithText("Einstellungen").performClick(); shot("a-einstellungen"); r.onNodeWithText("Automatisch ausfüllen").performClick(); r.onNodeWithText("Chrome-Einstellung öffnen").assertExists(); zurueck(); r.onNodeWithText("Direkt mit dem PC abgleichen").performScrollTo(); r.mainClock.autoAdvance = false; r.onNodeWithText("Direkt mit dem PC abgleichen").performClick(); repeat(5) { r.mainClock.advanceTimeBy(100); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }; shot2("a-abgleich"); r.onNodeWithText("Kopplungscode").assertExists() }
    @Test fun webdavInDerApp() { org.junit.Assume.assumeTrue(File("/tmp/dav/run/pid").exists()); nasInDerApp(File("/tmp/dav/files/app"), NasConfig("127.0.0.1", "app", "tresor", "nas-Geheim1")) }
    @Test fun synologyInDerApp() { FakeDsm().use { nasInDerApp(File(it.dir, "passwoerter"), NasConfig("127.0.0.1:${it.port}", "passwoerter", "tresor", "nas-Geheim1")) } }
    private fun nasInDerApp(dir: File, cfg: NasConfig) {
        val f = File(dir, "Passwoerter.kdbx"); f.delete(); login(); val c = Vault.credentials("Grüner-Apfel-77")
        fun warte(x: () -> Boolean) { val t = System.currentTimeMillis()
            while (!x()) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20); assertTrue("Zeit abgelaufen: ${Session.nas?.text}", System.currentTimeMillis() - t < 15000) } }
        r.onNodeWithText("Mit Synology verbinden").performClick(); shot("a-nas"); var fertig = false; var err: Throwable? = null
        Thread { try { assertNull(Session.connectNas(cfg)) } catch (e: Throwable) { err = e }; fertig = true }.start(); warte { fertig }; err?.let { throw it }
        fun titel() = runCatching { Vault.open(f.readBytes(), c).items.map { it.title } }.getOrDefault(emptyList())
        warte { Session.nas?.ok == true }
        repeat(4) { n -> r.runOnUiThread { Session.change { it.save(Item(title = "S$n", password = "p")) } } } // schnelle Folge
        warte { titel().containsAll(listOf("Galaxus", "S0", "S3")) }
        val fremd = Vault.open(f.readBytes(), c); f.writeBytes(fremd.save(Item(title = "Vom PC", password = "x")).bytes()); r.runOnUiThread { Session.syncNas(); Session.change { it.save(Item(title = "Zugleich", password = "z")) } }
        warte { Session.vault!!.items.any { it.title == "Vom PC" } && titel().containsAll(listOf("Vom PC", "Zugleich")) }; warte { Session.nas?.ok == true }; assertEquals(8, titel().size)
        val pf = File(dir, "Zahlencode.txt"); pf.writeText("7391\r\n"); r.runOnUiThread { Session.syncNas() }; warte { !pf.exists() && Session.nas?.ok == true }; assertTrue(Session.vault!!.pin!!.matches("7391")); assertTrue(Vault.open(f.readBytes(), c).pin!!.matches("7391"))
        // vergessen: neue Zahlen auf der NAS, Handy gesperrt
        val dk = Session::class.java.getDeclaredField("key").apply { isAccessible = true }.get(Session) as javax.crypto.SecretKey; r.runOnUiThread { Session.lock() }; pf.writeText("8264"); assertNotNull(Session.login.withPin(dk, "8264")); assertThrows(WrongPin::class.java) { Session.login.withPin(dk, "7391") }
        val neu = Session.login.withPin(dk, "8264"); r.runOnUiThread { Session.open(neu, dk) }; warte { !pf.exists() && Session.nas?.ok == true }; assertTrue(Vault.open(f.readBytes(), c).pin!!.matches("8264"))
        r.runOnUiThread { Session.disconnectNas() }; warte { Session.nas == null }
    }
    @Test fun autofillAntwort() {
        val id = android.view.autofill.AutofillId::class.java.getDeclaredConstructor(Int::class.java).apply { isAccessible = true }; fun f(n: Int, p: Boolean) = Field(id.newInstance(n), emptyList(), mapOf("type" to if (p) "password" else "text"), 0, "user", false, null)
        val form = Fields.detect("https://www.galaxus.example", listOf(f(1, false), f(2, true)))!!; val c = RuntimeEnvironment.getApplication()
        fun sets(x: FillResponse): List<*> = FillResponse::class.java.getMethod("getDatasets").invoke(x) as List<*>
        assertEquals(1, sets(Fill.response(c, form, null)).size); assertFalse(Fill.response(c, form, null).toString().contains("maxi")); login(); assertEquals(2, sets(Fill.response(c, form, null)).size); assertEquals(1, sets(Fill.response(c, form.copy(target = "https://boese.example"), null)).size)
    }
}
