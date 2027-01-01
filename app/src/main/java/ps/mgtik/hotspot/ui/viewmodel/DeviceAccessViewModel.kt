package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.access.*
import ps.mgtik.hotspot.domain.access.*
import javax.inject.Inject

data class AccessState(
    val busy: Boolean = false,
    val scan: AccessScan? = null,
    val error: String? = null,
    val refused: List<BlockOutcome> = emptyList()
)

data class BlockForm(
    val type: BlockType, val services: List<String>, val minutes: Long, val until: Long?,
    val reason: String, val note: String, val origin: String
)

@HiltViewModel
class DeviceAccessViewModel @Inject constructor(
    database: MgtikAccessDatabase,
    private val router: AccessRouter
) : ViewModel() {
    private val dao = database.dao()
    val devices = dao.devices().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<DacDeviceEntity>())
    val blocks = dao.blocks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<DacBlockEntity>())
    val log = dao.log().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<DacLogEntity>())

    private val _state = MutableStateFlow(AccessState())
    val state = _state.asStateFlow()
    private val lock = Mutex()

    init { scan() }

    private fun onRouter(block: suspend () -> Unit) {
        viewModelScope.launch {
            lock.withLock {
                _state.update { it.copy(busy = true, error = null) }
                try { block() } finally { _state.update { it.copy(busy = false) } }
            }
        }
    }

    private fun <T> AppResult<T>.orReport(): T? = when (this) {
        is AppResult.Success -> data
        is AppResult.Error -> { _state.update { it.copy(error = error.message) }; null }
        is AppResult.Loading -> null
    }

    fun scan() = onRouter { refresh() }

    private suspend fun refresh() {
        val scan = router.scan().orReport() ?: return
        _state.update { it.copy(scan = scan) }
        val now = System.currentTimeMillis()
        scan.devices.forEach { d ->
            val old = dao.device(d.mac)
            dao.saveDevice(DacDeviceEntity(
                d.mac, old?.alias, d.name ?: old?.name, d.ip ?: old?.ip, d.username ?: old?.username,
                if (d.username != null) (if (d.userManager) "USER_MANAGER" else "HOTSPOT") else old?.userSource,
                old?.firstSeenMs ?: now, now
            ))
        }
        // انتهى على الراوتر: يُسجَّل ويُزال من المطلوب
        val onRouter = scan.blocks.map { it.key }.toSet()
        dao.blocks().first().filter { it.expires in 1..scan.routerNow && it.deviceKey !in onRouter }.forEach {
            dao.deleteBlock(it.deviceKey)
            dao.insertLog(DacLogEntity(atMs = now, kind = "EXPIRE", deviceKey = it.deviceKey, type = it.type, reason = it.reason))
        }
    }

    fun block(targets: List<BlockTarget>, form: BlockForm) = onRouter {
        _state.update { it.copy(refused = emptyList()) }
        val outcomes = router.block(targets, form.type, form.services, form.minutes, form.until) { o ->
            val now = System.currentTimeMillis()
            dao.saveBlock(DacBlockEntity(
                o.target.key, o.target.mac, o.target.ip, form.type.name, form.services.joinToString(","),
                form.reason, form.note, form.origin, now, o.expires
            ))
            dao.insertLog(DacLogEntity(atMs = now, kind = "BLOCK", deviceKey = o.target.key, type = form.type.name, reason = form.reason))
        }.orReport()
        if (outcomes != null) _state.update { s -> s.copy(refused = outcomes.filter { it.refusal != null }) }
        // حتى عند الفشل: قد تكون أجهزة قبل الفاشل حُظرت فعلاً
        val error = _state.value.error
        refresh()
        if (error != null) _state.update { it.copy(error = error) }
    }

    fun unblock(keys: List<String>) = onRouter {
        keys.forEach { key ->
            if (router.unblock(key).orReport() != null) {
                dao.deleteBlock(key)
                dao.insertLog(DacLogEntity(atMs = System.currentTimeMillis(), kind = "UNBLOCK", deviceKey = key, type = "", reason = ""))
            }
        }
        refresh()
    }

    fun rename(mac: String, alias: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val old = dao.device(mac) ?: DacDeviceEntity(mac, null, null, null, null, null, now, now)
            dao.saveDevice(old.copy(alias = alias.trim().ifEmpty { null }))
        }
    }
}
