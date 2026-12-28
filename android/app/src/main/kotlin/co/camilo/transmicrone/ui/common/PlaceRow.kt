package co.camilo.transmicrone.ui.common

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.R
import co.camilo.transmicrone.domain.Place
import co.camilo.transmicrone.domain.PlaceKind
import co.camilo.transmicrone.ui.theme.systemColors

/** An articulated bus seen from the side for TransMilenio, a bus seen from the front for SITP. */
@Composable
internal fun placeKindIcon(kind: PlaceKind): ImageVector =
    if (kind == PlaceKind.ESTACION) ImageVector.vectorResource(R.drawable.ic_articulated_bus) else Icons.Default.DirectionsBus

/**
 * The mark of each system: a solid rounded square for TransMilenio, a tonal circle for SITP.
 * Decorative: [placeKindText] says the same in words wherever this appears.
 */
@Composable
internal fun PlaceKindBadge(kind: PlaceKind, modifier: Modifier = Modifier) {
    val station = kind == PlaceKind.ESTACION
    val colors = systemColors(kind)
    Surface(
        modifier.size(40.dp),
        shape = if (station) MaterialTheme.shapes.extraSmall else CircleShape,
        color = colors.badge,
        contentColor = colors.onBadge,
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(placeKindIcon(kind), null, Modifier.size(24.dp)) }
    }
}

/** `Estación TransMilenio · Soacha`, with the system in its own color and weight. */
@Composable
internal fun placeKindText(kind: PlaceKind, vararg details: String?) = buildAnnotatedString {
    withStyle(SpanStyle(color = systemColors(kind).label, fontWeight = FontWeight.Medium)) {
        append(stringResource(if (kind == PlaceKind.ESTACION) R.string.place_station else R.string.place_stop))
    }
    details.forEach { if (!it.isNullOrBlank()) append(" · $it") }
}

/** Heading above the places of one system, in nearby and search results. */
@Composable
internal fun PlaceGroupTitle(kind: PlaceKind) {
    Text(stringResource(if (kind == PlaceKind.ESTACION) R.string.search_stations else R.string.search_stops),
        Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium)
}

/**
 * One station or stop in any list of places. [code] shows the place code in the details line.
 * [leadWithAddress] tells stops with the same name apart. A station keeps its name as the title,
 * because its address is only its trunk line.
 */
@Composable
internal fun PlaceRow(
    place: Place, onClick: () -> Unit, modifier: Modifier = Modifier,
    leadWithAddress: Boolean = false, code: String? = null, distance: String? = null,
) {
    val address = place.disambiguator?.takeIf { it.isNotBlank() }
    val useAddress = leadWithAddress && place.kind == PlaceKind.PARADERO && address != null
    Surface(onClick = onClick, modifier = modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            PlaceKindBadge(place.kind)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (useAddress) address.orEmpty() else place.name, style = MaterialTheme.typography.titleMedium)
                Text(placeKindText(place.kind, if (useAddress) place.name else address, code),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Neutral, so it does not read as either system's color.
                if (distance != null) Text(distance, style = MaterialTheme.typography.labelLarge)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
