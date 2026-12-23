package co.camilo.transmicrone.ui.search

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.R
import co.camilo.transmicrone.domain.*
import co.camilo.transmicrone.ui.Freshness
import co.camilo.transmicrone.ui.StopArrivals
import co.camilo.transmicrone.ui.board.ArrivalRow
import co.camilo.transmicrone.ui.board.ArrivalSkeleton
import co.camilo.transmicrone.ui.board.EmptyArrivalsCard
import co.camilo.transmicrone.ui.common.FloatingControlSurface
import co.camilo.transmicrone.ui.common.FreshnessLine
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val SheetMaxWidth = 640.dp
private val DismissVelocity = 125.dp
private const val DismissFraction = .3f

/**
 * One-off arrivals for the route stop the rider opened. It is part of the screen rather than a modal window,
 * so the route above it still scrolls and another stop can be tapped to compare. Being in the same window also
 * lets its glass blur the route; [blurred] is false where the window is too short for that.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StopArrivalsSheet(
    open: StopArrivals?, stopName: String, stopDetails: String, maxHeight: Dp, blurred: Boolean,
    onClose: () -> Unit, onRefresh: () -> Unit, onPlace: (Place) -> Unit, onHeight: (Int) -> Unit,
    onCovering: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Fraction of the sheet below the screen edge. Returning to an open sheet shows it in place.
    val hidden = remember { Animatable(if (open != null) 0f else 1f).apply { updateBounds(0f, 1f) } }
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(open != null) {
        if (open == null) onCovering(false)
        hidden.animateTo(if (open != null) 0f else 1f, spec)
    }
    // Watches the position, not the animation, because a drag can finish opening the sheet instead.
    LaunchedEffect(open != null) {
        if (open == null) return@LaunchedEffect
        snapshotFlow { hidden.value }.first { it == 0f }
        onCovering(true)
    }
    // The last stop stays readable while the sheet slides away.
    var last by remember { mutableStateOf(open?.let { Triple(it, stopName, stopDetails) }) }
    if (open != null) last = Triple(open, stopName, stopDetails)
    val present by remember { derivedStateOf { hidden.value < 1f } }
    val (shown, name, details) = last ?: return
    if (open == null && !present) return

    val scope = rememberCoroutineScope()
    val latestOnClose by rememberUpdatedState(onClose)
    val density = LocalDensity.current
    var height by remember { mutableIntStateOf(0) }
    var answeredHeight by remember { mutableIntStateOf(0) }
    val loading = shown.freshness == Freshness.Loading
    // Another stop starts at its first bus; a refresh keeps the place.
    val scroll = key(shown.serviceKey, shown.catalogId, shown.stopIndex) { rememberScrollState() }
    fun dragBy(delta: Float) {
        if (height > 0) scope.launch { hidden.snapTo((hidden.value + delta / height).coerceIn(0f, 1f)) }
    }
    suspend fun settle(velocity: Float) {
        if (hidden.value > DismissFraction || velocity > with(density) { DismissVelocity.toPx() }) latestOnClose()
        else hidden.animateTo(0f, spec)
    }
    // Pulling down on the cards moves the sheet once they are at their top.
    val pullFromContent = remember(scroll) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0f || hidden.value <= 0f) return Offset.Zero
                val used = available.y.coerceAtLeast(-hidden.value * height)
                dragBy(used)
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                dragBy(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (hidden.value <= 0f) return Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }
    val bottomInset = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom)
    FloatingControlSurface(
        modifier.widthIn(max = SheetMaxWidth).fillMaxWidth()
            // Placement, not a layer translation, so the blur follows the sheet as it moves.
            .layout { measurable, constraints ->
                val sheet = measurable.measure(constraints)
                layout(sheet.width, sheet.height) { sheet.place(0, (hidden.value * sheet.height).roundToInt()) }
            }
            .draggable(
                rememberDraggableState(::dragBy),
                Orientation.Vertical,
                onDragStopped = { velocity -> settle(velocity) },
            )
            .semantics { paneTitle = name }
            .testTag("stop-arrivals"),
        shape = BottomSheetDefaults.ExpandedShape, blurred = blurred,
        // Lower than the arrival cards, which use surfaceContainerHigh.
        fill = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
                .heightIn(max = maxHeight)
                // Hold the previous answer's height so comparing stops does not make the sheet jump.
                .heightIn(min = with(density) { (if (loading) answeredHeight else 0).toDp() })
                .onSizeChanged {
                    height = it.height
                    if (!loading) answeredHeight = it.height
                    onHeight(it.height)
                },
        ) {
            val closeLabel = stringResource(R.string.stop_arrivals_hide)
            Box(Modifier.fillMaxWidth().clickable(onClickLabel = closeLabel, role = Role.Button, onClick = onClose)
                .semantics { contentDescription = closeLabel }, contentAlignment = Alignment.Center) {
                BottomSheetDefaults.DragHandle(Modifier.clearAndSetSemantics {})
            }
            Column(Modifier.weight(1f, fill = false).nestedScroll(pullFromContent).verticalScroll(scroll, enabled = scroll.maxValue > 0)
                .padding(horizontal = 20.dp).windowInsetsPadding(bottomInset).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = MaterialTheme.typography.titleLarge)
                    if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StopArrivalsContent(shown, onRefresh) { onPlace(shown.place) }
            }
        }
    }
}

/** Uses the home board's cards, so a bus looks the same wherever the rider meets it. */
@Composable
private fun StopArrivalsContent(open: StopArrivals, onRefresh: () -> Unit, onPlace: () -> Unit) {
    val now by produceState(Instant.now(), open) {
        while (true) { value = Instant.now(); delay(5_000) }
    }
    val freshness = open.freshness
    val failed = freshness is Freshness.Failed || freshness is Freshness.FailedCached
    val arrivals = open.service.arrivals
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.stop_arrivals_title), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() })
            if (freshness == Freshness.Loading) Text(stringResource(R.string.stop_arrivals_loading),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else FreshnessLine(freshness)
        }
        // A failure offers a labelled retry below instead.
        if (!failed && freshness != Freshness.Unsupported) {
            FilledTonalIconButton(onClick = onRefresh, enabled = !open.pending, modifier = Modifier.size(48.dp)) {
                if (open.pending) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, stringResource(R.string.stop_arrivals_refresh))
            }
        }
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            arrivals.isNotEmpty() -> arrivals.forEach { ArrivalRow(it, now, open.service.selection.color ?: it.colorRuta) }
            freshness == Freshness.Loading -> repeat(2) { ArrivalSkeleton(active = true) }
            // A previous empty answer stays readable while it refreshes or fails.
            open.service.cached != null -> EmptyArrivalsCard(stringResource(R.string.arrivals_empty))
        }
    }
    if (arrivals.isNotEmpty()) Text(stringResource(R.string.unofficial_notice), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (failed) FilledTonalButton(onClick = onRefresh, enabled = !open.pending, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.retry_refresh))
        }
        TextButton(onClick = onPlace, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (open.place.kind == PlaceKind.ESTACION)
                R.string.stop_arrivals_open_station else R.string.stop_arrivals_open_stop))
        }
    }
}
