package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.model.EnrichedContact
import network.columba.app.service.SharingSession
import network.columba.app.test.TestFactories
import org.junit.Assert.assertTrue
import java.io.File

/**
 * Shared rig for the three characterization layers of [LocationSharingCard]
 * (`.scratch/ui-extraction-harness/issues/124-location-sharing-card.md`).
 *
 * The card is pure props: 21 state parameters and 16 callbacks
 * (`LocationSharingCard.kt:82-129`), no ViewModel, no `LocalCapabilities`, no DI — the
 * §8 triage found nothing that needs a seeded `ViewModelStore`. A rig is therefore only
 * about not repeating 37 arguments per test, and about making the callback seam uniform:
 * every callback the card exposes is recorded with its argument, so a wrong argument fails
 * as loudly as a missing call, and no test can pass by clicking nothing.
 *
 * Named without a `Test` suffix on purpose (plan §0 rule 11): CI derives shard membership from the
 * `Test.kt` filename pattern, so a class in this directory that looked like a test would run — and a
 * helper class inside a test-suffixed file would not run at all.
 */
class LocationSharingCardParams {
    var isExpanded: Boolean = true
    var enabled: Boolean = true
    var activeSessions: List<SharingSession> = emptyList()
    var defaultDuration: String = "ONE_HOUR"
    var locationPrecisionRadius: Int = 0

    /** Telemetry collector ("send to a group host") props. */
    var telemetryCollectorEnabled: Boolean = false
    var telemetryCollectorAddress: String? = null
    var telemetrySendIntervalSeconds: Int = 300
    var lastTelemetrySendTime: Long? = null
    var isSendingTelemetry: Boolean = false

    /** Telemetry request ("receive from the host") props. */
    var telemetryRequestEnabled: Boolean = false
    var telemetryRequestIntervalSeconds: Int = 900
    var lastTelemetryRequestTime: Long? = null
    var isRequestingTelemetry: Boolean = false

    /** Host mode: acting as the collector for other peers. */
    var telemetryHostModeEnabled: Boolean = false
    var telemetryAllowedRequesters: Set<String> = emptySet()
    var contacts: List<EnrichedContact> = emptyList()
    var localDestinationHash: String? = null
    var hasForegroundLocationPermission: Boolean = false
    var hasBackgroundLocationPermission: Boolean = false
}

/**
 * Every callback [LocationSharingCard] takes, wired to a recorder that keeps the argument.
 *
 * The three time-based props (`lastTelemetrySendTime`, `lastTelemetryRequestTime`, and the
 * two `isSending` / `isRequesting` flags) are deliberately not recorded here: they change
 * what the card *renders*, and the tests that exercise them assert on that rendering.
 */
class LocationSharingCardRecorder {
    val expandedChanges = mutableListOf<Boolean>()
    val enabledChanges = mutableListOf<Boolean>()
    val stoppedHashes = mutableListOf<String>()
    var stopAllCalls = 0
    val durationChanges = mutableListOf<String>()
    val precisionChanges = mutableListOf<Int>()
    val telemetryEnabledChanges = mutableListOf<Boolean>()
    val collectorAddressChanges = mutableListOf<String?>()
    val sendIntervalChanges = mutableListOf<Int>()
    var sendNowCalls = 0
    val requestEnabledChanges = mutableListOf<Boolean>()
    val requestIntervalChanges = mutableListOf<Int>()
    var requestNowCalls = 0
    val hostModeChanges = mutableListOf<Boolean>()
    val allowedRequestersChanges = mutableListOf<Set<String>>()
    var backgroundPermissionClicks = 0

    /** The real production card with every seam recorded into this object. */
    @Composable
    fun Card(params: LocationSharingCardParams) {
        LocationSharingCard(
            isExpanded = params.isExpanded,
            onExpandedChange = { expandedChanges += it },
            enabled = params.enabled,
            onEnabledChange = { enabledChanges += it },
            activeSessions = params.activeSessions,
            onStopSharing = { stoppedHashes += it },
            onStopAllSharing = { stopAllCalls++ },
            defaultDuration = params.defaultDuration,
            onDefaultDurationChange = { durationChanges += it },
            locationPrecisionRadius = params.locationPrecisionRadius,
            onLocationPrecisionRadiusChange = { precisionChanges += it },
            telemetryCollectorEnabled = params.telemetryCollectorEnabled,
            telemetryCollectorAddress = params.telemetryCollectorAddress,
            telemetrySendIntervalSeconds = params.telemetrySendIntervalSeconds,
            lastTelemetrySendTime = params.lastTelemetrySendTime,
            isSendingTelemetry = params.isSendingTelemetry,
            onTelemetryEnabledChange = { telemetryEnabledChanges += it },
            onTelemetryCollectorAddressChange = { collectorAddressChanges += it },
            onTelemetrySendIntervalChange = { sendIntervalChanges += it },
            onTelemetrySendNow = { sendNowCalls++ },
            telemetryRequestEnabled = params.telemetryRequestEnabled,
            telemetryRequestIntervalSeconds = params.telemetryRequestIntervalSeconds,
            lastTelemetryRequestTime = params.lastTelemetryRequestTime,
            isRequestingTelemetry = params.isRequestingTelemetry,
            onTelemetryRequestEnabledChange = { requestEnabledChanges += it },
            onTelemetryRequestIntervalChange = { requestIntervalChanges += it },
            onRequestTelemetryNow = { requestNowCalls++ },
            telemetryHostModeEnabled = params.telemetryHostModeEnabled,
            onTelemetryHostModeEnabledChange = { hostModeChanges += it },
            telemetryAllowedRequesters = params.telemetryAllowedRequesters,
            contacts = params.contacts,
            onTelemetryAllowedRequestersChange = { allowedRequestersChanges += it },
            localDestinationHash = params.localDestinationHash,
            hasForegroundLocationPermission = params.hasForegroundLocationPermission,
            hasBackgroundLocationPermission = params.hasBackgroundLocationPermission,
            onBackgroundPermissionClick = { backgroundPermissionClicks++ },
        )
    }
}

