package co.camilo.transmicrone.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import co.camilo.transmicrone.domain.Board
import co.camilo.transmicrone.domain.BoardWindow
import co.camilo.transmicrone.domain.Paradero
import co.camilo.transmicrone.domain.PlaceKind
import co.camilo.transmicrone.domain.SelectedServicio
import co.camilo.transmicrone.domain.TextNorm
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalTime
import java.util.UUID

private val Context.boardDataStore: DataStore<Preferences> by preferencesDataStore(name = "boards")

interface BoardRepository {
    fun observe(): Flow<BoardSnapshot>
    suspend fun snapshot(): BoardSnapshot
    suspend fun save(board: Board)
    suspend fun move(boardId: String, offset: Int)
    suspend fun delete(boardId: String)
    suspend fun setLastBoard(boardId: String?)
    suspend fun restoreDeleted(board: Board, originalOrder: List<String>, previousLastBoardId: String?, lastBoardIdAfterDelete: String?)
    fun newId(): String = UUID.randomUUID().toString()
}

data class BoardSnapshot(
    val boards: List<Board>,
    val lastBoardId: String?,
)

internal fun BoardSnapshot.saving(cleaned: Board): BoardSnapshot {
    val index = boards.indexOfFirst { it.boardId == cleaned.boardId }
    val next = if (index >= 0) {
        boards.toMutableList().also { it[index] = cleaned }
    } else {
        boards + cleaned
    }
    return copy(boards = next, lastBoardId = cleaned.boardId)
}

internal fun BoardSnapshot.moving(boardId: String, offset: Int): BoardSnapshot {
    val index = boards.indexOfFirst { it.boardId == boardId }
    val destination = index + offset
    if (index < 0 || destination !in boards.indices || offset !in listOf(-1, 1)) return this
    return copy(boards = boards.toMutableList().also { it.add(destination, it.removeAt(index)) })
}

internal fun BoardSnapshot.deleting(boardId: String): BoardSnapshot {
    val deletedIndex = boards.indexOfFirst { it.boardId == boardId }
    if (deletedIndex < 0) return this
    val remaining = boards.filterNot { it.boardId == boardId }
    val selected = if (lastBoardId == boardId) {
        remaining.getOrNull(deletedIndex.coerceAtMost(remaining.lastIndex))?.boardId
    } else lastBoardId
    return copy(boards = remaining, lastBoardId = selected)
}

/** Insert only the deleted board into the latest order, retaining subsequent edits and additions. */
internal fun BoardSnapshot.restoringDeleted(
    board: Board,
    originalOrder: List<String>,
    previousLastBoardId: String?,
    lastBoardIdAfterDelete: String?,
): BoardSnapshot {
    if (boards.any { it.boardId == board.boardId }) return this
    val originalIndex = originalOrder.indexOf(board.boardId).coerceAtLeast(0)
    val following = originalOrder.drop(originalIndex + 1).firstOrNull { id -> boards.any { it.boardId == id } }
    val preceding = originalOrder.take(originalIndex).lastOrNull { id -> boards.any { it.boardId == id } }
    val insertAt = when {
        following != null -> boards.indexOfFirst { it.boardId == following }
        preceding != null -> boards.indexOfFirst { it.boardId == preceding } + 1
        else -> originalIndex.coerceAtMost(boards.size)
    }
    val restored = boards.toMutableList().also { it.add(insertAt, board) }
    val selected = if (lastBoardId == lastBoardIdAfterDelete && restored.any { it.boardId == previousLastBoardId }) {
        previousLastBoardId
    } else lastBoardId
    return copy(boards = restored, lastBoardId = selected)
}

