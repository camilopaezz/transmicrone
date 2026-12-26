package co.camilo.transmicrone

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import co.camilo.transmicrone.data.ArrivalsRepository
import co.camilo.transmicrone.data.catalog.CatalogRepository
import co.camilo.transmicrone.data.catalog.RouteRepository
import co.camilo.transmicrone.data.feed.FeedClient
import co.camilo.transmicrone.data.local.ArrivalsCache
import co.camilo.transmicrone.data.local.BoardRepository
import co.camilo.transmicrone.data.local.BoardSnapshot
import co.camilo.transmicrone.data.local.decodeBoards
import co.camilo.transmicrone.data.local.deleting
import co.camilo.transmicrone.data.local.encodeBoards
import co.camilo.transmicrone.data.local.moving
import co.camilo.transmicrone.data.local.restoringDeleted
import co.camilo.transmicrone.data.local.saving
import co.camilo.transmicrone.domain.*
import co.camilo.transmicrone.ui.AppViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

private val bogota: ZoneId = ZoneId.of("America/Bogota")

@OptIn(ExperimentalCoroutinesApi::class)
class BoardWindowTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    // Which board covers a time

    @Test
    fun windowIncludesItsStartAndExcludesItsEnd() {
        val boards = listOf(board("home"), board("uni", "06:00", "09:00"))
        assertNull(boards.at("05:59"))
        assertEquals("uni", boards.at("06:00"))
        assertEquals("uni", boards.at("08:59"))
        assertNull(boards.at("09:00"))
        assertNull(boards.at("18:00"))
    }

    @Test
    fun windowCanCrossMidnight() {
        val boards = listOf(board("night", "22:00", "02:00"))
        assertNull(boards.at("21:59"))
        assertEquals("night", boards.at("22:00"))
        assertEquals("night", boards.at("00:00"))
        assertEquals("night", boards.at("01:59"))
        assertNull(boards.at("02:00"))
        assertNull(boards.at("12:00"))
    }

    @Test
    fun equalTimesCoverTheWholeDay() {
        val boards = listOf(board("always", "06:00", "06:00"))
        listOf("00:00", "05:59", "06:00", "23:59").forEach { assertEquals("always", boards.at(it)) }
    }

    @Test
    fun firstBoardInTheRidersOrderWinsAnOverlap() {
        val early = board("early", "06:00", "10:00")
        val late = board("late", "08:00", "12:00")
        assertEquals("early", listOf(early, late).at("09:00"))
        assertEquals("late", listOf(late, early).at("09:00"))
        assertEquals("late", listOf(early, late).at("10:00"))
    }

    @Test
    fun adjacentWindowsDoNotOverlap() {
        val boards = listOf(board("a", "06:00", "09:00"), board("b", "09:00", "12:00"))
        assertEquals("b", boards.at("09:00"))
    }

    @Test
    fun boardsWithoutWindowsAreNeverScheduled() {
        assertNull(listOf(board("a"), board("b")).at("08:00"))
        assertNull(emptyList<Board>().at("08:00"))
    }

    // Saved boards

    @Test
    fun boardsSavedBeforeWindowsLoadUnchanged() {
        val saved = """{"boards":[{"board_id":"a","place_id":"estacion:TM0101","kind":"estacion",
            "query_paradero":"TM0101","display_name":"a","disambiguator":"NQS",
            "servicios":[{"painted":"E48","destino":"CAD","route_ids":[13266],"color":null}]}],"last_board_id":"a"}"""
        val loaded = json.decodeBoards(saved, null)
        assertEquals(BoardSnapshot(listOf(board("a")), "a"), loaded)
        assertNull(loaded.boards.single().window)
        assertEquals(loaded, json.decodeBoards(json.encodeBoards(loaded), "a"))
    }

    @Test
    fun windowSurvivesSavingAndAnUnreadableOneKeepsTheBoard() {
        val snapshot = BoardSnapshot(listOf(board("a", "22:30", "01:15"), board("b")), "b")
        val raw = json.encodeBoards(snapshot)
        assertEquals(snapshot, json.decodeBoards(raw, "b"))
        val damaged = json.decodeBoards(raw.replace("22:30", "25:99"), "b")
        assertEquals(listOf(board("a"), board("b")), damaged.boards)
    }

    // Opening the app

    @Test
    fun openingSelectsTheScheduledBoardInLocalTime() = visit("07:30", last = "home") {
        start()
        assertEquals("uni", shown())
        assertEquals("uni", repository.snapshot().lastBoardId)
    }

    @Test
    fun openingOutsideEveryWindowKeepsTheLastBoard() = visit("13:00", last = "plain") {
        start()
        assertEquals("plain", shown())
        assertEquals("plain", repository.snapshot().lastBoardId)
    }

    @Test
    fun openingWithoutWindowsKeepsTheLastBoard() =
        visit("07:30", last = "b", boards = listOf(board("a"), board("b"))) {
            start()
            assertEquals("b", shown())
            leaveFor(120)
            assertEquals("b", shown())
        }

    @Test
    fun scheduledBoardIsChosenWhenBoardsLoadAfterTheAppOpens() = visit("07:30", last = "home", loaded = false) {
        start()
        assertEquals("uni", shown())
    }

    @Test
    fun aWindowStartingWhileTheAppIsOpenDoesNotSwitchBoards() = visit("05:50", last = "home") {
        start()
        now = at("06:30")
        repository.save(board("plain"))
        repository.setLastBoard("home")
        test.runCurrent()
        assertEquals("home", shown())
    }

    @Test
    fun manualChoiceSurvivesTheRestOfTheVisit() = visit("07:30", last = "home") {
        start()
        choose("home")
        assertEquals("home", shown())
        vm.openSettings()
        vm.backSetup()
        leaveFor(14)
        assertEquals("home", shown())
        // Each short absence is measured from the last time the app was visible.
        leaveFor(14)
        assertEquals("home", shown())
    }

    @Test
    fun manualChoiceWinsWhileTheScheduledOneIsStillBeingSaved() = visit("07:30", last = "home") {
        repository.selectionDelayMs = 100
        start()
        assertEquals("uni", shown())
        test.advanceTimeBy(50)
        choose("home")
        test.advanceTimeBy(51)
        test.runCurrent()
        assertEquals("uni", repository.snapshot().lastBoardId)
        assertEquals("home", shown())
        test.advanceTimeBy(100)
        test.runCurrent()
        assertEquals("home", repository.snapshot().lastBoardId)
        assertEquals("home", shown())
    }

    @Test
    fun comingBackAfterAWhileAppliesTheWindowAgain() = visit("07:30", last = "home") {
        start()
        choose("plain")
        val opens = vm.state.value.scheduledOpens
        leaveFor(15)
        assertEquals("uni", shown())
        assertEquals(opens + 1, vm.state.value.scheduledOpens)
        leaveFor(10 * 60)
        assertEquals("home", shown())
    }

    @Test
    fun manualChoiceSurvivesProcessDeathOnlyDuringAShortAbsence() = visit("07:30", last = "home") {
        start()
        choose("home")
        vm.setStarted(false)
        now = now.plusSeconds(5 * 60)
        recreate()
        start()
        assertEquals("home", shown())
        vm.setStarted(false)
        now = now.plusSeconds(30 * 60)
        recreate()
        start()
        assertEquals("uni", shown())
    }

    @Test
    fun editorSavesChangesAndRemovesTheWindow() = visit("13:00", last = "plain") {
        start()
        vm.openSetup("uni")
        test.runCurrent()
        assertEquals(window("06:00", "09:00"), vm.state.value.setupWindow)
        vm.onSetupWindow(window("05:00", "07:00"))
        vm.saveSetup()
        test.runCurrent()
        assertEquals(window("05:00", "07:00"), repository.board("uni").window)
        vm.openSetup("uni")
        test.runCurrent()
        vm.onSetupWindow(null)
        vm.saveSetup()
        test.runCurrent()
        assertNull(repository.board("uni").window)
        vm.openSetup("home")
        test.runCurrent()
        vm.openSetup(null)
        assertNull(vm.state.value.setupWindow)
    }

    private fun List<Board>.at(time: String) = scheduledAt(LocalTime.parse(time))?.boardId

    private fun at(time: String): Instant = LocalDateTime.parse("2026-12-23T$time").atZone(bogota).toInstant()

    private fun visit(
        time: String,
        last: String,
        boards: List<Board> = listOf(board("home", "16:00", "20:00"), board("plain"), board("uni", "06:00", "09:00")),
        loaded: Boolean = true,
        body: suspend Visit.() -> Unit,
    ) {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val visit = Visit(this, WindowBoards(BoardSnapshot(boards, last)), at(time))
                try {
                    if (loaded) runCurrent()
                    visit.body()
                } finally {
                    visit.close()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private inner class Visit(val test: TestScope, val repository: WindowBoards, var now: Instant) {
        private val dispatcher = Dispatchers.Main
        private val store = mutableListOf<ViewModelStore>()
        private var savedState = SavedStateHandle()
        var vm = create()

        fun start() { vm.setStarted(true); test.runCurrent() }
        fun shown() = vm.state.value.let { it.boards[it.pageIndex].board.boardId }
        fun choose(id: String) {
            vm.onPage(vm.state.value.boards.indexOfFirst { it.board.boardId == id })
            test.runCurrent()
        }
        fun leaveFor(minutes: Long) {
            vm.setStarted(false)
            now = now.plusSeconds(minutes * 60)
            start()
        }
        /** A new process that gets back the state Android saved for the old one. */
        fun recreate() {
            close()
            savedState = SavedStateHandle(savedState.keys().associateWith { savedState.get<Any>(it) })
            vm = create()
            test.runCurrent()
        }
        fun close() { store.forEach { it.clear() }; store.clear() }

        private fun create(): AppViewModel {
            val place = Place("estacion:TM0101", PlaceKind.ESTACION, "León XIII", "leon", "NQS", "TM0101",
                listOf(ServicioOption("E48", "CAD", listOf(13266), null)))
            val catalog = object : CatalogRepository {
                override suspend fun explore(query: String, limit: Int) = CatalogResults()
                override suspend fun service(painted: String, destino: String): CatalogEntry.Service? = null
                override suspend fun search(query: String, limit: Int): List<Place> = emptyList()
                override fun place(placeId: String): Place = place
                override suspend fun generatedAt(): String = "test"
            }
            val cache = object : ArrivalsCache {
                override fun read(boardId: String): CachedArrivals? = null
                override fun write(boardId: String, cached: CachedArrivals) {}
                override fun remove(boardId: String) {}
            }
            val feed = object : FeedClient {
                override suspend fun fetchBoard(queryParadero: String): FetchResult = FetchResult.Empty(now)
            }
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AppViewModel(catalog, repository, ArrivalsRepository(feed, cache), { now }, dispatcher, dispatcher,
                        RouteRepository { emptyList() }, savedState) { bogota } as T
            }
            return ViewModelProvider(ViewModelStore().also { store += it }, factory)[AppViewModel::class.java]
        }
    }
}

