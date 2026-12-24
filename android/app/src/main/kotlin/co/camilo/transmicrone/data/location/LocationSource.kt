package co.camilo.transmicrone.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import co.camilo.transmicrone.domain.Coordinates
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Either one is enough. Android asks the rider to choose between precise and approximate. */
val LocationPermissions = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
)

fun Context.hasLocationPermission(): Boolean = LocationPermissions.any(::isGranted)

private fun Context.isGranted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

sealed interface LocationResult {
    data class Fix(val coordinates: Coordinates, val accuracyMeters: Double) : LocationResult
    data object NoPermission : LocationResult
    data object TurnedOff : LocationResult
    data object NoFix : LocationResult
}

/** One location per call. Callers must not store, log or send the result. */
fun interface LocationSource {
    suspend fun current(): LocationResult
}

/** Android's own location service. Cancelling the call stops the request. */
class PlatformLocationSource(private val context: Context) : LocationSource {
    override suspend fun current(): LocationResult {
        if (!context.hasLocationPermission()) return LocationResult.NoPermission
        val manager = context.getSystemService(LocationManager::class.java) ?: return LocationResult.NoFix
        if (!LocationManagerCompat.isLocationEnabled(manager)) return LocationResult.TurnedOff
        val providers = providers(manager)
        if (providers.isEmpty()) return LocationResult.NoFix
        val location = try {
            recentApproximate(manager, providers) ?: firstFix(manager, providers)
        } catch (_: SecurityException) {
            // Permission can be revoked between the check and the request.
            return LocationResult.NoPermission
        } ?: return LocationResult.NoFix
        return LocationResult.Fix(
            Coordinates(location.latitude, location.longitude),
            if (location.hasAccuracy()) location.accuracy.toDouble() else UNKNOWN_ACCURACY_METERS,
        )
    }

    private fun providers(manager: LocationManager): List<String> {
        val enabled = manager.getProviders(true)
        return buildList {
            if (Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in enabled) add(LocationManager.FUSED_PROVIDER)
            else if (LocationManager.NETWORK_PROVIDER in enabled) add(LocationManager.NETWORK_PROVIDER)
            // The other providers may rely on Wi-Fi and cell alone and leave GPS off, so ask it too.
            // Before Android 12, GPS rejects apps that only have approximate location.
            if (LocationManager.GPS_PROVIDER in enabled && (Build.VERSION.SDK_INT >= 31 ||
                context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION))) add(LocationManager.GPS_PROVIDER)
        }
    }

    /**
     * With approximate permission only, Android holds a new request back while the provider's last
     * position is under ten minutes old, so the request would time out. Use that position instead.
     */
    @SuppressLint("MissingPermission") // current() checks it and handles a revocation.
    private fun recentApproximate(manager: LocationManager, providers: List<String>): Location? {
        if (context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val oldest = SystemClock.elapsedRealtimeNanos() - APPROXIMATE_INTERVAL_NANOS
        return providers.mapNotNull(manager::getLastKnownLocation)
            .filter { it.elapsedRealtimeNanos > oldest }
            .maxByOrNull { it.elapsedRealtimeNanos }
    }

    @SuppressLint("MissingPermission") // current() checks it and handles a revocation.
    private suspend fun firstFix(manager: LocationManager, providers: List<String>): Location? {
        // A signal keeps one listener, so each provider needs its own to be stopped.
        val requests = providers.map { it to CancellationSignal() }
        val executor = ContextCompat.getMainExecutor(context)
        try {
            return suspendCancellableCoroutine { waiting: CancellableContinuation<Location?> ->
                var pending = providers.size
                requests.forEach { (provider, cancellation) ->
                    LocationManagerCompat.getCurrentLocation(manager, provider, cancellation, executor) { location ->
                        pending--
                        if (waiting.isActive && (location != null || pending == 0)) waiting.resume(location)
                    }
                }
            }
        } finally {
            // Also stops the slower provider once one has answered.
            requests.forEach { (_, cancellation) -> cancellation.cancel() }
        }
    }

    private companion object {
        const val UNKNOWN_ACCURACY_METERS = 2_000.0
        const val APPROXIMATE_INTERVAL_NANOS = 10 * 60 * 1_000_000_000L
    }
}
