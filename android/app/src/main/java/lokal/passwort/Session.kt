package lokal.passwort

import android.app.Application
import android.content.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.keemobile.kotpass.database.Credentials
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.SecretKey

class App : Application() {
    override fun onCreate() {
        super.onCreate(); Session.init(this); Updates.init(this)
        registerReceiver(object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = Session.lock() }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
}

/** Haelt den entsperrten Tresor nur im Arbeitsspeicher. Bildschirm aus, Zeitablauf oder App-Ende sperren wieder. */
object Session {
    lateinit var store: Store; private set
    lateinit var prefs: SharedPreferences; private set
    var vault by mutableStateOf<Vault?>(null); private set
    var hasVault by mutableStateOf(false); private set
    /** Gab es beim Start schon einen Tresor? Dann ist die App ein Update und zeigt die Neuerungen. */
    var hadVault = false; private set
    var error by mutableStateOf<String?>(null)
    /** Nach dem Oeffnen mit dem Wiederherstellungscode oder ohne Zahlencode: erst 4 Zahlen festlegen. */
    var needsPin by mutableStateOf(false)
    private var key: SecretKey? = null
    private var used = 0L
    private val main = Handler(Looper.getMainLooper())
    val io = Executors.newSingleThreadExecutor()
    private val timer = object : Runnable { override fun run() { if (vault == null) return; val left = used + lockMinutes * 60_000L - SystemClock.elapsedRealtime(); if (left <= 0) lock() else main.postDelayed(this, left) } }

    var lockMinutes: Int get() = prefs.getInt("lock", 5); set(v) { prefs.edit().putInt("lock", v).apply(); touch() }

    fun init(c: Context) { store = Store(c); prefs = c.getSharedPreferences("app", Context.MODE_PRIVATE); hasVault = store.exists; hadVault = hasVault }
    fun open(v: Vault, dk: SecretKey, newPin: Boolean = false) { needsPin = newPin || v.pin == null; key = dk; vault = v; hasVault = true; touch(); main.removeCallbacks(nasTimer); main.post(nasTimer) }
    fun lock() { vault = null; key = null; main.removeCallbacks(timer) }
    fun touch() { used = SystemClock.elapsedRealtime(); main.removeCallbacks(timer); if (vault != null) main.post(timer) }
    fun alive(): Vault? { if (vault != null && SystemClock.elapsedRealtime() - used > lockMinutes * 60_000L) lock(); return vault }
    fun forget() { lock(); store.delete(); hasVault = false; prefs.edit().remove("nas.base").remove("nas.pin").remove("nas.etag").remove("nas.digest").remove(Login.FAILS).remove("pin.file").apply(); nas = null }
    fun setPin(code: String) { change { it.withPin(code) }; needsPin = false }
    /** Der lange Code des Tresors, zum Notieren. */
    fun longCode(): String? = key?.let(store::code)
    val login get() = Login(store, prefs, ::newerOnNas)

    // Neuester noch nicht geschriebener Stand. Geschrieben wird immer dieser, nie ein aelterer.
    @Volatile private var latest: Vault? = null
    private fun show(v: Vault) { vault = v; latest = v } // nur im Haupt-Thread
    private fun persist(dk: SecretKey) { // nur im io-Thread
        while (true) { val v = latest ?: return; val b = v.bytes(); Vault.open(b, v.credentials); store.write(dk, b); if (onMain { (latest === v).also { if (it) latest = null } }) return }
    }

    /** Sofort sichtbar; Verschluesseln, Pruefen und Schreiben laufen im Hintergrund, der Reihe nach. */
    fun change(f: (Vault) -> Vault) {
        val dk = key!!; show(f(vault ?: error("Der Tresor ist gesperrt."))); touch()
        io.execute { try { persist(dk); syncNas() } catch (e: Throwable) { main.post { error = "Die Änderung konnte nicht gespeichert werden: ${e.message}" } } }
    }
    private fun update(dk: SecretKey, f: (Vault) -> Vault) { while (true) { val v = vault ?: throw Locked(); val n = f(v); if (n === v) break; if (onMain { (vault === v).also { if (it) show(n) } }) break }; persist(dk) }

    // ---- fuer den Abgleich ----
    @Volatile var received: ByteArray? = null // vom PC empfangen, wartet auf den Code
    var waiting by mutableStateOf(false)
    fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { x -> "%02x".format(x) }
    fun rev(b: ByteArray?) = b?.let(::hash) ?: "leer"
    fun current(): ByteArray? { val dk = key; return if (dk == null) null else store.read(dk) } // im io-Thread, nach allen offenen Speichervorgaengen
    private fun <T> onMain(f: () -> T): T = if (Looper.myLooper() == Looper.getMainLooper()) f() else FutureTask(f).also { main.post(it) }.get()

