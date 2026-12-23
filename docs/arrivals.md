# TransMiApp stop arrivals

Same unofficial Bodega host as live positions. Reuse `BASE_URL` and `appid` from [feed.md](feed.md), and send the persistent per-installation `uuid` header now required by the host. Auth, Content-Length, CORS, and 401/411 behaviour there apply here too. On 2026-10-02 a TM0069 arrivals POST with this UUID returned 200; the earlier empty-body 403 was resolved by this header.

Endpoint examples were verified on 2026-09-04. Later Android-specific observations are dated below.

## Live board: `POST /paradero/buses`

JSON body `{"paradero":"{CODE}"}`. Content-Type `application/json`.

`paradero` is the cenefa / stop code the app uses, not the GTFS suffix form:

| input | result |
| --- | --- |
| zonal cenefa `080A01` | 200 JSON array |
| GTFS `stop_code` `080A01_TM` | 200 empty HTML body. Do not send `_TM` |
| troncal estación `TM0002` (Calle 72) | 200 |
| GIS `cenefa` field | same as zonal `paradero` |
| `{"cenefa":"..."}` instead of `paradero` | 400 Service Not Available |
| `{}` | 200 text `paradero no valido` |

`nodo` in the response is GTFS `stop_id` (080A01 → nodo 49841). Join table: [join.md](join.md).

### Response

JSON array of approaching services. Keys observed:

| field | type | meaning |
| --- | --- | --- |
| `ruta_sae` | int | GTFS `route_id` / live `route_id` |
| `ruta_extraida` | string | painted code |
| `destino_limpio` | string | headsign. UTF-8 NFD, same as the position feed |
| `nodo` | int | GTFS `stop_id`. A troncal station request can return several nodos (vagones) |
| `labelparadero` | string | distance label (`773 mts`, `1 kms`, `0 mts`) |
| `labeltiempo` | string | ETA label (`Servicio llegando`, `Entre 2 y 4 min`, `Entre 5 y 7 min`) |
| `color_ruta` | string | hex (`#7AC143`) |
| `color_texto` | string | hex |

No vehicle `id` / `label` on this board. For identified nearby buses use `/getServicios` below; for route-wide positions use [feed.md](feed.md).

Wire JSON is pretty-printed (spaces around `:`), unlike the compact position array. Parse it as JSON anyway.

Example element (cenefa `080A01`, 2026-09-04):

```json
{
  "ruta_sae": 11150,
  "ruta_extraida": "B419",
  "destino_limpio": "Lijaca",
  "nodo": 49841,
  "labelparadero": "773 mts",
  "labeltiempo": "Servicio llegando",
  "color_ruta": "#00618E",
  "color_texto": "#FFFFFF"
}
```

## Nearby vehicles: `POST /getServicios`

JSON body used on 2026-09-04: `{"estacion":"TM0002","ruta":"B23","idRuta":12819,"Nombre":"Alcalá","Distancia":500}`. Returned vehicles on B23 near that station.

Different schema from `/location/ruta`. Keys observed:

| field | notes |
| --- | --- |
| `vehicleid` | number, same value as position `id` |
| `etiqueta` | same as position `label` |
| `latitud`, `longitud` | WGS84. Names are Spanish, unlike `latitude`/`longitude` on the position feed |
| `posicion`, `angulo`, `lasttime`, `ruta_extraida`, `destino_limpio`, `ocupacion_bus` | same meanings as [feed.md](feed.md) |
| `acessiblidad` | misspelled in the API. Same values as `accesibilidad` |
| `ruta_sae` | GTFS `route_id` |
| `distancia` | metres to the station |
| `labeltiempo` | ETA string, sometimes glued (`Servicio llegandoa 444 mts`) |
| `time` | small int (1, 2, …) |
| `estacion_parada` | internal station id, not the `TM…` code you sent |

Empty or poorly shaped bodies can return 200 with `[]`. For vehicle-level ETAs this beat `/paradero/buses` (Ricaurte NQS / S43, 2026-09-04): the board had one coarse S43 row and no label; this path returned etiqueta, distancia, and `labeltiempo`. It still capped at 3 vehicles while more were inbound. `scripts/eta.py` fills the rest from live `posicion` once one hit pins the estación on the shape.

## Theoretical timetable: `POST /consultar_programacion`

Not AVL. JSON body `{"paradero":"080A01","ruta":"B419","idRuta":11150,"nombre":"Lijaca"}` returned scheduled remaining times at that stop.

