package co.camilo.transmicrone.ui.common

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.R
import co.camilo.transmicrone.domain.NearbyPlace
import co.camilo.transmicrone.domain.distanceText
import co.camilo.transmicrone.ui.NearbyFailure
import co.camilo.transmicrone.ui.NearbyState

/** The nearby action, its outcome, and one [row] per place with its distance label. */
fun LazyListScope.nearbySection(
    state: NearbyState,
    onLocate: () -> Unit,
    onOpenSettings: (NearbyFailure) -> Unit,
    row: @Composable (nearby: NearbyPlace, distance: String) -> Unit,
) {
    item(key = "nearby") {
        if (state is NearbyState.Found) NearbyHeader(state.approximate, onLocate)
        else NearbyRequest(state, onLocate, onOpenSettings)
    }
    if (state is NearbyState.Found) items(state.places, key = { "nearby:${it.place.placeId}" }) { nearby ->
        row(nearby, stringResource(
            if (state.approximate) R.string.nearby_distance_approximate else R.string.nearby_distance,
            distanceText(nearby.meters, state.approximate),
        ))
    }
}

@Composable
private fun NearbyRequest(state: NearbyState, onLocate: () -> Unit, onOpenSettings: (NearbyFailure) -> Unit) {
    val locating = state == NearbyState.Locating
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = onLocate, enabled = !locating, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            if (locating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.MyLocation, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (locating) R.string.nearby_locating else R.string.nearby_action),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (state is NearbyState.Failed) NearbyNotice(state.reason, onOpenSettings)
        else Text(stringResource(R.string.nearby_privacy), Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NearbyNotice(reason: NearbyFailure, onOpenSettings: (NearbyFailure) -> Unit) {
    val message = stringResource(when (reason) {
        NearbyFailure.PERMISSION_DENIED -> R.string.nearby_permission_denied
        NearbyFailure.PERMISSION_BLOCKED -> R.string.nearby_permission_blocked
        NearbyFailure.LOCATION_OFF -> R.string.nearby_location_off
        NearbyFailure.NO_FIX -> R.string.nearby_no_fix
        NearbyFailure.NOTHING_NEARBY -> R.string.nearby_nothing
        NearbyFailure.CATALOG_UNAVAILABLE -> R.string.nearby_catalog_unavailable
    })
    val settingsLabel = when (reason) {
        NearbyFailure.PERMISSION_BLOCKED -> R.string.nearby_open_app_settings
        NearbyFailure.LOCATION_OFF -> R.string.nearby_open_location_settings
        else -> null
    }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            if (settingsLabel != null) TextButton(onClick = { onOpenSettings(reason) },
                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
                Text(stringResource(settingsLabel))
            }
        }
    }
}

@Composable
private fun NearbyHeader(approximate: Boolean, onLocate: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.nearby_title), Modifier.weight(1f).semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            }, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onLocate, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.nearby_update))
            }
        }
        if (approximate) Text(stringResource(R.string.nearby_approximate),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