class DataStoreBoardRepository(
    private val context: Context,
    private val json: Json,
) : BoardRepository {
    override fun observe(): Flow<BoardSnapshot> =
        context.boardDataStore.data.map { prefs -> decode(prefs) }

    override suspend fun snapshot(): BoardSnapshot = observe().first()

    override suspend fun save(board: Board) {
        val query = requireNotNull(Paradero.normalize(board.queryParadero)) { "Invalid station or stop code" }
        val cleaned = board.copy(
            queryParadero = query,
            displayName = TextNorm.nfc(board.displayName),
            disambiguator = board.disambiguator?.let(TextNorm::nfc)?.ifBlank { null },
            servicios = board.servicios.map {
                it.copy(
                    destino = TextNorm.nfc(it.destino),
                    routeIds = it.routeIds.distinct(),
                )
            },
        )
        mutate { current -> current.saving(cleaned) }
    }

    override suspend fun move(boardId: String, offset: Int) {
        mutate { it.moving(boardId, offset) }
    }

    override suspend fun delete(boardId: String) {
        mutate { it.deleting(boardId) }
    }

    override suspend fun setLastBoard(boardId: String?) {
        mutate { it.copy(lastBoardId = boardId) }
    }

    override suspend fun restoreDeleted(board: Board, originalOrder: List<String>, previousLastBoardId: String?, lastBoardIdAfterDelete: String?) {
        mutate { it.restoringDeleted(board, originalOrder, previousLastBoardId, lastBoardIdAfterDelete) }
    }

    private suspend fun mutate(block: (BoardSnapshot) -> BoardSnapshot) {
        context.boardDataStore.edit { prefs ->
            val next = block(decode(prefs))
            prefs[BOARDS] = json.encodeBoards(next)
            if (next.lastBoardId == null) prefs.remove(LAST) else prefs[LAST] = next.lastBoardId
        }
    }

    private fun decode(prefs: Preferences): BoardSnapshot = json.decodeBoards(prefs[BOARDS], prefs[LAST])

    companion object {
        private val BOARDS = stringPreferencesKey("boards_json")
        private val LAST = stringPreferencesKey("last_board_id")
    }
}

internal fun Json.encodeBoards(snapshot: BoardSnapshot): String = encodeToString(
    StoredFile.serializer(),
    StoredFile(boards = snapshot.boards.map { it.toStored() }, lastBoardId = snapshot.lastBoardId),
)

internal fun Json.decodeBoards(raw: String?, lastBoardId: String?): BoardSnapshot {
    val parsed = if (raw.isNullOrBlank()) {
        StoredFile()
    } else {
        runCatching { decodeFromString(StoredFile.serializer(), raw) }
            .getOrDefault(StoredFile())
    }
    val boards = parsed.boards.mapNotNull { it.toBoard() }
    val last = lastBoardId ?: parsed.lastBoardId
    return BoardSnapshot(
        boards = boards,
        lastBoardId = last?.takeIf { id -> boards.any { it.boardId == id } },
    )
}

@Serializable
private data class StoredFile(
    val boards: List<StoredBoard> = emptyList(),
    @SerialName("last_board_id") val lastBoardId: String? = null,
)

@Serializable
private data class StoredBoard(
    @SerialName("board_id") val boardId: String,
    @SerialName("place_id") val placeId: String,
    val kind: String,
    @SerialName("query_paradero") val queryParadero: String,
    @SerialName("display_name") val displayName: String,
    val disambiguator: String? = null,
    val servicios: List<StoredServicio> = emptyList(),
    /** Absent in boards saved before time windows existed. */
    val window: StoredWindow? = null,
) {
    fun toBoard(): Board? {
        val query = Paradero.normalize(queryParadero) ?: return null
        if (servicios.isEmpty()) return null
        return Board(
            boardId = boardId,
            placeId = placeId,
            kind = if (kind == "paradero") PlaceKind.PARADERO else PlaceKind.ESTACION,
            queryParadero = query,
            displayName = TextNorm.nfc(displayName),
            disambiguator = disambiguator,
            servicios = servicios.map { it.toSelected() },
            window = window?.toWindow(),
        )
    }
}

/** Local times as `HH:mm`. An unreadable time drops the window, never the board. */
@Serializable
private data class StoredWindow(val start: String, val end: String) {
    fun toWindow(): BoardWindow? =
        runCatching { BoardWindow(LocalTime.parse(start), LocalTime.parse(end)) }.getOrNull()
}

@Serializable
private data class StoredServicio(
    val painted: String,
    val destino: String,
    @SerialName("route_ids") val routeIds: List<Int> = emptyList(),
    val color: String? = null,
) {
    fun toSelected() = SelectedServicio(
        painted = painted,
        destino = TextNorm.nfc(destino),
        routeIds = routeIds.distinct(),
        color = color,
    )
}

private fun Board.toStored() = StoredBoard(
    boardId = boardId,
    placeId = placeId,
    kind = if (kind == PlaceKind.PARADERO) "paradero" else "estacion",
    queryParadero = queryParadero,
    displayName = displayName,
    disambiguator = disambiguator,
    servicios = servicios.map {
        StoredServicio(it.painted, it.destino, it.routeIds, it.color)
    },
    window = window?.let { StoredWindow(it.start.toString(), it.end.toString()) },
)
