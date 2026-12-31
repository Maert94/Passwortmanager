package lokal.passwort

import android.content.*
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Duration

/**
 * Sucht wie Kira im eigenen GitHub-Repository (Zweig "apk": version.json und APK) nach einer neuen Version.
 * Nur auf Knopfdruck. Ein oeffentliches Repository braucht keinen Schluessel, ein privates einen mit Lesezugriff.
 */
class Update(private val c: Context, private val prefs: SharedPreferences, private val api: String = "https://api.github.com") {
    data class Found(val code: Int, val name: String, val news: List<String>, val file: String, val size: Long, val sha256: String)
    private val file get() = File(File(c.cacheDir, "update").apply { mkdirs() }, "Passwoerter.apk")
    // OkHttp schickt den Schluessel bei einer Weiterleitung auf einen anderen Server nicht mit
    private val http = OkHttpClient.Builder().connectTimeout(Duration.ofSeconds(12)).readTimeout(Duration.ofSeconds(30)).followSslRedirects(false).build()
    var repo: String get() = prefs.getString("upd.repo", null) ?: REPO
        set(v) { val r = v.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/'); require(Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+").matches(r)) { "Bitte so eingeben: Name/Repository" }; prefs.edit().putString("upd.repo", r).apply() }
    var key: String get() = prefs.getString("upd.key", "").orEmpty(); set(v) = prefs.edit().putString("upd.key", v.trim()).apply()

    private fun <T> get(name: String, f: (Response) -> T): T {
        val r = Request.Builder().url("$api/repos/$repo/contents/$name?ref=apk").header("User-Agent", "Passwortmanager").header("Accept", "application/vnd.github.raw+json").header("Cache-Control", "no-cache").apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }.build()
        val resp = try { http.newCall(r).execute() } catch (_: IOException) { throw IOException("GitHub ist nicht erreichbar. Bist du online?") }
        return resp.use { when (it.code) { 200 -> f(it)
            401 -> throw IOException("GitHub nimmt den Schlüssel nicht an. Vielleicht ist er abgelaufen.")
            403, 404, 429 -> throw IOException(if (key.isEmpty()) "Im Repository $repo ist keine Version zu finden. Ist es privat, braucht die App einen GitHub-Schlüssel." else "Mit diesem Schlüssel ist im Repository $repo keine Version zu finden. Er braucht Lesezugriff (Contents: Read-only).")
            else -> throw IOException("GitHub antwortet gerade nicht (${it.code}).") } }
    }
    /** null = schon die neuste Version */
    fun check(): Found? {
        val t = get("version.json") { it.body!!.string() }
        val f = try { JSONObject(t).run { val h = getJSONObject("handy"); val n = optJSONArray("text"); Found(getInt("code"), getString("name"), List(n?.length() ?: 0) { n!!.getString(it) }, h.getString("file"), h.getLong("size"), h.getString("sha256")) } } catch (_: Exception) { throw IOException("Die Versionsangabe im Repository ist nicht lesbar.") }
        if (!Regex("[A-Za-z0-9.-]{1,40}\\.apk").matches(f.file)) throw IOException("Die Versionsangabe im Repository ist nicht lesbar.")
        return f.takeIf { it.code > CODE }
    }
    /** Schon geladen und vollstaendig? Android beendet die App manchmal, wenn man die Quelle erlaubt. */
    fun ready(f: Found): File? = file.takeIf { it.isFile && it.length() == f.size && Session.hash(it.readBytes()) == f.sha256.lowercase() }
    fun load(f: Found, progress: (Int) -> Unit): File {
        val part = File(file.path + ".part"); val d = MessageDigest.getInstance("SHA-256"); var got = 0L; var last = -1
        try {
            get(f.file) { r -> try { r.body!!.byteStream().use { i -> part.outputStream().use { o -> val b = ByteArray(65536)
                while (true) { val n = i.read(b); if (n < 0) break; got += n; if (got > f.size) break; o.write(b, 0, n); d.update(b, 0, n); val p = (got * 100 / f.size).toInt(); if (p != last) { last = p; progress(p) } } } } } catch (_: IOException) { throw IOException("Die Verbindung brach beim Laden ab. Bitte nochmals versuchen.") } }
            if (got != f.size || d.digest().joinToString("") { "%02x".format(it) } != f.sha256.lowercase()) throw IOException("Das Update wurde nicht vollständig geladen. Bitte nochmals versuchen.")
            problem(part)?.let { throw IOException(it) }
            file.delete(); if (!part.renameTo(file)) throw IOException("Speichern fehlgeschlagen."); return file
        } finally { part.delete() }
    }
    /** Frueher Hinweis fuer klare Faelle. Dass die Signatur stimmt, erzwingt Android beim Installieren ohnehin. */
    @Suppress("DEPRECATION") private fun problem(f: File): String? {
        val pm = c.packageManager; val n: PackageInfo = pm.getPackageArchiveInfo(f.path, PackageManager.GET_SIGNATURES) ?: return "Die geladene Datei ist keine App."; val o = pm.getPackageInfo(c.packageName, PackageManager.GET_SIGNATURES)
        val a = n.signatures; val b = o.signatures
        return if (n.packageName != c.packageName) "Das ist kein Update für diese App." else if (n.longVersionCode <= o.longVersionCode) "Das Update ist nicht neuer als deine Version." else if (!a.isNullOrEmpty() && !b.isNullOrEmpty() && !a.contentEquals(b)) "Das Update ist mit einem fremden Schlüssel signiert und wird nicht installiert." else null
    }
    fun install(a: Context, f: File) = a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(a, "${a.packageName}.update", f), "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    companion object { const val REPO = "Maert94/Passwortmanager"; val CODE = BuildConfig.VERSION_CODE; val NAME: String = BuildConfig.VERSION_NAME }
}
