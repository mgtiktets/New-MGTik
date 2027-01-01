package ps.mgtik.hotspot.data.dbbackup

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * مفتاح AES-256 داخل Android Keystore (لا يخرج من الجهاز ولا يُنسخ احتياطياً). IV عشوائي لكل مقطع يولّده [ChunkedAead]
 * لذلك setRandomizedEncryptionRequired(false) (وإلا يرفض Keystore الـ IV المُمرَّر). حذف بيانات التطبيق يفقد المفتاح والملفات معاً.
 */
object VaultKey {
    private const val ALIAS = "mgtik_um_backup_vault_v1"

    @Synchronized
    fun get(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(false)
                .build()
        )
        return gen.generateKey()
    }
}
