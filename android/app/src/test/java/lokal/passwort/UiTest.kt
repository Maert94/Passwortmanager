package lokal.passwort

import android.graphics.Bitmap
import android.service.autofill.FillResponse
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
    private fun login() { Session.prefs.edit().clear().commit(); var v = Vault.create("Grüner-Apfel-77").withPin("2580"); val (p, g) = v.lists; v = v.save(Item(listId = p.id, title = "Galaxus", username = "maxi@example.ch", password = "geheim-1", url = "https://galaxus.example")).save(Item(listId = g.id, title = "Büro-Portal", username = "m.muster", password = "geheim-2", url = "https://portal.example")); r.runOnUiThread { val k = KeyGenerator.getInstance("AES").run { init(256); generateKey() }; Session.store.writeCode(k, "Grüner-Apfel-77"); Session.store.write(k, v.bytes()); Session.open(v, k) }; r.waitForIdle() }
    @After fun zu() { repeat(2) { val f = Session.io.submit {}; while (!f.isDone) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) } }; r.runOnUiThread { Session.lock() } }

    @Test fun startSeite() {
        r.onNodeWithText("Installiert ist Version 1.2.0.").assertExists(); r.onNodeWithText("Nach Update suchen").assertExists(); shot("a-start"); assertTrue(r.activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(r.activity.getSystemService(android.hardware.biometrics.BiometricManager::class.java)).apply { setCanAuthenticate(true); setAuthenticatorType(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG) }
        r.onNodeWithText("Neuen Tresor anlegen").performClick(); r.onNodeWithText("4 Zahlen").performTextInput("2580"); r.onNodeWithText("Wiederholen").performTextInput("2581"); shot("a-neu"); r.onNodeWithText("Weiter").performClick(); r.onNodeWithText("Die beiden Zahlencodes sind verschieden.").assertExists()
        r.onNodeWithText("Wiederholen").performTextReplacement("2580"); r.onNodeWithText("Weiter").performClick(); shot("a-notieren"); r.onNodeWithText("Tresor anlegen").assertIsNotEnabled(); r.onNodeWithText("Ich habe den Code notiert.").performClick(); r.onNodeWithText("Tresor anlegen").assertIsEnabled()
    }
    @Test fun mehrereVerschiebenUndZahlencode() {
        login(); r.onNodeWithText("Galaxus").performTouchInput { longClick() }; r.onNodeWithText("1 ausgewählt").assertExists(); r.onNodeWithText("Büro-Portal").performClick(); shot("a-auswahl"); r.onNodeWithText("Verschieben").performClick(); r.onAllNodesWithText("Privat").onLast().performClick()
        assertEquals(1, Session.vault!!.items.map { it.listId }.toSet().size); r.onNodeWithText("Einstellungen").performClick(); r.onNodeWithText("Wiederherstellungscode anzeigen").performScrollTo().performClick(); r.onNodeWithText("Grüner-Apfel-77").assertExists(); r.onNodeWithText("‹ Zurück").performClick()
        r.onNodeWithText("Zahlencode ändern").performScrollTo().performClick(); r.onNodeWithText("4 neue Zahlen").performTextInput("9x0y7z3"); r.onNodeWithText("Wiederholen").performTextInput("9073"); r.onNodeWithText("Speichern").performClick(); assertTrue(Session.vault!!.pin!!.matches("9073"))
        r.onNodeWithText("Nach Update suchen").performScrollTo().assertExists(); shot("a-update"); r.runOnUiThread { Session.needsPin = true }; r.onNodeWithText("Zahlencode festlegen").assertExists()
    }
    @Test fun listenUndEintrag() {
        login(); shot("a-liste"); r.onNodeWithText("Geschäftlich").performClick(); r.onNodeWithText("Galaxus").assertDoesNotExist(); r.onNodeWithText("Büro-Portal").performClick(); r.onNodeWithText("geheim-2").assertDoesNotExist(); r.onNodeWithText("Anzeigen").performClick(); r.onNodeWithText("geheim-2").assertExists(); shot("a-eintrag")
        r.onNodeWithText("Bearbeiten").performScrollTo().performClick(); r.onNodeWithText("Benutzername").performTextReplacement("neu"); shot("a-bearbeiten"); r.onNodeWithText("Speichern").performScrollTo().performClick(); assertEquals("neu", Session.vault!!.items.single { it.title == "Büro-Portal" }.username)
        r.runOnUiThread { Session.lock() }; r.waitForIdle(); r.onNodeWithText("Tresor entsperren").assertExists(); shot("a-entsperren"); r.onNodeWithText("Zahlencode vergessen?").performClick(); r.onNodeWithText("Wiederherstellungscode").assertExists(); r.onNodeWithText("neu").assertDoesNotExist()
    }
    @Test fun einstellungenUndAbgleich() { login(); r.onNodeWithText("Einstellungen").performClick(); shot("a-einstellungen"); r.onNodeWithText("Direkt mit dem PC abgleichen").performScrollTo(); r.mainClock.autoAdvance = false; r.onNodeWithText("Direkt mit dem PC abgleichen").performClick(); repeat(5) { r.mainClock.advanceTimeBy(100); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }; shot2("a-abgleich"); r.onNodeWithText("Kopplungscode").assertExists() }
    @Test fun nasInDerApp() {
        org.junit.Assume.assumeTrue(File("/tmp/dav/run/pid").exists()); val f = File("/tmp/dav/files/app/Passwoerter.kdbx"); f.delete(); login(); val c = Vault.credentials("Grüner-Apfel-77")
        fun warte(x: () -> Boolean) { val t = System.currentTimeMillis()
            while (!x()) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20); assertTrue("Zeit abgelaufen: ${Session.nas?.text}", System.currentTimeMillis() - t < 15000) } }
        r.onNodeWithText("Mit Synology-NAS verbinden").performClick(); shot("a-nas"); var fertig = false; var err: Throwable? = null
        Thread { try { assertNull(Session.connectNas(NasConfig("127.0.0.1", "app", "tresor", "nas-Geheim1"))) } catch (e: Throwable) { err = e }; fertig = true }.start(); warte { fertig }; err?.let { throw it }
        fun titel() = runCatching { Vault.open(f.readBytes(), c).items.map { it.title } }.getOrDefault(emptyList())
        warte { Session.nas?.ok == true }
        repeat(4) { n -> r.runOnUiThread { Session.change { it.save(Item(title = "S$n", password = "p")) } } } // schnelle Folge
        warte { titel().containsAll(listOf("Galaxus", "S0", "S3")) }
        val fremd = Vault.open(f.readBytes(), c); f.writeBytes(fremd.save(Item(title = "Vom PC", password = "x")).bytes()); r.runOnUiThread { Session.syncNas(); Session.change { it.save(Item(title = "Zugleich", password = "z")) } }
        warte { Session.vault!!.items.any { it.title == "Vom PC" } && titel().containsAll(listOf("Vom PC", "Zugleich")) }; warte { Session.nas?.ok == true }; assertEquals(8, titel().size)
        val pf = File("/tmp/dav/files/app/Zahlencode.txt"); pf.writeText("7391\r\n"); r.runOnUiThread { Session.syncNas() }; warte { !pf.exists() && Session.nas?.ok == true }; assertTrue(Session.vault!!.pin!!.matches("7391")); assertTrue(Vault.open(f.readBytes(), c).pin!!.matches("7391"))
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
