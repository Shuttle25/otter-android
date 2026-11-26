package app.ottermsg.feature.location

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.location.Fix
import app.ottermsg.core.data.location.LocationCodec
import app.ottermsg.core.data.location.LocationSender
import app.ottermsg.core.data.location.PositionSource
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.LiveLocationEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/**
 * Starts (or nudges) the app's live-location foreground service after a live share started or one stopped. False: Android
 * refused it (no permission, app not visible) and every own share was already stopped — tell the user. Bound in `:app`.
 */
fun interface LiveLocationStarter { suspend fun start(): Boolean }

/** «Остановить» on the chat's sharing strip: stops one own share and nudges the service (bound in `:app`). */
fun interface LiveShareStopper {
    suspend fun stop(shareId: ByteArray)
    companion object { val NONE = LiveShareStopper {} }
}

/** The message the live map was opened from (a bubble tap): its point, focused on the map. */
data class FocusUi(val id: String, val point: GeoPoint, val accuracyM: Int)

/**
 * The picker's state. [position] is the device's fix; [point] is the place under the map's centre pin. [deniedForGood]:
 * Android no longer shows its dialog (only the app's settings page can grant it). [noFix]: permission granted but no
 * position came (location turned off).
 */
data class PickerUi(
    val permission: Boolean = false, val locating: Boolean = false, val position: Fix? = null, val point: GeoPoint? = null,
    val busy: Boolean = false, val deniedForGood: Boolean = false, val noFix: Boolean = false,
)

/** One share on the live map. [staleSince] = «HH:mm» of the last update of an open-ended share silent > 15 min. */
data class ShareUi(val id: ByteArray, val name: String, val point: GeoPoint, val accuracyM: Int, val own: Boolean,
                   val staleSince: String?)

/** Pure mapping, testable without a clock or a database. */
object LiveShareMapping {
    const val STALE_MS = 15 * 60_000L
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

    fun ui(e: LiveLocationEntity, name: String, now: Long, zone: ZoneId): ShareUi {
        val stale = e.liveUntilMs == Long.MAX_VALUE && now - e.updatedMs > STALE_MS
        return ShareUi(e.messageId, name, GeoPoint.e7(e.latE7, e.lonE7), e.accuracyM, e.outgoing,
            if (stale) hhmm.format(Instant.ofEpochMilli(e.updatedMs).atZone(zone)) else null)
    }
}

sealed interface LocationEvent {
    data object Done : LocationEvent
    data object LiveRefused : LocationEvent
}

/** Picker and live map of one conversation (D140, D142, D144). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LocationViewModel @Inject constructor(
    state: SavedStateHandle, private val positions: PositionSource, private val sender: LocationSender,
    private val db: OtterDatabase, private val clock: Clock, private val starter: LiveLocationStarter,
) : ViewModel() {
    private val cid: Long = checkNotNull(state[ARG_CID])
    private val _picker = MutableStateFlow(PickerUi())
    val picker: StateFlow<PickerUi> = _picker.asStateFlow()
    private val _events = MutableSharedFlow<LocationEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<LocationEvent> = _events

    /** Active shares, re-read every 30 s so ended shares drop off and «Нет обновлений» appears on time. */
    val shares: StateFlow<List<ShareUi>> = flow { while (true) { emit(clock.now()); delay(30_000) } }
        .flatMapLatest { now -> db.liveLocationDao().observeActive(cid, now).map { list -> now to list } }
        .map { (now, list) -> list.map { LiveShareMapping.ui(it, name(it), now, ZoneId.systemDefault()) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The tapped bubble's message (hex id in the route), if it is a location in this conversation. A live share (also
     * one that ended, or ends while the map is open) is focused on its last position, as its bubble shows it.
     */
    val focus: StateFlow<FocusUi?> = flow {
        val hex = state.get<String>(ARG_FOCUS)?.takeIf { it.length == 32 && it.all { c -> c in "0123456789abcdef" } }
        val id = hex?.chunked(2)?.map { b -> b.toInt(16).toByte() }?.toByteArray()
        emit(id?.let { db.messageDao().byMessageId(it) })
    }.flatMapLatest { m ->
        if (m == null) flowOf(null)
        else db.liveLocationDao().observe(m.messageId).map { row -> LocationMapping.focus(m, row, cid) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Own shares get «Вы» on screen; a member's share their contact name. */
    private suspend fun name(e: LiveLocationEntity): String =
        if (e.outgoing) "" else db.contactDao().get(e.senderId)?.displayName.orEmpty()

    /** Permission answered (precise or approximate is fine); granted → find the position. */
    fun onPermission(granted: Boolean, deniedForGood: Boolean = false) {
        _picker.update { it.copy(permission = granted, deniedForGood = !granted && deniedForGood) }
        if (granted && _picker.value.position == null) locate()
    }

    /** Finds the position (again: «Повторить» after turning location on). */
    fun locate() {
        if (_picker.value.locating || !_picker.value.permission) return
        _picker.update { it.copy(locating = true, noFix = false) }
        viewModelScope.launch {
            val fix = try { positions.current() } catch (e: SecurityException) { null }
            _picker.update { it.copy(locating = false, position = fix ?: it.position, noFix = fix == null && it.position == null) }
        }
    }

    fun onCenter(p: GeoPoint) = _picker.update { it.copy(point = p) }

    fun sendCurrent() = act { fix -> sender.sendPin(cid, fix); true }

    fun sendPoint() {
        val p = _picker.value.point ?: return
        launchBusy { sender.sendPin(cid, Fix(LocationCodec.toE7(p.lat), LocationCodec.toE7(p.lon), 0, fixMs = clock.now())); true }
    }

    fun startLive(periodS: Int) = act { fix ->
        if (sender.startLive(cid, fix, periodS) == null) return@act true // read-only group: nothing started
        if (!starter.start()) { _events.tryEmit(LocationEvent.LiveRefused); false } else true
    }

    /** «Остановить» on our share; the service re-checks and stops once no share of ours is left. */
    fun stop(shareId: ByteArray) {
        viewModelScope.launch { sender.stop(shareId); starter.start() }
    }

    private fun act(block: suspend (Fix) -> Boolean) {
        val fix = _picker.value.position ?: return
        launchBusy { block(fix) }
    }

    private fun launchBusy(block: suspend () -> Boolean) {
        if (_picker.value.busy) return
        _picker.update { it.copy(busy = true) }
        viewModelScope.launch {
            val done = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            _picker.update { it.copy(busy = false) }
            if (done) _events.tryEmit(LocationEvent.Done)
        }
    }

    companion object { const val ARG_CID = "cid"; const val ARG_FOCUS = "focus" }
}
