package lokal.passwort

import android.content.SharedPreferences
import javax.crypto.SecretKey

class WrongPin(msg: String) : Exception(msg)
/** Zu viele Versuche: weiter nur mit neuem Zahlencode ueber die Synology oder mit dem Wiederherstellungscode. */
class PinBlocked : Exception("Zu viele falsche Versuche. Lege in den Tresor-Ordner auf der Synology eine Datei Zahlencode.txt mit 4 neuen Zahlen und gib diese hier im Heimnetz ein. Oder benutze den Wiederherstellungscode.")
class NeedsLongCode(msg: String) : Exception(msg)

/** Prueft nach dem Fingerabdruck den Zahlencode. Ohne Android-Oberflaeche, damit es testbar bleibt. */
class Login(private val store: Store, private val prefs: SharedPreferences, private val fetch: (Vault) -> Vault?) {
    private val max = 5

    /** [fetch] holt den Stand der NAS; so gilt ein dort neu gesetzter Zahlencode sofort, auch wenn der alte vergessen ist. */
    fun withPin(dk: SecretKey, pin: String): Vault {
        val code = store.code(dk) ?: throw NeedsLongCode("Nach dem Update einmalig: Gib deinen bisherigen langen Code ein. Danach legst du 4 Zahlen fest.")
        // Versuch vor der Pruefung zaehlen, damit Beenden mitten in der Pruefung nichts bringt
        val fails = prefs.getInt(FAILS, 0); if (fails < max) prefs.edit().putInt(FAILS, fails + 1).commit()
        val v = try { Vault.open(store.read(dk), Vault.credentials(code)) } catch (_: WrongCode) { throw NeedsLongCode("Bitte einmal den Wiederherstellungscode eingeben.") }
        val known = v.pin ?: throw NeedsLongCode("Es ist noch kein Zahlencode festgelegt. Bitte einmal den Wiederherstellungscode eingeben.")
        if (fails < max && known.matches(pin)) { ok(); return v }
        val fresh = try { fetch(v) } catch (_: Exception) { null }
        val new = fresh?.pin
        if (new != null && new.at > known.at) {
            val m = v.merge(fresh); store.write(dk, m.bytes())
            if (new.matches(pin)) { ok(); return m }
            prefs.edit().putInt(FAILS, 1).commit(); throw WrongPin("Über die Synology wurde ein neuer Zahlencode gesetzt. Bitte diesen eingeben.")
        }
        val left = max - fails - 1
        if (left <= 0) throw PinBlocked()
        throw WrongPin("Der Zahlencode ist falsch. Noch $left ${if (left == 1) "Versuch" else "Versuche"}." + if (fresh == null && v.nas != null) " Die Synology ist gerade nicht erreichbar." else "")
    }
    fun withLongCode(dk: SecretKey, code: String): Vault { val v = Vault.open(store.read(dk), Vault.credentials(code)); store.writeCode(dk, code); ok(); return v }
    private fun ok() = prefs.edit().remove(FAILS).commit()
    companion object { const val FAILS = "pin.fails" }
}
