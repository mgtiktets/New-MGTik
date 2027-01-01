package ps.mgtik.hotspot.data.local.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ps.mgtik.hotspot.domain.model.UserManConfig
import ps.mgtik.hotspot.domain.model.UserManMode
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * إعداد User Manager محلي للجهاز. تُحفظ بيانات العميل/الجيل محلياً، ويُشفّر RADIUS secret بمفتاح Android Keystore
 * (لا يُكتب السر كنص صريح في SharedPreferences). تُستخدم وثيقة Firestore القديمة للترحيل الأول فقط.
 */
@Singleton
class UserManConfigLocalStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val initial = readConfig()
    private val _config = MutableStateFlow(initial.first)
    val config: StateFlow<UserManConfig?> = _config.asStateFlow()
    private var readError: Throwable? = initial.second

    fun hasStoredConfig(): Boolean = prefs.contains(KEY_MODE)
    fun loadError(): Throwable? = readError

    @Synchronized
    fun save(config: UserManConfig): Boolean = try {
        val encryptedSecret = encrypt(config.radiusSecret)
        val committed = prefs.edit()
            .putString(KEY_MODE, config.mode.name)
            .putString(KEY_CUSTOMER, config.customer)
            .putString(KEY_RADIUS_ADDRESS, config.radiusAddress)
            .putString(KEY_RADIUS_SECRET, encryptedSecret)
            .putString(KEY_NAS_NAME, config.nasName)
            .commit()
        if (committed) {
            readError = null
            _config.value = config
        }
        committed
    } catch (_: Exception) {
        false
    }

    private fun readConfig(): Pair<UserManConfig?, Throwable?> {
        if (!prefs.contains(KEY_MODE)) return null to null
        return try {
            val mode = prefs.getString(KEY_MODE, null)
                ?.let { name -> UserManMode.entries.firstOrNull { it.name == name } }
                ?: UserManMode.AUTO
            val encrypted = prefs.getString(KEY_RADIUS_SECRET, null).orEmpty()
            UserManConfig(
                mode = mode,
                customer = prefs.getString(KEY_CUSTOMER, null)?.takeIf { it.isNotBlank() } ?: UserManConfig.DEFAULT_CUSTOMER,
                radiusAddress = prefs.getString(KEY_RADIUS_ADDRESS, null)?.takeIf { it.isNotBlank() } ?: UserManConfig.DEFAULT_RADIUS_ADDRESS,
                radiusSecret = decrypt(encrypted),
                nasName = prefs.getString(KEY_NAS_NAME, null)?.takeIf { it.isNotBlank() } ?: UserManConfig.DEFAULT_NAS_NAME
            ) to null
        } catch (e: Exception) {
            null to e
        }
    }

    private fun encrypt(value: String): String {
        if (value.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        if (value.isEmpty()) return ""
        val payload = Base64.decode(value, Base64.NO_WRAP)
        require(payload.size > GCM_IV_BYTES) { "Stored User Manager secret is truncated" }
        val iv = payload.copyOfRange(0, GCM_IV_BYTES)
        val encrypted = payload.copyOfRange(GCM_IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val FILE = "mgtik_userman_local"
        const val KEY_MODE = "mode"
        const val KEY_CUSTOMER = "customer"
        const val KEY_RADIUS_ADDRESS = "radius_address"
        const val KEY_RADIUS_SECRET = "radius_secret_encrypted"
        const val KEY_NAS_NAME = "nas_name"
        const val KEY_ALIAS = "mgtik.userman.radius-secret.v1"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
