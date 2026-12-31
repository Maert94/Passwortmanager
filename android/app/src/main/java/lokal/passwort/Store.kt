package lokal.passwort

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

fun seal(key: SecretKey, data: ByteArray, aad: String): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key); updateAAD(aad.toByteArray()); iv + doFinal(data) }
fun unseal(key: SecretKey, data: ByteArray, aad: String): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12)); updateAAD(aad.toByteArray()); doFinal(data, 12, data.size - 12) }

/**
 * Alles auf dem Handy ist mit einem Zufallsschluessel verschluesselt. Diesen gibt nur der Sicherheitschip
 * frei, und nur direkt nach einer erfolgreichen Fingerabdruck-Pruefung. Darunter liegen der KDBX-Tresor und
 * dessen langer Code. Erst danach prueft die App den Zahlencode, mit hoechstens 5 Versuchen (siehe Login.kt).
 * Der Zahlencode verlaesst sich also auf den Chip: ausserhalb des Handys nuetzt er niemandem.
 */
class Store(ctx: Context) {
    private val dir = ctx.noBackupFilesDir
    private val keyFile = AtomicFile(File(dir, "key.bin"))
    private val codeFile = AtomicFile(File(dir, "code.bin"))
    private val vaultFile = AtomicFile(File(dir, "vault.bin"))
    val exists get() = keyFile.baseFile.exists() && vaultFile.baseFile.exists()

    /** Neuer Schluessel im Sicherheitschip; der Cipher muss vom Fingerabdruck freigegeben werden. */
    fun cipherForNew(): Cipher {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
            .setUserAuthenticationRequired(true)
            // Ein weiterer eigener Finger soll den Tresor nicht unlesbar machen; der Code bleibt ohnehin noetig.
            .setInvalidatedByBiometricEnrollment(false).build()
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(spec); generateKey() }
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
    }
    fun cipherForUnlock(): Cipher {
        val key = KeyStore.getInstance("AndroidKeyStore").run { load(null); getKey(ALIAS, null) } as SecretKey? ?: throw java.security.UnrecoverableKeyException()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, keyFile.readFully(), 0, 12)) }
    }
    fun createDataKey(authed: Cipher): SecretKey {
        val dk = ByteArray(32).also { SecureRandom().nextBytes(it) }
        write(keyFile, authed.iv + authed.doFinal(dk))
        return SecretKeySpec(dk, "AES")
    }
    fun dataKey(authed: Cipher): SecretKey { val b = keyFile.readFully(); return SecretKeySpec(authed.doFinal(b, 12, b.size - 12), "AES") }
    /** Langer Code des Tresors; fehlt nur nach dem Update von Version 1.1. */
    fun code(dk: SecretKey): String? = if (codeFile.baseFile.exists()) String(unseal(dk, codeFile.readFully(), "lpm-code-v1")) else null
    fun writeCode(dk: SecretKey, code: String) = write(codeFile, seal(dk, code.toByteArray(), "lpm-code-v1"))
    val hasCode get() = codeFile.baseFile.exists()
    fun read(dk: SecretKey) = unseal(dk, vaultFile.readFully(), AAD)
    fun write(dk: SecretKey, kdbx: ByteArray) = write(vaultFile, seal(dk, kdbx, AAD))
    private fun write(f: AtomicFile, b: ByteArray) { val o = f.startWrite(); try { o.write(b); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o); throw e } }
    fun delete() { codeFile.delete(); vaultFile.delete(); keyFile.delete(); runCatching { KeyStore.getInstance("AndroidKeyStore").run { load(null); deleteEntry(ALIAS) } } }
    private companion object { const val ALIAS = "tresor"; const val AAD = "lpm-vault-v1" }
}