    /** Fremden Stand aufnehmen (io-Thread). Aenderungen, die der Nutzer gerade macht, gehen dabei nie verloren. */
    private fun absorb(o: Vault?): Pair<String, ByteArray> {
        val dk = key ?: throw Locked()
        update(dk) { v -> if (o == null) v else { val m = if (v.rootId == o.rootId) v.merge(o) else o.merge(v); if (m.digest() == v.digest()) v else m } }
        val b = store.read(dk); return Vault.open(b, (vault ?: throw Locked()).credentials).digest() to b
    }
    /** true = uebernommen, false = braucht noch den Code */
    fun receive(b: ByteArray): Boolean {
        val v = vault
        if (v != null) try { absorb(Vault.open(b, v.credentials)); syncNas(); return true } catch (_: WrongCode) {}
        received = b; main.post { waiting = true }
        return false
    }
    /** Neuer Code von PC oder NAS: fremden Stand mit neuem Code uebernehmen, eigene Aenderungen behalten. Ohne neuen Schluessel, der Finger wurde beim Entsperren geprueft. */
    fun takeOver(o: Vault, code: String) = io.submit(Callable { val dk = key ?: throw Locked(); store.writeCode(dk, code); update(dk) { o.merge(it) }; syncNas() }).get()!!

    fun replace(o: Vault, code: String) = io.submit(Callable { val dk = key ?: throw Locked(); store.writeCode(dk, code); update(dk) { o.withPinOf(it) }; syncNas() }).get()!!

    // ---- NAS ----
    data class NasState(val ok: Boolean, val text: String, val needsCode: Boolean = false)
    class Locked : Exception("Der Tresor ist gesperrt.")
    var nas by mutableStateOf<NasState?>(null); private set
    private val net = Executors.newSingleThreadExecutor(); private val queued = AtomicBoolean()
    private val nasTimer = object : Runnable { override fun run() { if (vault != null) { syncNas(); main.postDelayed(this, 60_000) } } }
    private fun link() = prefs.getString("nas.base", null)?.let { NasLink(it, prefs.getString("nas.pin", null)) }
    // Eine Anmeldung fuer viele Runden, sonst stuende im Protokoll der Synology jede Minute eine neue
    @Volatile private var drive: Pair<NasConfig, Drive>? = null
    private fun drive(cfg: NasConfig): Drive { val l = link(); drive?.let { (c, d) -> if (c == cfg && d.link == l) return d }; if (prefs.getLong("nas.bad", 0) == cfg.at) throw NasError(NasError.Kind.AUTH, "Die Synology hat Benutzername oder Passwort abgelehnt. Gib den Zugang neu ein."); return guard(cfg) { if (l != null) Nas.open(l, cfg) else Nas.connect(cfg).first.also { save(it.link) } }.also { drive = cfg to it } }
    /** Nach einem abgelehnten Passwort nicht von selbst weiter probieren, sonst sperrt die Synology das Handy. */
    private fun <T> guard(cfg: NasConfig, f: () -> T): T = try { f() } catch (e: NasError) { if (e.kind == NasError.Kind.AUTH) { drive = null; prefs.edit().putLong("nas.bad", cfg.at).commit() }; throw e }
    fun retryNas() { prefs.edit().remove("nas.bad").commit(); syncNas() }
    private fun save(l: NasLink) = prefs.edit().putString("nas.base", l.base).putString("nas.pin", l.pin).remove("nas.etag").remove("nas.digest").apply()

