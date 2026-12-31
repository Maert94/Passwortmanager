package lokal.passwort

import android.app.PendingIntent
import android.app.slice.Slice
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.*
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import java.util.concurrent.atomic.AtomicInteger

class FillService : AutofillService() {
    override fun onFillRequest(q: FillRequest, cancel: CancellationSignal, cb: FillCallback) {
        val form = Fields.parse(q.fillContexts.last().structure)
        if (!Session.hasVault || form == null || form.target == Match.APP + packageName) return cb.onSuccess(null)
        val inline = if (Build.VERSION.SDK_INT >= 30) q.inlineSuggestionsRequest else null
        cb.onSuccess(Fill.response(this, form, inline))
    }
    override fun onSaveRequest(q: SaveRequest, cb: SaveCallback) {
        // Bei mehrstufigen Anmeldungen stehen Benutzername und Passwort auf verschiedenen Schritten.
        val forms = q.fillContexts.mapNotNull { Fields.parse(it.structure) }; val last = forms.lastOrNull { f -> f.pass.any { !it.value.isNullOrEmpty() } } ?: return cb.onSuccess()
        val same = forms.filter { it.target == last.target }
        val pass = last.pass.last { !it.value.isNullOrEmpty() }.value!!; val user = same.mapNotNull { it.user?.value?.ifEmpty { null } }.lastOrNull().orEmpty()
        val i = Intent(this, AutofillActivity::class.java).putExtra(AutofillActivity.MODE, "save").putExtra("target", last.target).putExtra("user", user).putExtra("pass", pass)
        cb.onSuccess(Fill.pending(this, i).intentSender)
    }
}

object Fill {
    private val n = AtomicInteger()
    fun pending(c: Context, i: Intent): PendingIntent = PendingIntent.getActivity(c, n.incrementAndGet(), i, PendingIntent.FLAG_CANCEL_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
    private fun row(c: Context, a: String, b: String) = RemoteViews(c.packageName, R.layout.fill_row).apply { setTextViewText(R.id.a, a); setTextViewText(R.id.b, b) }

    @RequiresApi(30) @android.annotation.SuppressLint("RestrictedApi")
    private fun inline(c: Context, spec: InlinePresentationSpec, a: String, b: String): InlinePresentation? {
        if (UiVersions.INLINE_UI_VERSION_1 !in UiVersions.getVersions(spec.style)) return null
        val tap = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val slice: Slice = InlineSuggestionUi.newContentBuilder(tap).setTitle(a).setSubtitle(b).setContentDescription("$a, $b").setStartIcon(Icon.createWithResource(c, R.drawable.key).setTint(0xFF0B6E5F.toInt())).build().slice
        return InlinePresentation(slice, spec, false)
    }
    private fun intent(c: Context, f: Form, mode: String, req: InlineSuggestionsRequest?) = Intent(c, AutofillActivity::class.java).putExtra(AutofillActivity.MODE, mode).putExtra("target", f.target)
        .putExtra("u", f.user?.id).putExtra("p", f.pass.mapNotNull { it.id }.toTypedArray()).putExtra("new", f.isNew).apply { if (Build.VERSION.SDK_INT >= 30) putExtra("inline", req) }

    fun dataset(c: Context, user: AutofillId?, pass: List<AutofillId>, u: String, p: String, a: String, b: String, spec: InlinePresentationSpec? = null, auth: Intent? = null): Dataset {
        val v = row(c, a, b); val ip = if (Build.VERSION.SDK_INT >= 30 && spec != null) inline(c, spec, a, b) else null
        @Suppress("DEPRECATION") val d = Dataset.Builder(v)
        fun set(id: AutofillId, value: String?) { val x = value?.let(AutofillValue::forText); @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 30 && ip != null) d.setValue(id, x, v, ip) else d.setValue(id, x, v) }
        user?.let { set(it, if (auth == null) u else null) }; pass.forEach { set(it, if (auth == null) p else null) }
        auth?.let { d.setAuthentication(pending(c, it).intentSender) }
        return d.build()
    }

    /** Gesperrt: nur "Entsperren", ohne Namen zu verraten. Entsperrt: passende Logins und die Suche. */
    fun response(c: Context, f: Form, req: InlineSuggestionsRequest?): FillResponse {
        val r = FillResponse.Builder(); val vault = Session.alive()
        val specs = if (Build.VERSION.SDK_INT >= 30) req?.inlinePresentationSpecs.orEmpty() else emptyList()
        val max = if (Build.VERSION.SDK_INT >= 30 && req != null) req.maxSuggestionCount else 6
        fun spec(i: Int) = specs.getOrNull(i) ?: specs.lastOrNull()
        val pass = f.pass.mapNotNull { it.id }
        if (vault == null) r.addDataset(dataset(c, f.user?.id, pass, "", "", "Passwörter entsperren", Match.name(f.target), spec(0), intent(c, f, "unlock", req)))
        else {
            val hits = Match.find(vault.items, f.target).take((max - 1).coerceIn(1, 5))
            hits.forEachIndexed { i, e -> r.addDataset(dataset(c, f.user?.id, pass, e.username, e.password, e.username.ifEmpty { "(ohne Benutzername)" }, e.title, spec(i))) }
            r.addDataset(dataset(c, f.user?.id, pass, "", "", if (f.isNew) "Sicheres Passwort erzeugen" else "Anderes Login suchen", Match.name(f.target), spec(hits.size), intent(c, f, if (f.isNew) "new" else "pick", req)))
        }
        val save = if (pass.isNotEmpty()) SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD or SaveInfo.SAVE_DATA_TYPE_USERNAME, pass.toTypedArray()).apply { f.user?.id?.let { setOptionalIds(arrayOf(it)) } }
        else SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_USERNAME, arrayOf(f.user!!.id!!)).apply { if (Build.VERSION.SDK_INT >= 29) setFlags(SaveInfo.FLAG_DELAY_SAVE) }
        r.setSaveInfo(save.apply { if (pass.isNotEmpty()) setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE) }.build())
        return r.build()
    }
}