| field | meaning |
| --- | --- |
| `ruta` | GTFS `route_id` |
| `ruta_extraida` | painted code |
| `nodo` | GTFS `stop_id` |
| `estacion_parada` | cenefa |
| `nombre_parada` | stop name (matches GTFS `stop_name`) |
| `hora_teor_segundos` | scheduled time as seconds from midnight America/Bogotá (`34024` = 09:27:04) |
| `tiempo_estimado` | Spanish phrase (`4 minutos`), not a number |

Use this to calibrate clocks. Do not treat it as a live position.

## Android station source selection, 2026-10-02

At 08:19 Bogota, simultaneous S43 / TM0069 requests disagreed: the service summary said “Servicio llegando”, 563 m, while the nearest identified vehicle was 41405 / T10405 at 2594 m with “Entre 4 min. y 7 min. a: 2Km” and source report 08:18:07 AM. Android station boards now query `/getServicios` for all selected route IDs with `Nombre` set to the destination and `Distancia: 12000`, matching the working PC script. Results are filtered to the selected service/destination/route IDs and deduplicated by vehicle identity. Stop boards retain service summaries.

Fetch time and source report time are separate. `lasttime` is interpreted as a Bogota clock time on the most recent date with five minutes of clock-skew tolerance. Reports older than two minutes are visibly stale even when fetched successfully. The parser retains missing or invalid source times as unavailable; the current cards omit individual source timestamps and ages. Only known reports older than two minutes receive the stale label. Time ranges remain server phrases, without an invented countdown. A failed variant preserves the last complete results for its selected service, with its failure state; other services can update independently.

A successful `/getServicios` response can also have an empty body rather than `[]`, observed for S48 / TM0069 on 2026-10-02. Android treats that vehicle-endpoint response as no nearby results, matching the PC script. Blank service-summary bodies remain malformed; non-200 statuses remain failures.

## Composite catalog selections, 2026-10-09

The packaged GTFS-derived catalog has `FZ63 / F63 Pradera || Z63 Tibanica / 13789`
at `TM90009`. That line code is not a valid directional arrival selector. An
immediate `/getServicios` request with `Z63`, `Tibanica`, and `13789` returned
three vehicles. `/location/ruta` reported Z63 vehicles on `13789`, while F63
vehicles used `13167`. GIS Servicios still lists F63/Pradera as `13167` and
Z63/Tibanica as `13168`; its older Z63 ID must not replace the observed live ID.
These IDs are separate from the public route-details API namespace.

`FeedSelection` therefore resolves only the exact verified composite tuple to
`Z63 / Tibanica / 13789`. It does not assign that ID to F63, add unselected IDs,
or rewrite saved boards. Station requests and stop-summary filtering share the
resolution. Unknown composite mappings return Unsupported for station requests
rather than a successful empty board. Add mappings only with directional live
ID evidence; paired headsign text alone is insufficient. Ordinary service code,
destination, and route ID guards remain in place. Composite rows additionally
require the reported route ID. All selected variant requests start concurrently,
without an application-level per-board cap. Any failed request preserves the
previous complete results for its service. The comparison with the previous two-request cap is documented in
[the concurrency measurements](performance/2026-10-16-arrivals.md).

## Progressive service updates

Station boards publish each selected service after all of that service's variants
finish. Requests for every service start concurrently, and identical resolved
queries share a request. A successful service replaces only its own cards. An
empty success clears only that service; a pending, failed, or unsupported service
retains its last successful cards and fetch time. No partial variant list is
published as a complete service. Stop boards still make one summary request and
apply its outcome to each selected service.

The existing board layout and service badges remain unchanged. Cards update as
each service finishes, and the board's progress strip remains active until all
selected services finish. Per-service outcomes and timestamps stay internal;
cancelling or reopening preserves prior empty results and their timestamps. A
call timeout emits a failure for its service while sibling requests continue.
Fetch age remains separate from the vehicle source-report age used by the cards'
stale-report label.

Successful per-service results are persisted immediately, including empty results.
The cache records the normalized place query and original saved service selection,
including its variant IDs. Changed places and changed variant sets cannot inherit
a previous selection's results. Old board-wide caches are imported as cached data
with their original fetch time. Cancellation retains completed services, and late
results cannot recreate a deleted board's cache. Complete-board feed consumers,
such as the comparison benchmark, retain the aggregate result contract.

## One-off route stop requests

Service details can request arrivals for one service at one route stop. The request uses the same station and stop
endpoints, filters, and composite resolution as a saved board with that single service, but its results are never
written to the board cache. Route IDs come from the place's own listing of the service. When the published route
includes a stop whose place does not list the service, the request uses all of the service's route IDs.
