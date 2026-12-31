package lokal.passwort

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId

data class Field(val id: AutofillId?, val hints: List<String>, val html: Map<String, String>, val inputType: Int, val label: String, val focused: Boolean, val value: String?)
data class Form(val target: String, val user: Field?, val pass: List<Field>) { val ids get() = (listOfNotNull(user) + pass).mapNotNull { it.id }.toTypedArray(); val isNew get() = pass.isNotEmpty() && pass.all { Fields.isNew(it) } }

object Fields {
    // Nur echten Browsern wird geglaubt, welche Webseite sie anzeigen. Jede andere App koennte das vortaeuschen
    // und bekommt deshalb nur Logins, die ausdruecklich fuer diese App gespeichert sind.
    private val BROWSERS = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.focus",
        "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta", "com.microsoft.emmx", "com.brave.browser", "com.opera.browser", "com.vivaldi.browser", "com.duckduckgo.mobile.android")
    private val USER = Regex("user|login|e-?mail|benutzer|konto|account|kennung|vertrag|kunden", RegexOption.IGNORE_CASE)
    private val NOT = Regex("search|such|otp|totp|code|captcha|newsletter|coupon|url_bar", RegexOption.IGNORE_CASE)

    fun isNew(f: Field) = f.hints.any { it.contains("newPassword", true) } || f.html["autocomplete"]?.contains("new-password") == true
    fun isPass(f: Field): Boolean {
        val ac = f.html["autocomplete"].orEmpty()
        if (ac.contains("one-time") || ac.contains("cc-") || f.hints.any { it.contains("otp", true) || it.contains("creditCard", true) }) return false
        if (f.hints.any { it.contains("password", true) } || f.html["type"] == "password") return true
        if (f.html["type"] != null || f.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        return f.inputType and InputType.TYPE_MASK_VARIATION in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
    }
    private fun text(f: Field) = (f.html["type"] ?: "text") in setOf("text", "email", "tel") && f.inputType and InputType.TYPE_MASK_CLASS in setOf(0, InputType.TYPE_CLASS_TEXT, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_NUMBER) && !isPass(f)
    private fun sure(f: Field) = f.hints.any { it.contains("username", true) || it.contains("emailAddress", true) } || f.html["autocomplete"]?.contains("username") == true
    private fun likely(f: Field) = f.html["type"] == "email" || f.html["autocomplete"] == "email" || USER.containsMatchIn(f.label) ||
        (f.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT && f.inputType and InputType.TYPE_MASK_VARIATION in setOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS))

    fun detect(target: String, all: List<Field>): Form? {
        val pass = all.filter(::isPass)
        val texts = all.filter { text(it) && !NOT.containsMatchIn(it.label) }
        val before = if (pass.isEmpty()) texts else texts.filter { all.indexOf(it) < all.indexOf(pass[0]) }
        val user = before.firstOrNull(::sure) ?: before.lastOrNull(::likely) ?: if (pass.isEmpty()) null else before.lastOrNull()
        return if (pass.isEmpty() && user == null) null else Form(target, user, pass)
    }

    fun parse(s: AssistStructure): Form? {
        val pkg = s.activityComponent.packageName; val browser = pkg in BROWSERS
        val groups = LinkedHashMap<String, MutableList<Field>>() // je Webseite getrennt: eingebettete fremde Rahmen bleiben fremd
        fun walk(n: AssistStructure.ViewNode, web: String?) {
            val here = if (browser && !n.webDomain.isNullOrEmpty()) "${n.webScheme ?: "https"}://${n.webDomain}" else web
            val html = n.htmlInfo?.attributes.orEmpty().associate { it.first.lowercase() to it.second.lowercase() }
            if (n.autofillId != null && n.visibility == View.VISIBLE && (n.autofillType == View.AUTOFILL_TYPE_TEXT || n.htmlInfo?.tag == "input") && !(browser && here == null)) {
                val label = listOfNotNull(n.idEntry, n.hint, html["name"], html["id"], html["label"], html["placeholder"]).joinToString(" ")
                groups.getOrPut(here ?: (Match.APP + pkg)) { mutableListOf() } += Field(n.autofillId, n.autofillHints.orEmpty().toList(), html, n.inputType, label, n.isFocused, n.autofillValue?.takeIf { it.isText }?.textValue?.toString())
            }
            for (i in 0 until n.childCount) walk(n.getChildAt(i), here)
        }
        for (i in 0 until s.windowNodeCount) walk(s.getWindowNodeAt(i).rootViewNode, null)
        val forms = groups.mapNotNull { (t, f) -> detect(t, f)?.to(f) }
        return (forms.firstOrNull { (_, f) -> f.any { it.focused } } ?: forms.singleOrNull())?.first
    }
}