/**
 * A sharing session with the shape the harness can characterize: [endTime] defaults to
 * `null`, which renders the wall-clock-independent "Until stopped" line. A finite end time
 * renders `"<n>h <m>m remaining"`, which drifts by the minute and so belongs in a layer-B
 * assertion, never in a golden.
 */
fun locationSharingSession(
    hash: String,
    name: String,
    endTime: Long? = null,
): SharingSession =
    SharingSession(
        destinationHash = hash,
        displayName = name,
        startTime = System.currentTimeMillis(),
        endTime = endTime,
    )

/**
 * A contact for the group-host and allowed-requester seams, with an explicit MDI profile
 * icon: with `iconName` / both colours set, `ProfileIcon` renders a glyph plus its
 * accessibility description, while the identicon fallback paints to a canvas and is
 * invisible to semantics (finding `identicon-fallback-is-pixel-only.md`).
 */
fun locationSharingContact(
    hash: String,
    name: String,
): EnrichedContact =
    TestFactories
        .createEnrichedContact(destinationHash = hash, displayName = name)
        .copy(
            iconName = "account",
            iconForegroundColor = "FFFFFF",
            iconBackgroundColor = "1E88E5",
        )

/** Application string, so tests name string resources instead of copying prose. */
fun harnessResText(
    id: Int,
    vararg args: Any,
): String =
    ApplicationProvider
        .getApplicationContext<Application>()
        .getString(id, *args)

/**
 * Guards against a snapshot that captured the wrong root: the tree must still name the
 * [expected] strings the state is supposed to expose, not just an empty scaffold.
 */
fun assertTreeHasContent(
    tree: String,
    vararg expected: String,
) {
    val missing = expected.filterNot { tree.contains(it) }
    assertTrue(
        "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
        missing.isEmpty(),
    )
}

fun assertTreeLacksContent(
    tree: String,
    vararg forbidden: String,
) {
    val present = forbidden.filter { tree.contains(it) }
    assertTrue(
        "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
        present.isEmpty(),
    )
}

/**
 * Record-or-compare against the module's `src/test/resources/semantics/<name>.txt`, header line
 * included — the `# <state>` line is part of the golden, so a re-record that changes the
 * described state changes the file byte-for-byte and shows up in review.
 */
fun assertSemanticsSnapshot(
    name: String,
    state: String,
    tree: String,
) {
    val file = semanticsSnapshotFile(name)
    val contents = "# $state\n${tree.trimEnd()}\n"
    if (harnessRecordRequested()) {
        file.parentFile?.mkdirs()
        file.writeText(contents, Charsets.UTF_8)
        return
    }
    assertTrue(
        "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
        file.exists(),
    )
    assertTrue(
        "Semantics snapshot '${file.path}' is ${file.length()} bytes: an empty golden compares " +
            "against nothing and passes vacuously. Delete the file and re-record.",
        file.length() > 0L,
    )
    org.junit.Assert.assertEquals(
        "Semantics tree differs from snapshot '$name' " +
            "(re-record with -PrecordTexts if the change is intentional)",
        file.readText(Charsets.UTF_8).trim(),
        contents.trim(),
    )
}

/** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
fun harnessRecordRequested(): Boolean {
    val value = System.getProperty("recordTexts").orEmpty()
    return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
}

/** Resolves the module's snapshot dir from the repo root or module dir. */
fun semanticsSnapshotFile(name: String): File {
    val cwd = File("").absoluteFile
    val local = File(cwd, "src/test/resources/semantics/$name.txt")
    val moduleDir = if (System.getProperty("columba.test.module") == "ui") "ui" else "app"
    if (File(cwd, "settings.gradle.kts").exists()) {
        return File(cwd, "$moduleDir/src/test/resources/semantics/$name.txt")
    }
    if (local.isFile || File(cwd, "src").isDirectory) return local
    var dir: File = cwd
    while (File(dir, "settings.gradle.kts").let { !it.exists() } && dir.parentFile != null) {
        dir = dir.parentFile
    }
    return File(dir, "$moduleDir/src/test/resources/semantics/$name.txt")
}
