package ps.mgtik.hotspot.data.connection

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import ps.mgtik.hotspot.domain.repository.IAuthRepository

data class CloudLink(val serverReachable: Boolean?, val pendingWrites: Boolean)

/**
 * حالة Firestore من بيانات وصفية لوثيقة يراقبها التطبيق أصلاً (settings/router_config):
 * لا قراءات إضافية تُذكر، ولا اختبار اتصال دوري.
 */
@Singleton
class CloudStateMonitor @Inject constructor(
    private val firestore: FirebaseFirestore,
    private val auth: IAuthRepository
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun link(): Flow<CloudLink> = auth.sessionState
        .map { it.isAuthenticated }
        .distinctUntilChanged()
        .flatMapLatest { signedIn -> if (signedIn) metadata() else flowOf(CloudLink(null, false)) }
        // أول لقطة تأتي من الكاش قبل وصول الخادم: لا نعلن الانقطاع إلا إن استمر
        .transformLatest {
            if (it.serverReachable == false) delay(OFFLINE_GRACE_MS)
            emit(it)
        }
        .distinctUntilChanged()

    private fun metadata(): Flow<CloudLink> = callbackFlow {
        val registration = firestore.collection("settings").document("router_config")
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) close(error)
                else if (snapshot != null) {
                    trySend(CloudLink(!snapshot.metadata.isFromCache, snapshot.metadata.hasPendingWrites()))
                }
            }
        awaitClose { registration.remove() }
    }.catch { emit(CloudLink(null, false)) }

    private companion object { const val OFFLINE_GRACE_MS = 5_000L }
}
