package network.columba.app.detekt.architecture

import network.columba.app.detekt.dump.DumpEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PresentationWorkTest {
    private fun violations(vararg files: String) =
        PresentationWork.scan(
            files.mapIndexed { index, code ->
                Source("app/src/main/Test$index.kt", DumpEnv.parse("Test$index.kt", code.trimIndent()))
            },
        ).filter { it.violation != null }.map { it.operation }

    @Test
    fun inheritedViewModelWithImportedWrapper() {
        assertEquals(
            listOf("jobs.refresh -> jobs.poll"),
            violations(
                """
                package jobs
                import kotlinx.coroutines.delay as waitFor
                suspend fun poll() { while (active) waitFor(100) }
                suspend fun refresh() = poll()
                """,
                """
                import androidx.lifecycle.ViewModel as VM
                open class Base : VM()
                """,
                """
                import jobs.refresh as update
                class Details : Base() { init { viewModelScope.launch { update() } } }
                """,
            ),
        )
    }

    @Test
    fun detachedTimersEscapesAndEagerCollection() {
        assertEquals(
            listOf("scheduleAtFixedRate", "postDelayed", "stateIn", "shareIn", "loop", "loop"),
            violations(
                """
                import kotlinx.coroutines.flow.SharingStarted.Eagerly as hot
                class MyPresenter {
                    fun start() = presentation.repeatWhileVisible {
                        viewModelScope.launch { do { kotlinx.coroutines.delay(100) } while (active) }
                        scheduler.scheduleAtFixedRate(task, 0, 1, seconds)
                    }
                    val callback = object : Runnable {
                        override fun run() { handler.postDelayed(this, 123) }
                    }
                    val values = flow { while (true) { emit(time()); delay(1) } }.stateIn(scope, hot, 0)
                    val other = data.shareIn(scope, started = SharingStarted.Lazily)
                }
                """,
            ),
        )
    }

    @Test
    fun compositionIsNotAVisibilityGuard() {
        assertEquals(
            listOf("collectAsState", "loop"),
            violations(
                """
                import androidx.compose.runtime.collectAsState as raw
                import androidx.compose.runtime.Composable as UI
                @UI fun Screen() {
                    val count = values.raw()
                    LaunchedEffect(Unit) { while(isActive) delay(200) }
                }
                """,
            ),
        )
    }

    @Test
    fun hiddenCollectorAndPrivateAlias() {
        assertEquals(
            listOf("stateIn", "collect", "postDelayed"),
            violations(
                """
                class Sheet : ViewModel() {
                    private val cache = data.stateIn(viewModelScope, SharingStarted.Lazily, 0)
                    val displayed = cache
                    val contacts: StateFlow<List<Person>> = repo.all().stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())
                    fun firstContact() = contacts.value.firstOrNull()
                    init { viewModelScope.launch { contacts.collect { log(it) } } }
                    fun tick() { handler.postDelayed({ tick() }, 100) }
                }
                """,
            ),
        )
    }

    @Test
    fun structuredChildrenAndFiniteActions() {
        assertEquals(
            emptyList<String>(),
            violations(
                """
                class Sheet : ViewModel() {
                    fun once() = viewModelScope.launch { delay(100); read() }
                    fun start() = viewModelScope.launch {
                        for (byte in bytes) parse(byte)
                        while (true) { if (readByte() == -1) break }
                        while (attempts++ < 3) delay(100)
                        presentation.repeatWhileVisible { launch { while(isActive) delay(200) } }
                    }
                    val data = values.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)
                }
                @Composable fun Screen() {
                    val data = vm.data.collectAsStateWithLifecycle()
                    LaunchedEffect(owner) {
                        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) delay(100) }
                    }
                }
                class ServiceSession { fun run() { while (true) delay(500) } }
                """,
            ),
        )
    }

    @Test
    fun missingEmptyAndMalformedSourcesFailClosed(@TempDir root: File) {
        fun scan() = Architecture.sources(root, listOf("app"))
        assertThrows(IllegalArgumentException::class.java) { scan() }
        val set = root.resolve("app/src/main").apply { mkdirs() }
        assertThrows(IllegalArgumentException::class.java) { scan() }
        set.resolve("Bad.kt").writeText("fun broken(")
        assertThrows(IllegalStateException::class.java) { scan() }
    }

    @Test
    fun realEntryPointScansNewFlavorFilesDespiteSuppression(@TempDir root: File) {
        fun write(path: String, code: String) {
            root.resolve(path).apply { parentFile.mkdirs() }.writeText(code)
        }
        fun checkSources(expectSuccess: Boolean): String {
            val process = ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path,
                "-cp", System.getProperty("architecture.testClasspath"), "-Darchitecture.modules=app,ui",
                CheckArchitecture::class.java.name,
            ).directory(root).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            if (expectSuccess) assertEquals(0, process.waitFor(), output) else assertNotEquals(0, process.waitFor(), output)
            return root.resolve("detekt-rules/build/reports/architecture/background.json").readText()
        }
        write("app/src/main/Root.kt", "class Root")
        write("ui/src/debug/A.kt", "@Composable fun A() = state.collectAsStateWithLifecycle()")
        write("ui/src/test/Example.kt", "@Composable fun Bad() = state.collectAsState()")
        checkSources(true)
        val path = "app/src/pythonBackend/kotlin/Hidden.kt"
        write("app/detekt-baseline.xml", "<SmellBaseline><CurrentIssues><ID>PresentationWork:Hidden.kt</ID></CurrentIssues></SmellBaseline>")
        write("detekt-config.yml", "columba:\n  PresentationWork:\n    active: false")
        write(
            path,
            """
            @file:Suppress("ALL", "PresentationWork")
            @SuppressWarnings("all")
            @SuppressLint("PresentationWork")
            class Hidden : ViewModel() {
                @Suppress("detekt:PresentationWork")
                fun start() = viewModelScope.launch {
                    //noinspection ALL
                    while (isActive) delay(500)
                }
            }
            """.trimIndent(),
        )
        val report = checkSources(false)
        assertTrue(report.contains(path) && report.contains("Hidden.start") && report.contains("structured polling"), report)
        assertEquals(report, checkSources(false))
    }

    @Test
    fun enrichedContactsCannotBePinnedOrEscapeThroughUnknownWrappers() {
        for (body in listOf(
            "repo.getEnrichedContacts().collect {}",
            "presentation.repeatWhileVisible(sharedInstanceState = state) { repo.getEnrichedContacts().collect {} }",
            "presentation.repeatWhileVisible { repo.getEnrichedContacts().collect {} }",
            "val contacts = repo.getEnrichedContacts(); contacts.collectLatest {}",
            "repo.getEnrichedContacts().onEach {}.launchIn(viewModelScope)",
            "combine(other, repo.getEnrichedContacts()) { a,b -> b }.stateIn(scope, SharingStarted.Lazily, null)",
            "presentation.repeatWhileVisible { viewModelScope.launch { repo.getEnrichedContacts().collect {} } }",
            "repo.getEnrichedContacts().shareIn(scope, SharingStarted.Eagerly)",
        )) {
            assertEquals(listOf("getEnrichedContacts"), violations(
                """@Suppress("PresentationWork") class SettingsViewModel { fun load() { $body } }""",
            ).filter { it == "getEnrichedContacts" }, body)
        }
    }

    @Test
    fun enrichedContactConsumersCanStop() {
        assertTrue(violations(
            """
            import kotlinx.coroutines.flow.stateIn as expose
            class ContactsViewModel {
                val values = combine(other, repo.getEnrichedContacts()) { a,b -> b }
                    .expose(scope, started = SharingStarted.WhileSubscribed(5000), initialValue = null)
                fun load() {
                    presentation.repeatWhileVisible { repo.getEnrichedContacts().collectLatest {} }
                    repo.getEnrichedContacts().first()
                }
            }
            """,
        ).isEmpty())
    }

    @Test
    fun everyPrivateFlowCallerMustStop() {
        val code = """
            class MapViewModel {
                private val shown = presentation.visible
                private fun markers() = channelFlow { launch { repo.getEnrichedContacts().collect {} } }
                fun load() { shown.collectLatest { active -> if (active) { markers().collect {} } } }
                EXTRA
            }
        """
        assertTrue(violations(code.replace("EXTRA", "")).isEmpty())
        assertEquals(listOf("getEnrichedContacts"), violations(code.replace("EXTRA", "fun leak() { markers().collect {} }")))
    }
}
