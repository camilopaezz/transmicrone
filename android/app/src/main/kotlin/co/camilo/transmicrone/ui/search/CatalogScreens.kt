package co.camilo.transmicrone.ui.search

import co.camilo.transmicrone.ui.common.floatingHorizontalPadding
import co.camilo.transmicrone.ui.common.FloatingScaffold
import co.camilo.transmicrone.ui.common.FloatingSearchHeader
import co.camilo.transmicrone.ui.common.FloatingScreenHeader
import co.camilo.transmicrone.ui.common.FloatingActionPanel
import co.camilo.transmicrone.ui.common.RequestFailureNotice
import co.camilo.transmicrone.ui.common.LocalScreenEntered
import co.camilo.transmicrone.ui.common.nearbySection
import co.camilo.transmicrone.ui.NearbyFailure
import co.camilo.transmicrone.ui.NearbyState

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.R
import co.camilo.transmicrone.domain.*
import co.camilo.transmicrone.ui.board.ServicioBadge
import co.camilo.transmicrone.ui.board.parseColor
import co.camilo.transmicrone.ui.common.ServiceChipSurface
import co.camilo.transmicrone.ui.RouteState
import co.camilo.transmicrone.ui.ServiceLookupState
import co.camilo.transmicrone.ui.ServiceDestinationList
import co.camilo.transmicrone.ui.StopArrivals
import co.camilo.transmicrone.ui.key

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogSearchScreen(
    query: String, results: CatalogResults, searching: Boolean, failed: Boolean,
    onQuery: (String) -> Unit, onDetails: (CatalogEntry) -> Unit, onBack: () -> Unit,
    boards: List<Board> = emptyList(),
    nearby: NearbyState = NearbyState.Idle, onNearby: () -> Unit = {}, onNearbySettings: (NearbyFailure) -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val screenEntered = LocalScreenEntered.current
    var requestedFocus by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(screenEntered) {
        if (screenEntered && !requestedFocus) {
            focus.requestFocus()
            requestedFocus = true
        }
    }
    val list = rememberLazyListState()
    FloatingScaffold(topEdgeVisible = { list.canScrollBackward }, topBar = {
        FloatingSearchHeader(query, onQuery, stringResource(R.string.catalog_search_hint), focus, onBack) { keyboard?.hide() }
    }) { insets ->
        LazyColumn(Modifier.fillMaxSize().padding(bottom = insets.calculateBottomPadding()).consumeWindowInsets(PaddingValues(bottom = insets.calculateBottomPadding())).imePadding(),
            state = list, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = insets.calculateTopPadding() + 12.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                query.isBlank() -> {
                    // Saved boards are the likeliest searches, so offer them before any typing.
                    val services = boards.flatMap { it.servicios }.distinctBy { it.painted }
                    val places = boards.distinctBy { it.placeId }
                    if (services.isNotEmpty()) item {
                        SectionTitle(stringResource(R.string.catalog_your_services))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            services.forEach { servicio ->
                                Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable { onQuery(servicio.painted) },
                                    contentAlignment = Alignment.Center) {
                                    ServiceChipSurface(parseColor(servicio.color) ?: MaterialTheme.colorScheme.primary) {
                                        Text(servicio.painted, Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                            style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                    if (places.isNotEmpty()) item {
                        SectionTitle(stringResource(R.string.catalog_your_places))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            places.forEach { board ->
                                // Boards may carry custom names; the catalog matches the place code.
                                SuggestionChip(onClick = { onQuery(board.queryParadero) }, label = { Text(board.displayName) },
                                    shape = CircleShape)
                            }
                        }
                    }
                    nearbySection(nearby, { keyboard?.hide(); onNearby() }, onNearbySettings) { item, distance ->
                        LocationRow(item.place, distance) { onDetails(CatalogEntry.Location(item.place)) }
                    }
                    if (nearby !is NearbyState.Found) item { Message(stringResource(R.string.catalog_search_example)) }
                }
                searching -> item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        Message(stringResource(R.string.searching_places))
                    }
                }
                failed -> item {
                    RequestFailureNotice(
                        title = stringResource(R.string.catalog_search_failed),
                        message = stringResource(R.string.catalog_failure_help),
                        onRetry = { onQuery(query) },
                    )
                }
                results.services.isEmpty() && results.places.isEmpty() -> item { Message(stringResource(R.string.catalog_no_results)) }
                else -> {
                    if (results.services.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.catalog_services)) }
                        items(results.services, key = { "service:${it.option.painted}\u0001${it.option.destino}" }) { entry ->
                            ServiceRow(entry.option) { keyboard?.hide(); onDetails(entry) }
                        }
                    }
                    results.places.groupBy { it.kind }.forEach { (kind, places) ->
                        item { SectionTitle(stringResource(if (kind == PlaceKind.ESTACION) R.string.search_stations else R.string.search_stops)) }
                        items(places, key = { it.placeId }) { place ->
                            LocationRow(place) { keyboard?.hide(); onDetails(CatalogEntry.Location(place)) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CatalogDetailsScreen(
    entry: CatalogEntry, onBack: () -> Unit, onPlace: (Place) -> Unit,
    onService: (ServicioOption) -> Unit, onAdd: (Place) -> Unit,
    routeState: RouteState? = null, onRetryRoute: () -> Unit = {},
    routeIndex: Int = 0, onSelectRoute: (Int) -> Unit = {},
    serviceLookup: ServiceLookupState? = null, onRetryService: () -> Unit = {},
    savedPlaceIds: Set<String> = emptySet(), stopArrivals: StopArrivals? = null,
    onOpenStop: (ServiceRoute, Int) -> Unit = { _, _ -> }, onCloseStop: () -> Unit = {},
) {
    val location = (entry as? CatalogEntry.Location)?.place
    val service = entry as? CatalogEntry.Service
    val routes = (routeState as? RouteState.Loaded)?.routes.orEmpty()
    val route = routes.getOrNull(routeIndex) ?: routes.firstOrNull()
    val openStop = stopArrivals?.takeIf { it.serviceKey == service?.option?.key() && it.catalogId == route?.catalogId }
    // A saved board's stop is the likeliest place to ask about, and long routes bury it.
    val savedStops = route?.stops.orEmpty().withIndex()
        .filter { (_, stop) -> stop.stopsHere && stop.place != null && stop.place.placeId in savedPlaceIds }
        .distinctBy { it.value.place?.placeId }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Long variants and large text stay in the list rather than consuming its viewport.
        val roomForFloating = maxHeight / maxOf(1f, LocalDensity.current.fontScale) >= 480.dp
        val pinnedDirections = service != null && routes.size == 2 && roomForFloating
        val windowHeight = maxHeight
        // Once the sheet has covered the dock, the dock and its band stop drawing blur nobody sees.
        var sheetCovers by remember { mutableStateOf(openStop != null) }
        val dockVisible = pinnedDirections && !sheetCovers
        val edgeList = rememberLazyListState()
        // Header, optional lookup message, optional saved stops, then the route title.
        val firstStopItem = 2 + (if (serviceLookup != null) 1 else 0) + (if (savedStops.isNotEmpty()) 1 else 0)
        var shortcutTarget by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(shortcutTarget, openStop?.stopIndex) {
            val target = shortcutTarget ?: return@LaunchedEffect
            if (openStop?.stopIndex != target) return@LaunchedEffect
            // A touch interrupts the scroll; the target must still clear, or later stops would not be revealed.
            try { edgeList.animateScrollToItem(firstStopItem + target) }
            finally { if (shortcutTarget == target) shortcutTarget = null }
        }
        BackHandler(enabled = openStop != null, onBack = onCloseStop)
        val stopGap = with(LocalDensity.current) { 8.dp.roundToPx() }
        var sheetHeight by remember { mutableIntStateOf(0) }
        // Opening makes room at once so any stop can clear the sheet; closing gives it back gradually.
        val sheetClearance by animateDpAsState(
            if (openStop != null) with(LocalDensity.current) { sheetHeight.toDp() } else 0.dp,
            if (openStop != null) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(), label = "sheetClearance")
        // Saved with the list position, so returning to this screen does not scroll again.
        var revealed by rememberSaveable { mutableStateOf<String?>(null) }
        // Read here, not in the effect: a height newer than the key would be handled, then cancelled by its own restart.
        val measuredSheet = sheetHeight
        LaunchedEffect(openStop?.stopIndex, measuredSheet) {
            if (openStop == null) { revealed = null; return@LaunchedEffect }
            if (measuredSheet == 0) return@LaunchedEffect
            val token = "${openStop.catalogId}:${openStop.stopIndex}:$measuredSheet"
            if (token == revealed) return@LaunchedEffect
            // The list needs a layout pass with the new clearance before it can scroll into it.
            repeat(2) { withFrameNanos {} }
            revealed = token
            if (shortcutTarget == null && !edgeList.isScrollInProgress) edgeList.revealAbove(firstStopItem + openStop.stopIndex, measuredSheet + stopGap)
        }
        FloatingScaffold(
            topEdgeVisible = { edgeList.canScrollBackward },
            bottomEdge = dockVisible || location != null,
            bottomEdgeVisible = { edgeList.canScrollForward },
            topBar = {
                FloatingScreenHeader(stringResource(if (location != null) {
                    if (location.kind == PlaceKind.ESTACION) R.string.kind_estacion else R.string.kind_paradero
                } else R.string.catalog_service), stringResource(R.string.back), onBack)
            },
            bottomBar = {
                // While the sheet slides over the dock, keep focus and TalkBack out of it.
                if (dockVisible) Box(Modifier
                    .then(if (openStop != null) Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {} else Modifier)
                    .floatingHorizontalPadding()
                    .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom))
                    .padding(vertical = 16.dp)) {
                    ServiceRouteSelector(service, routes, routeIndex, onSelectRoute, floating = true)
                }
                if (location != null) FloatingActionPanel {
                    Button(onClick = { onAdd(location) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.add_board))
                    }
                }
            },
            overlay = {
                val sheetStop = openStop?.let { route?.stops?.getOrNull(it.stopIndex) }
                StopArrivalsSheet(openStop, sheetStop?.name.orEmpty(), sheetStop?.let { stopDetails(it) }.orEmpty(),
                    maxHeight = windowHeight * SheetMaxHeightFraction, blurred = roomForFloating, onClose = onCloseStop,
                    onRefresh = { if (openStop != null && route != null) onOpenStop(route, openStop.stopIndex) },
                    onPlace = onPlace, onHeight = { sheetHeight = it }, onCovering = { sheetCovers = it },
                    modifier = Modifier.align(Alignment.BottomCenter))
            },
        ) { insets ->
            LazyColumn(Modifier.fillMaxSize()
                // Rows and chips consume their own taps; anything else on the route dismisses the sheet.
                .then(if (openStop != null) Modifier.pointerInput(onCloseStop) { detectTapGestures { onCloseStop() } } else Modifier),
                state = edgeList, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = insets.calculateTopPadding() + 12.dp, bottom = maxOf(insets.calculateBottomPadding(), sheetClearance.coerceAtLeast(0.dp)) + 20.dp), verticalArrangement = Arrangement.spacedBy(if (service != null) 0.dp else 10.dp)) {
                if (location != null) item {
                    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(if (location.kind == PlaceKind.ESTACION) Icons.Default.Tram else Icons.Default.DirectionsBus, null,
                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                            Text(location.name, style = MaterialTheme.typography.headlineLarge)
                            location.disambiguator?.let { Message(it) }
                            Message(stringResource(R.string.setup_place_code, location.queryParadero))
                        }
                    }
                }
                if (service != null) item {
                    ServiceDetailsHeader(service, routes, routeIndex, onSelectRoute, showDirections = !pinnedDirections)
                }
                serviceLookup?.let { lookup ->
                    item {
                        if (lookup.failed) {
                            RequestFailureNotice(
                                title = stringResource(R.string.service_lookup_failed, lookup.option.painted),
                                message = stringResource(R.string.catalog_failure_help),
                                onRetry = onRetryService,
                            )
                        } else {
                            Message(stringResource(R.string.service_lookup_loading, lookup.option.painted))
                        }
                    }
                }
                if (location != null) {
                    item { SectionTitle(stringResource(R.string.choose_servicios)) }
                    items(location.servicios, key = { "${it.painted}\u0001${it.destino}" }) { option ->
                        ServiceRow(option) { onService(option) }
                    }
                } else if (service != null) {
                    if (savedStops.isNotEmpty()) item {
                        SectionTitle(stringResource(R.string.route_your_stops))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            savedStops.forEach { (index, stop) ->
                                SuggestionChip(onClick = {
                                    shortcutTarget = index
                                    if (openStop?.stopIndex != index) onOpenStop(checkNotNull(route), index)
                                }, label = { Text(stop.name) }, shape = CircleShape)
                            }
                        }
                    }
                    item {
                        SectionTitle(stringResource(R.string.route_title))
                        if (route?.stops.orEmpty().any { it.stopsHere && it.place != null }) Message(stringResource(R.string.route_tap_stop))
                    }
                    when (routeState) {
                        null, RouteState.Loading -> item {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                Message(stringResource(R.string.route_loading))
                            }
                        }
                        RouteState.Failed, RouteState.Unavailable -> item {
                            if (routeState == RouteState.Failed) RequestFailureNotice(
                                title = stringResource(R.string.route_failed),
                                message = stringResource(R.string.catalog_failure_help),
                                onRetry = onRetryRoute,
                            ) else Message(stringResource(R.string.route_unavailable))
                        }
                        is RouteState.Loaded -> {
                            if (route != null) {
                                route.stops.forEachIndexed { index, stop ->
                                    val selected = openStop?.stopIndex == index
                                    item(key = "${route.catalogId}:$index", contentType = "stop") {
                                        RouteStopRow(stop, index, route.stops.lastIndex, selected, onPlace,
                                            onToggle = { if (selected) onCloseStop() else onOpenStop(route, index) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Leaves the opened stop and its neighbors in view above the sheet. */
private const val SheetMaxHeightFraction = .6f

/** Scrolls just enough to lift [stopItem] clear of a sheet covering the bottom [sheetHeight] pixels. */
private suspend fun LazyListState.revealAbove(stopItem: Int, sheetHeight: Int) {
    val stop = layoutInfo.visibleItemsInfo.find { it.index == stopItem } ?: return
    val hidden = stop.offset + stop.size - (layoutInfo.viewportEndOffset - sheetHeight)
    if (hidden > 0) animateScrollBy(hidden.toFloat())
}

@Composable
private fun stopDetails(stop: RouteStop): String = listOfNotNull(stop.code.takeIf { it.isNotBlank() },
    stop.wagon?.let { stringResource(R.string.route_wagon, it) },
    if (!stop.stopsHere) stringResource(R.string.route_no_stop) else null).joinToString(" · ")

@Composable
private fun RouteStopRow(
    stop: RouteStop, index: Int, lastIndex: Int, selected: Boolean,
    onPlace: (Place) -> Unit, onToggle: () -> Unit,
) {
    val hasArrivals = stop.place != null && stop.stopsHere
    val lineColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)
        .then(when {
            hasArrivals -> Modifier.clickable(onClickLabel = stringResource(
                if (selected) R.string.stop_arrivals_hide else R.string.stop_arrivals_show), onClick = onToggle)
                .semantics { this.selected = selected }
            stop.place != null -> Modifier.clickable { onPlace(stop.place) }
            else -> Modifier
        })) {
        Box(Modifier.width(32.dp).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val center = 24.dp.toPx()
                if (index > 0) drawLine(lineColor, Offset(size.width / 2, 0f), Offset(size.width / 2, center), strokeWidth = 2.dp.toPx())
                if (index < lastIndex) drawLine(lineColor, Offset(size.width / 2, center), Offset(size.width / 2, size.height), strokeWidth = 2.dp.toPx())
            }
            Surface(Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(24.dp), shape = CircleShape,
                color = if (selected || index == 0 || index == lastIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer) {
                Box(contentAlignment = Alignment.Center) { Text("${index + 1}", style = MaterialTheme.typography.labelSmall) }
            }
        }
        // The highlight stays beside the route line, so the line and its circles run past it unbroken.
        Column(Modifier.weight(1f)
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.large) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (index == 0 || index == lastIndex) Text(stringResource(if (index == 0) R.string.route_origin else R.string.route_destination),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(stop.name, style = MaterialTheme.typography.titleMedium,
                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else Color.Unspecified)
            Message(stopDetails(stop), if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (stop.place != null && !hasArrivals) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            modifier = Modifier.padding(top = 18.dp).size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ServiceRow(option: ServicioOption, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ServicioBadge(option.painted, option.color, containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val destinations = option.destino.split("||").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (destinations.size <= 1) {
                    Text(stringResource(R.string.destination_prefix), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(destinations.firstOrNull().orEmpty(), style = MaterialTheme.typography.titleMedium)
                } else {
                    ServiceDestinationList(option.destino, R.string.destination_prefix, MaterialTheme.typography.titleMedium)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LocationRow(place: Place, distance: String? = null, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(if (place.kind == PlaceKind.ESTACION) Icons.Default.Tram else Icons.Default.DirectionsBus, null,
                tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(place.name, style = MaterialTheme.typography.titleMedium)
                Message(listOfNotNull(stringResource(if (place.kind == PlaceKind.ESTACION) R.string.kind_estacion else R.string.kind_paradero),
                    place.disambiguator, place.queryParadero).joinToString(" · "))
                if (distance != null) Text(distance, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Message(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
}
