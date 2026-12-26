package co.camilo.transmicrone.ui.common

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.R
import co.camilo.transmicrone.domain.NearbyPlace
import co.camilo.transmicrone.domain.PlaceKind
import co.camilo.transmicrone.domain.distanceText
import co.camilo.transmicrone.ui.NearbyFailure
import co.camilo.transmicrone.ui.NearbyState
import co.camilo.transmicrone.ui.theme.systemColors

/**
 * The nearby action, its outcome, and one [row] per place with its distance label. Stations come
 * first in their own group, so nearby stops never bury them.
 */
fun LazyListScope.nearbySection(
    state: NearbyState,
    filter: PlaceKind?,
    onFilter: (PlaceKind?) -> Unit,
    onLocate: () -> Unit,
    onOpenSettings: (NearbyFailure) -> Unit,
    row: @Composable (nearby: NearbyPlace, distance: String) -> Unit,
) {
    item(key = "nearby") {
        if (state is NearbyState.Found) NearbyHeader(state.approximate, onLocate)
        else NearbyRequest(state, onLocate, onOpenSettings)
    }
    if (state !is NearbyState.Found) return
    val shown = state.places.shown(filter)
    fun group(kind: PlaceKind, places: List<NearbyPlace>) {
        item(key = "nearby-group:$kind") { PlaceGroupTitle(kind) }
        items(places, key = { "nearby:${it.place.placeId}" }) { nearby ->
            row(nearby, stringResource(
                if (state.approximate) R.string.nearby_distance_approximate else R.string.nearby_distance,
                distanceText(nearby.meters, state.approximate),
            ))
        }
    }
    item(key = "nearby-filter") { NearbyFilter(filter, onFilter) }
    if (shown.stations.isNotEmpty()) group(PlaceKind.ESTACION, shown.stations)
    if (filter != PlaceKind.ESTACION) {
        group(PlaceKind.PARADERO, shown.stops)
        if (shown.stops.isEmpty()) item(key = "nearby-no-stops") {
            Text(stringResource(R.string.nearby_no_stops), Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One choice between both systems and each of them. Chips wrap at large text sizes. */
@Composable
private fun NearbyFilter(selected: PlaceKind?, onSelect: (PlaceKind?) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(null, PlaceKind.ESTACION, PlaceKind.PARADERO).forEach { kind ->
            FilterChip(
                selected = kind == selected, onClick = { onSelect(kind) }, shape = CircleShape,
                label = { Text(stringResource(when (kind) {
                    null -> R.string.nearby_filter_all
                    PlaceKind.ESTACION -> R.string.system_transmilenio
                    PlaceKind.PARADERO -> R.string.system_sitp
                })) },
                leadingIcon = {
                    val size = Modifier.size(FilterChipDefaults.IconSize)
                    when {
                        kind == selected -> Icon(Icons.Default.Check, null, size)
                        kind == null -> Icon(Icons.AutoMirrored.Filled.List, null, size)
                        else -> Icon(placeKindIcon(kind), null, size, tint = systemColors(kind).label)
                    }
                },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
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
