package lokal.passwort

import android.app.Activity
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.provider.Settings
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class Cancelled : Exception("")
class KeyLost : Exception("Android hat den Fingerabdruck-Schlüssel gelöscht, zum Beispiel weil die Bildschirmsperre entfernt wurde. Hol den Tresor von der Synology oder aus einer Sicherung zurück. Dafür brauchst du den Wiederherstellungscode.")

fun fingerprintProblem(a: Activity): String? {
    val m = a.getSystemService(BiometricManager::class.java)
    @Suppress("DEPRECATION") val r = if (Build.VERSION.SDK_INT >= 30) m?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) else if (Build.VERSION.SDK_INT == 29) m?.canAuthenticate() else 0
    return when (r) { 0 -> null; 11 -> "Auf diesem Handy ist noch kein Fingerabdruck eingerichtet."; else -> "Der Fingerabdruck-Sensor ist nicht verfügbar." }
}
fun openFingerprintSettings(a: Activity) = runCatching { a.startActivity(Intent(if (Build.VERSION.SDK_INT >= 30) Settings.ACTION_BIOMETRIC_ENROLL else Settings.ACTION_SECURITY_SETTINGS)) }.onFailure { a.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }

/** Der Cipher funktioniert erst, nachdem der Sicherheitschip den Fingerabdruck bestaetigt hat. */
suspend fun fingerprint(a: Activity, title: String, cipher: Cipher): Cipher = suspendCancellableCoroutine { c ->
    val stop = CancellationSignal(); c.invokeOnCancellation { stop.cancel() }
    val b = BiometricPrompt.Builder(a).setTitle(title).setNegativeButton("Abbrechen", a.mainExecutor) { _, _ -> if (c.isActive) c.resumeWithException(Cancelled()) }
    if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    b.build().authenticate(BiometricPrompt.CryptoObject(cipher), stop, a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { if (c.isActive) c.resume(r.cryptoObject!!.cipher!!) }
        override fun onAuthenticationError(code: Int, msg: CharSequence) { if (c.isActive) c.resumeWithException(if (code == 10 || code == 5) Cancelled() else IllegalStateException(msg.toString())) }
    })
}

suspend fun unlock(a: Activity, code: String, long: Boolean) {
    val cipher = try { Session.store.cipherForUnlock() } catch (_: KeyPermanentlyInvalidatedException) { throw KeyLost() } catch (_: UnrecoverableKeyException) { throw KeyLost() }
    val ok = fingerprint(a, "Tresor entsperren", cipher)
    val (v, dk) = withContext(Dispatchers.Default) { val dk = Session.store.dataKey(ok); (if (long) Session.login.withLongCode(dk, Vault.typed(code)) else Session.login.withPin(dk, code)) to dk }
    Session.open(v, dk, long)
}
/** Neuer Tresor mit Zahlencode [pin] oder von NAS, PC bzw. aus einer Sicherung uebernommener Stand ([bytes]). [typed] ist der lange Code. */
suspend fun install(a: Activity, typed: String, bytes: ByteArray?, keep: Boolean = false, pin: String? = null) {
    val code = Vault.typed(typed)
    if (Session.vault != null && bytes != null) { // offen: der Schluessel im Sicherheitschip bleibt, damit ein Abbruch nichts zerstoert
        withContext(Dispatchers.Default) { val o = Vault.open(bytes, Vault.credentials(code)); if (keep) Session.takeOver(o, code) else Session.replace(o, code) }; return
    }
    val (v, b) = withContext(Dispatchers.Default) { if (bytes != null) Vault.open(bytes, Vault.credentials(code)) to bytes else Vault.create(code).withPin(pin!!).let { it to it.bytes() } }
    val ok = fingerprint(a, "Mit Fingerabdruck schützen", Session.store.cipherForNew())
    val dk = withContext(Dispatchers.IO) { Session.store.createDataKey(ok).also { Session.store.writeCode(it, code); Session.store.write(it, b) } }
    Session.open(v, dk)
}

@Composable
fun CodeField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        trailingIcon = { TextButton({ show = !show }) { Text(if (show) "Verbergen" else "Anzeigen") } })
}

@Composable
fun Busy(text: String, enabled: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth(), onError: (Throwable) -> Unit, action: suspend () -> Unit): () -> Unit {
    var busy by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    val run = { if (!busy && enabled) { busy = true; scope.launch { try { action() } catch (e: CancellationException) { throw e } catch (e: Throwable) { onError(e) } finally { busy = false } } } }
    Button(run, modifier.heightIn(min = 50.dp), enabled = enabled && !busy) { if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(text) }
    return run
}
@Composable fun Err(s: String) { if (s.isNotEmpty()) Text(s, color = MaterialTheme.colorScheme.error) }

/** Vier Kaestchen fuer den Zahlencode. */
@Composable
fun PinField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, onFull: (() -> Unit)? = null) =
    OutlinedTextField(value, { x -> val n = x.filter { it in '0'..'9' }.take(4); val full = n.length == 4 && value.length < 4; onChange(n); if (full) onFull?.invoke() }, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), textStyle = MaterialTheme.typography.headlineMedium.copy(letterSpacing = 12.sp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done))

@Composable
fun UnlockScreen(subtitle: String? = null, onLost: (() -> Unit)? = null, onOpen: () -> Unit = {}) {
    val a = LocalActivity.current!!; val first = remember { Session.store.exists && !Session.store.hasCode }
    var code by remember { mutableStateOf("") }; var long by rememberSaveable { mutableStateOf(first) }; var err by remember { mutableStateOf("") }; var lost by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        Text("Tresor entsperren", style = MaterialTheme.typography.headlineSmall)
        Text(subtitle ?: if (first) "Einmalig nach dem Update: Gib noch einmal deinen bisherigen langen Code ein. Danach legst du 4 Zahlen fest." else if (long) "Nach dem Wiederherstellungscode und dem Fingerabdruck legst du einen neuen Zahlencode fest." else "Zuerst deine 4 Zahlen, dann dein Fingerabdruck.")
        val now by rememberUpdatedState(code); var go: () -> Unit = {}; var auto by remember { mutableIntStateOf(0) }
        if (long) CodeField(code, { code = it }, if (first) "Bisheriger Code" else "Wiederherstellungscode", onDone = { go() }) else PinField(code, { code = it }, "Zahlencode") { auto++ }
        Err(err)
        go = Busy("Weiter", if (long) code.isNotEmpty() else code.length == 4, onError = { err = it.message.orEmpty(); lost = it is KeyLost; if (it is NeedsLongCode) long = true; if (it !is Cancelled) code = "" }) { err = ""; unlock(a, now, long); code = ""; onOpen() }
        LaunchedEffect(auto) { if (auto > 0) go() }
        if (lost && onLost != null) OutlinedButton(onLost, Modifier.fillMaxWidth()) { Text("Tresor zurückholen") }
        if (!first) TextButton({ long = !long; code = ""; err = "" }) { Text(if (long) "Mit Zahlencode öffnen" else "Zahlencode vergessen?") }
        if (long && !first) Text("Oder ohne Wiederherstellungscode: Lege in den Tresor-Ordner auf der Synology eine Textdatei „Zahlencode.txt“ mit 4 neuen Zahlen. Gib diese Zahlen dann hier im Heimnetz ein.", style = MaterialTheme.typography.bodySmall)
        if (onLost != null) UpdateBox()
    }
}
