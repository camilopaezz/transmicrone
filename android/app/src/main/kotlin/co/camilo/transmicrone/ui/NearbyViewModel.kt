package co.camilo.transmicrone.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import co.camilo.transmicrone.data.catalog.CatalogRepository
import co.camilo.transmicrone.data.location.LocationResult
import co.camilo.transmicrone.data.location.LocationSource
import co.camilo.transmicrone.di.AppContainer
import co.camilo.transmicrone.domain.APPROXIMATE_ACCURACY_METERS
import co.camilo.transmicrone.domain.NearbyPlaces
import co.camilo.transmicrone.domain.PlaceKind
import co.camilo.transmicrone.domain.nearbyRadius
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class NearbyFailure {
    /** Denied this time; Android can still ask again. */
    PERMISSION_DENIED,
    /** Android no longer shows the dialog; only the app's settings can grant it. */
    PERMISSION_BLOCKED,
    LOCATION_OFF,
    NO_FIX,
    NOTHING_NEARBY,
    CATALOG_UNAVAILABLE,
}

sealed interface NearbyState {
    data object Idle : NearbyState
    data object Locating : NearbyState
    data class Found(val places: NearbyPlaces, val approximate: Boolean) : NearbyState
    data class Failed(val reason: NearbyFailure) : NearbyState
}

/**
 * Nearby places for one rider request at a time. The position lives only inside [find];
 * the state keeps the matching places and is cleared when the rider returns home.
 */
class NearbyViewModel(
    private val catalog: CatalogRepository,
    private val location: LocationSource,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow<NearbyState>(NearbyState.Idle)
    val state: StateFlow<NearbyState> = _state
    /** The system the rider narrowed the results to, or null for both. */
    private val _filter = MutableStateFlow<PlaceKind?>(null)
    val filter: StateFlow<PlaceKind?> = _filter
    private var job: Job? = null

    /** Call only after a tap, with location permission granted. */
    fun locate() {
        if (job?.isActive == true) return
        _state.value = NearbyState.Locating
        job = viewModelScope.launch { _state.value = find() }
    }

    fun onPermissionResult(granted: Collection<Boolean>, canAskAgain: Boolean) {
        when {
            granted.any { it } -> locate()
            // An interrupted request reports nothing, which is not a refusal.
            granted.isEmpty() -> Unit
            else -> _state.value = NearbyState.Failed(
                if (canAskAgain) NearbyFailure.PERMISSION_DENIED else NearbyFailure.PERMISSION_BLOCKED)
        }
    }

    /** Leaving the app ends a request in progress, so location is only used in the foreground. */
    fun cancelRequest() {
        if (job?.isActive == true) reset()
    }

    fun setFilter(kind: PlaceKind?) { _filter.value = kind }

    fun clear() {
        reset()
        _filter.value = null
    }

    private fun reset() {
        job?.cancel()
        job = null
        _state.value = NearbyState.Idle
    }

    private suspend fun find(): NearbyState {
        val fix = when (val result = withTimeoutOrNull(TIMEOUT_MS) { location.current() } ?: LocationResult.NoFix) {
            is LocationResult.Fix -> result
            LocationResult.NoPermission -> return NearbyState.Failed(NearbyFailure.PERMISSION_DENIED)
            LocationResult.TurnedOff -> return NearbyState.Failed(NearbyFailure.LOCATION_OFF)
            LocationResult.NoFix -> return NearbyState.Failed(NearbyFailure.NO_FIX)
        }
        val places = try {
            withContext(compute) { catalog.nearby(fix.coordinates, nearbyRadius(fix.accuracyMeters)) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return NearbyState.Failed(NearbyFailure.CATALOG_UNAVAILABLE)
        }
        return if (places.stations.isEmpty() && places.stops.isEmpty()) NearbyState.Failed(NearbyFailure.NOTHING_NEARBY)
        else NearbyState.Found(places, approximate = fix.accuracyMeters > APPROXIMATE_ACCURACY_METERS)
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            NearbyViewModel(container.catalog, container.location) as T
    }

    companion object {
        const val TIMEOUT_MS = 15_000L
    }
}