private fun window(start: String, end: String) = BoardWindow(LocalTime.parse(start), LocalTime.parse(end))

private fun board(id: String, start: String? = null, end: String? = null) =
    Board(id, "estacion:TM0101", PlaceKind.ESTACION, "TM0101", id, "NQS",
        listOf(SelectedServicio("E48", "CAD", listOf(13266))),
        if (start != null && end != null) window(start, end) else null)

private class WindowBoards(initial: BoardSnapshot) : BoardRepository {
    private val state = MutableStateFlow(initial)
    fun board(id: String) = state.value.boards.single { it.boardId == id }
    override fun observe() = state
    override suspend fun snapshot() = state.value
    override suspend fun save(board: Board) { state.value = state.value.saving(board) }
    override suspend fun move(boardId: String, offset: Int) { state.value = state.value.moving(boardId, offset) }
    override suspend fun delete(boardId: String) { state.value = state.value.deleting(boardId) }
    var selectionDelayMs = 0L
    override suspend fun setLastBoard(boardId: String?) { delay(selectionDelayMs); state.value = state.value.copy(lastBoardId = boardId) }
    override suspend fun restoreDeleted(board: Board, originalOrder: List<String>, previousLastBoardId: String?, lastBoardIdAfterDelete: String?) {
        state.value = state.value.restoringDeleted(board, originalOrder, previousLastBoardId, lastBoardIdAfterDelete)
    }
}
