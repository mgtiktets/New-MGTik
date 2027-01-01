package ps.mgtik.hotspot.data.governance

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.Binds
import dagger.Module
import dagger.Provides
import androidx.room.Room
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.domain.governance.config.SecretFingerprinter
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.inject.Inject
import javax.inject.Singleton

/** HMAC-SHA256 بمفتاح لا يغادر Keystore. فقدان المفتاح (إعادة تثبيت) يغيّر البصمات. */
@Singleton
class KeystoreSecretFingerprinter @Inject constructor() : SecretFingerprinter {
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
            .apply { init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).build()) }
            .generateKey()
    }

    override fun fingerprint(value: String): String =
        Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private companion object { const val ALIAS = "mgtik_governance_fingerprint" }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class GovernanceModule {
    @Binds abstract fun fingerprinter(impl: KeystoreSecretFingerprinter): SecretFingerprinter

    companion object {
        @Provides @Singleton
        fun database(@ApplicationContext context: Context): MgtikGovernanceDatabase =
            Room.databaseBuilder(context, MgtikGovernanceDatabase::class.java, "mgtik_governance.db").addMigrations(GOVERNANCE_MIGRATION_1_2, GOVERNANCE_MIGRATION_2_3).build()

        @Provides fun snapshotDao(database: MgtikGovernanceDatabase): SnapshotDao = database.snapshots()

        @Provides fun changeDao(database: MgtikGovernanceDatabase): ChangeDao = database.changes()

        @Provides fun reportDao(database: MgtikGovernanceDatabase): ReportDao = database.reports()

        @Provides fun writeEvidenceDao(database: ps.mgtik.hotspot.ops.data.MgtikOpsDatabase): WriteEvidenceDao = database.writeEvidenceDao()
    }
}
