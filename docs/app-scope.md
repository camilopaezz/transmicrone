# Android app scope

TransMinuto combines arrivals for the services a person would take at one station or stop. The person chooses which bus to take. The Android app uses Kotlin, Jetpack Compose, and direct native requests to the unofficial feed. Build instructions are in [android/README.md](../android/README.md); current interactions are in [android-design.md](android-design.md).

## Saved boards

1. Search for a station or stop by name or code, or ask for the ones nearby.
2. Select its services and optionally name the board or give it a time window.
3. Save it and repeat for other boarding places.

A board has exactly one station or stop. The app handles catalog and feed identifiers internally. The user's commute supplies test fixtures, rather than a fixed app configuration.

The home screen shows one board at a time. When the app opens, or returns after at least 15 minutes in the background, it selects the board whose time window covers the device's local time. If none does, it keeps the last selection. Where windows overlap, the first board in the rider's order wins. A window has a start and an end time, can cross midnight, and applies every day. The board never changes while the app is visible, and a board the rider chose stays through shorter absences. Windows send no notifications and do no background work.

Swipe between boards or choose one from the station-title sheet. Editing changes the place, services, name, or time window; deletion offers undo. Settings can reorder boards.

## Arrivals

Selected services share one list, approximately soonest first. Station boards use identified vehicles from `/getServicios`; stop boards use service estimates from `/paradero/buses`. Overlapping ranges do not establish an exact ordering, and service estimates must not appear as several identified buses.

The visible board refreshes every 25 seconds. Manual refresh has an eight-second throttle after successful requests; failures can retry immediately. Cached content remains available during refreshes and failures. The data model distinguishes loading, cache, successful empty results, unsupported selections, and request failures. The current home UI shows refresh progress and empty/failure messages, but omits a persistent fetch timestamp.

Arrivals retain the server's coarse time phrase, with spacing and units cleaned for display. Vehicle reports older than two minutes are marked stale. Fetch time and source report time remain separate. Missing occupancy means unknown. The feed may cap the number of returned vehicles, so the list is not a complete count of inbound buses.

## Offline catalog

Search finds services by code or destination and places by name or code. Matching runs on the device against the packaged catalog: words can come in any order, articles (`el`, `de`) are optional, street abbreviations match full words (`cl` and `calle`, `kr` and `carrera`), and one or two typos still match. Exact text ranks first, then word matches, then typo matches; stations come before stops at equal rank. Place details list serving services and can start a board. Service details show published operating hours, separate directions or variants, and ordered route stops with wagons. Tapping a route stop makes a one-off live request for that service there, without saving a board. The published details are packaged and available offline on first launch.

Published operating hours describe service availability, not the time a bus passes a particular stop. Public catalog variant IDs remain separate from GTFS and live-feed route IDs.

## Nearby places

`Buscar cerca de mí`, in the place step of board setup and in Buscar, lists the nearest TransMilenio stations and then the SITP stops near the rider, each group nearest first, with the distance to each. It is optional; search by name or code works the same without it.

- **When**: only after the rider taps that action or `Actualizar`. The first tap asks for Android's location permission. The app never asks at launch and never reads location in the background; leaving the app stops a request in progress.
- **What**: one position per tap, from Android's own location service, GPS included, with a 15 second limit. Approximate location is enough. With approximate permission only, the app uses Android's last position when it is under 10 minutes old, because Android holds back new requests until then. Without a precise position, the search reaches further and distances are marked as approximate.
- **Where it goes**: nowhere. The position is compared in memory with the catalog's coordinates on the phone and then dropped. It is not stored, logged, or sent, including to the arrivals feed and the catalog host. The resulting list stays in memory until the rider returns home. If the rider picks a place, its code is used like any searched place.

The nearest three stations always appear, however far they are, because many places in the city have no station within walking distance. Up to two more appear when they are within 1.5 km. Stops cover 1.5 km, widened by the position's accuracy up to 4.5 km, and the list holds the nearest 40. The rider can narrow the list to TransMilenio, which shows the nearest 20 stations, or to SITP. The choice lasts until they return home. Distances are straight lines, not walking routes.

Positions come from the catalog in use. A downloaded catalog without positions takes them from the packaged one by place ID, so a station or stop added since then has no position and does not appear nearby.

## Boundaries

The app has no journey planner, map, bus recommendation, departure-time prediction, account requirement, background tracking, arrival notification, or trip-history recording. It uses personal location only for [nearby places](#nearby-places). Crowding is shown only when reported by the feed.

Read [feed.md](feed.md), [arrivals.md](arrivals.md), and [join.md](join.md) before integrating or testing live endpoints. Access depends on the unofficial host, Colombian egress, configured app ID, and persistent installation UUID. A successful fetch can return no nearby vehicles.

The practical test remains whether a rider can notice an approaching alternative without opening separate service views. UI responsiveness and a successful request alone do not establish that the source reports are timely enough.
