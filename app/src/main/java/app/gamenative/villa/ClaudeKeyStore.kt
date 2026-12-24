package app.gamenative.villa

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import timber.log.Timber
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** La chiave API di Claude, cifrata con una chiave che non esce dal chip di sicurezza del telefono. */
object ClaudeKeyStore {

    private const val PREFS = "villa_claude"
    private const val VALUE = "api_key"
    private const val ALIAS = "villa_claude_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    val present = mutableStateOf(false)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        present.value = prefs(context).contains(VALUE)
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    fun save(context: Context, key: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        val encrypted = cipher.iv + cipher.doFinal(key.trim().toByteArray())
        prefs(context).edit { putString(VALUE, cipher.iv.size.toString() + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)) }
        present.value = true
    }

    fun clear(context: Context) {
        prefs(context).edit { remove(VALUE) }
        present.value = false
    }

    fun read(context: Context): String? {
        val stored = prefs(context).getString(VALUE, null) ?: return null
        return try {
            val ivSize = stored.substringBefore(':').toInt()
            val bytes = Base64.decode(stored.substringAfter(':'), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, ivSize))
            }
            String(cipher.doFinal(bytes, ivSize, bytes.size - ivSize))
        } catch (e: Exception) {
            Timber.tag("ClaudeKeyStore").e("The saved key cannot be read: ${e.javaClass.simpleName}")
            null
        }
    }
}