    fun syncNas() {
        if (queued.getAndSet(true)) return
        net.execute { queued.set(false)
            try {
                val v = vault ?: return@execute; val cfg = v.nas ?: return@execute
                val n = drive(cfg)
                guard(cfg) { Nas.round(n, prefs.getString("nas.etag", null), prefs.getString("nas.digest", null), { b -> try { Vault.open(b, (vault ?: throw Locked()).credentials) } catch (e: WrongCode) { received = b; throw e } }, { o -> io.submit(Callable { absorb(o) }).get() }) { e, d -> prefs.edit().putString("nas.etag", e).putString("nas.digest", d).apply() } }
                if (pinFromNas(n)) return@execute // weiter mit der naechsten Runde
                val t = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")); main.post { nas = NasState(true, "Synology aktuell, $t") }
            } catch (e: NasError) { main.post { nas = NasState(false, if (e.kind == NasError.Kind.OFFLINE) "Synology nicht erreichbar. Wird zu Hause automatisch nachgeholt." else e.message!!, e.kind == NasError.Kind.CODE) } }
            catch (e: Exception) { if (vault != null) main.post { nas = NasState(false, "Abgleich mit der Synology fehlgeschlagen: ${(e.cause ?: e).message}") } }
        }
    }
    /** Neuen Zahlencode aus Zahlencode.txt uebernehmen. Geloescht wird die Datei erst, wenn der Tresor damit hochgeladen ist. */
    private fun pinFromNas(n: Drive): Boolean {
        val p = n.pinFile() ?: return false
        if (p.tag == prefs.getString("pin.file", null)) { runCatching { n.delete(p.name) }; return false }
        Pin.problem(p.code)?.let { throw NasError(NasError.Kind.OTHER, "${p.name} auf der Synology: $it") }
        onMain { if (vault == null) throw Locked(); setPin(p.code) }; prefs.edit().putString("pin.file", p.tag).commit(); syncNas(); return true
    }
    /** Beim Entsperren mit falschem Zahlencode: Stand der NAS samt Zahlencode.txt. null = NAS nicht erreichbar. */
    private fun newerOnNas(v: Vault): Vault? {
        val cfg = v.nas ?: return null; val n = drive(cfg)
        var m = guard(cfg) { n.get(null) }.bytes?.let { try { v.merge(Vault.open(it, v.credentials)) } catch (_: Exception) { null } } ?: v
        n.pinFile()?.let { p -> if (p.tag != prefs.getString("pin.file", null) && Pin.problem(p.code) == null) { m = m.withPin(p.code); prefs.edit().putString("pin.file", p.tag).commit() } }
        return m
    }
    /** Erstes Verbinden. Liefert den Tresor der NAS, wenn dafuer noch ein Code noetig ist. */
    fun connectNas(cfg: NasConfig): ByteArray? = net.submit(Callable {
        val (n, first) = Nas.connect(cfg); val v = vault
        if (v == null) { if (first.status == 404) error("Auf der NAS liegt in diesem Ordner noch kein Tresor."); save(n.link); return@Callable first.bytes }
        if (first.status == 404) { check(n.put(io.submit(Callable { current()!! }).get(), null, true)) { "Ein anderes Gerät hat gerade geschrieben. Bitte noch einmal versuchen." } }
        else try { val o = Vault.open(first.bytes!!, v.credentials); io.submit(Callable { absorb(o) }).get() } catch (_: WrongCode) { save(n.link); return@Callable first.bytes }
        save(n.link); onMain { change { it.withNas(cfg) } }; null
    }).get()
    fun nasFolders(path: String): List<String> = net.submit(Callable { ((drive(vault?.nas ?: throw Locked()) as? Dsm) ?: error("Diese Auswahl geht nur über die File Station der Synology.")).folders(path) }).get()
    /** Tresor in einen anderen Ordner bringen. Der alte Ort wird erst geraeumt, wenn die Kopie am neuen geprueft ist. */
    fun moveNas(folder: String): String = net.submit(Callable {
        val v = vault ?: throw Locked(); val cfg = v.nas ?: error("Die Synology ist nicht verbunden."); val parts = Nas.parts(folder); check(!parts.joinToString("/").equals(Nas.parts(cfg.folder).joinToString("/"), true)) { "Der Tresor liegt schon in diesem Ordner." }
        val old = drive(cfg); val before = guard(cfg) { old.get(null) }; before.bytes?.let { b -> val o = Vault.open(b, v.credentials); io.submit(Callable { absorb(o) }).get() }
        val new = cfg.copy(folder = parts.joinToString("/"), at = maxOf(System.currentTimeMillis(), cfg.at + 1)); val n = Nas.open(old.link, new); if (n is Dsm) n.checkShare()
        val there = n.get(null); there.bytes?.let { b -> val o = try { Vault.open(b, v.credentials) } catch (_: WrongCode) { error("In diesem Ordner liegt schon ein anderer Tresor. Wähle einen anderen Ordner.") } catch (_: Damaged) { error("In diesem Ordner liegt eine beschädigte Tresor-Datei. Wähle einen anderen Ordner.") }; io.submit(Callable { absorb(o) }).get() }
        val mine = io.submit(Callable { current() ?: throw Locked() }).get()
        check(n.put(mine, there.etag, there.status == 404) && n.get(null).bytes?.let(::hash) == hash(mine)) { "Der Tresor liess sich im neuen Ordner nicht speichern. Es wurde nichts verändert." }
        onMain { if (vault == null) throw Locked(); drive = new to n; prefs.edit().remove("nas.etag").remove("nas.digest").commit(); change { it.withNas(new) } }
        // Nur loeschen, was wir eben selbst uebernommen haben
        val left = before.bytes != null && runCatching { val now = old.get(null).bytes; if (now != null && hash(now) == hash(before.bytes)) old.deleteVault(); old.get(null).status != 404 }.getOrDefault(true)
        "Der Tresor liegt jetzt in „${new.folder}“. Auch „Zahlencode.txt“ gehört ab jetzt in diesen Ordner." + if (left) " Im alten Ordner liegt noch eine Kopie „Passwoerter.kdbx“, die du löschen kannst." else ""
    }).get()
    fun disconnectNas() { change { it.withNas(null) }; prefs.edit().remove("nas.base").remove("nas.pin").remove("nas.etag").remove("nas.digest").apply(); nas = null }
}
