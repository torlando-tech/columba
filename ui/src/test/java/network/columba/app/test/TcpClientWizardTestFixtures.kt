// MIGRATED-COPY of app/src/test/java/network/columba/app/test/TcpClientWizardTestFixtures.kt; dedupe in cleanup wave
package network.columba.app.test

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.ui.screens.tcpclient.ReviewConfigureStep
import network.columba.app.ui.screens.tcpclient.ServerSelectionStep
import network.columba.app.ui.screens.tcpclient.TcpClientWizardScreen
import network.columba.app.viewmodel.TcpClientWizardState
import network.columba.app.viewmodel.TcpClientWizardStep
import network.columba.app.viewmodel.UiMessage

/**
 * Test fixtures for TCP Client Wizard UI tests.
 */
object TcpClientWizardTestFixtures {
    val testServer =
        TcpCommunityServer(
            name = "Test Server",
            host = "test.example.com",
            port = 4242,
        )

    val anotherTestServer =
        TcpCommunityServer(
            name = "Another Server",
            host = "another.example.com",
            port = 5000,
        )

    val testServers = listOf(testServer, anotherTestServer)

    // Convenience methods for common state configurations
    fun serverSelectionState(
        selectedServer: TcpCommunityServer? = null,
        isCustomMode: Boolean = false,
    ) = TcpClientWizardState(
        currentStep = TcpClientWizardStep.SERVER_SELECTION,
        selectedServer = selectedServer,
        isCustomMode = isCustomMode,
    )

    fun reviewConfigureState(
        selectedServer: TcpCommunityServer? = testServer,
        isCustomMode: Boolean = false,
        interfaceName: String = selectedServer?.name.orEmpty(),
        targetHost: String = selectedServer?.host.orEmpty(),
        targetPort: String = selectedServer?.port?.toString().orEmpty(),
        kissFraming: Boolean = false,
        fixedMtu: String = "",
    ) = TcpClientWizardState(
        currentStep = TcpClientWizardStep.REVIEW_CONFIGURE,
        selectedServer = selectedServer,
        isCustomMode = isCustomMode,
        interfaceName = interfaceName,
        targetHost = targetHost,
        targetPort = targetPort,
        kissFraming = kissFraming,
        fixedMtu = fixedMtu,
    )

    fun customModeReviewState(
        interfaceName: String = "",
        targetHost: String = "",
        targetPort: String = "",
    ) = TcpClientWizardState(
        currentStep = TcpClientWizardStep.REVIEW_CONFIGURE,
        selectedServer = null,
        isCustomMode = true,
        interfaceName = interfaceName,
        targetHost = targetHost,
        targetPort = targetPort,
    )

    fun savingState() =
        TcpClientWizardState(
            currentStep = TcpClientWizardStep.REVIEW_CONFIGURE,
            selectedServer = testServer,
            interfaceName = testServer.name,
            targetHost = testServer.host,
            targetPort = testServer.port.toString(),
            isSaving = true,
        )

    fun errorState(errorMessage: String = "Test error") =
        TcpClientWizardState(
            currentStep = TcpClientWizardStep.REVIEW_CONFIGURE,
            selectedServer = testServer,
            interfaceName = testServer.name,
            targetHost = testServer.host,
            targetPort = testServer.port.toString(),
            saveError = UiMessage.Raw(errorMessage),
        )

    fun successState() =
        TcpClientWizardState(
            currentStep = TcpClientWizardStep.REVIEW_CONFIGURE,
            selectedServer = testServer,
            interfaceName = testServer.name,
            targetHost = testServer.host,
            targetPort = testServer.port.toString(),
            saveSuccess = true,
        )
}

/** One recorded ViewModel-bound callback: the method name plus its arguments, in order. */
data class RecordedCall(
    val name: String,
    val args: List<Any?>,
)

/**
 * A recording stand-in for [network.columba.app.viewmodel.TcpClientWizardViewModel] used by the
 * wizard's harness tests: the same state flow plus one recorded-callback list per ViewModel method,
 * so a test's construction code survives the screen/step seam (state + callbacks) without MockK.
 *
 * Callbacks record `"name(arg)"` strings in [calls]; `canProceed` is a lever ([proceeds]), and the
 * community catalog is a lever too ([communityServers]) because the reachability rigs pin longer lists.
 */
class RecordingTcpClientWizardViewModel(initial: TcpClientWizardState) {
    val state = MutableStateFlow(initial)

    /** Every callback invocation, in order. */
    val calls = mutableListOf<RecordedCall>()

    /** What [canProceed] reports; the shell must pass it through unchanged. */
    var proceeds: Boolean = true

    /** The community catalog the step lists; the rigs pin longer lists than the fixtures'. */
    var communityServers: List<TcpCommunityServer> = TcpClientWizardTestFixtures.testServers

    private val hooks = mutableListOf<Pair<String, (TcpClientWizardState, Any?) -> TcpClientWizardState>>()

    /**
     * Make [name] behave like the ViewModel member it stands in for: record the call and apply
     * [transform] to the state, so tests that drive a live round-trip (toggle -> state change ->
     * recompose) keep their flow through the recording seam.
     */
    fun onRecord(
        name: String,
        transform: (TcpClientWizardState) -> TcpClientWizardState,
    ) {
        hooks += name to { state, _ -> transform(state) }
    }

    /** Same as [onRecord] for callbacks that carry an argument into the state change. */
    fun onRecord(
        name: String,
        transform: (TcpClientWizardState, Any?) -> TcpClientWizardState,
    ) {
        hooks += name to transform
    }

    private fun record(
        name: String,
        args: List<Any?>,
    ) {
        calls += RecordedCall(name, args)
        for ((hookName, transform) in hooks) {
            if (hookName == name) {
                state.value = transform(state.value, args.firstOrNull())
            }
        }
    }

    fun loadExistingInterface(interfaceId: Long) = record("loadExistingInterface", listOf(interfaceId))

    fun setInitialValues(
        host: String,
        port: Int,
        name: String,
        ifacNetname: String? = null,
        ifacNetkey: String? = null,
    ) = record("setInitialValues", listOf(host, port, name, ifacNetname, ifacNetkey))

    fun selectServer(server: TcpCommunityServer) = record("selectServer", listOf(server))

    fun enableCustomMode() = record("enableCustomMode", emptyList())

    fun setNetworkName(value: String) = record("setNetworkName", listOf(value))

    fun setPassphrase(value: String) = record("setPassphrase", listOf(value))

    fun togglePassphraseVisibility() = record("togglePassphraseVisibility", emptyList())

    fun toggleBootstrapOnly(enabled: Boolean) = record("toggleBootstrapOnly", listOf(enabled))

    fun toggleKissFraming(enabled: Boolean) = record("toggleKissFraming", listOf(enabled))

    fun updateFixedMtu(value: String) = record("updateFixedMtu", listOf(value))

    fun updateInterfaceName(value: String) = record("updateInterfaceName", listOf(value))

    fun updateTargetHost(value: String) = record("updateTargetHost", listOf(value))

    fun updateTargetPort(value: String) = record("updateTargetPort", listOf(value))

    fun toggleSocksProxy(enabled: Boolean) = record("toggleSocksProxy", listOf(enabled))

    fun updateSocksProxyHost(value: String) = record("updateSocksProxyHost", listOf(value))

    fun updateSocksProxyPort(value: String) = record("updateSocksProxyPort", listOf(value))

    fun updateNetworkRestriction(value: String) = record("updateNetworkRestriction", listOf(value))

    fun updateInterfaceMode(value: String) = record("updateInterfaceMode", listOf(value))

    fun goToNextStep() = record("goToNextStep", emptyList())

    fun goToPreviousStep() = record("goToPreviousStep", emptyList())

    fun consumeSaveSuccess() = record("consumeSaveSuccess", emptyList())

    fun saveConfiguration() = record("saveConfiguration", emptyList())

    fun clearSaveError() = record("clearSaveError", emptyList())

    fun canProceed(): Boolean = proceeds
}

/** Render the production [TcpClientWizardScreen] wired to this recording stand-in. */
@Composable
fun RecordingTcpClientWizardViewModel.wizardScreen(
    onNavigateBack: () -> Unit = {},
    onComplete: () -> Unit = {},
    interfaceId: Long? = null,
    initialHost: String? = null,
    initialPort: Int? = null,
    initialName: String? = null,
    initialIfacNetname: String? = null,
    initialIfacNetkey: String? = null,
) {
    val state by this.state.collectAsState()
    TcpClientWizardScreen(
        state = state,
        communityServers = communityServers,
        onNavigateBack = onNavigateBack,
        onComplete = onComplete,
        interfaceId = interfaceId,
        initialHost = initialHost,
        initialPort = initialPort,
        initialName = initialName,
        initialIfacNetname = initialIfacNetname,
        initialIfacNetkey = initialIfacNetkey,
        onLoadExistingInterface = ::loadExistingInterface,
        onSetInitialValues = ::setInitialValues,
        onGoToPreviousStep = ::goToPreviousStep,
        onGoToNextStep = ::goToNextStep,
        onSaveConfiguration = ::saveConfiguration,
        onConsumeSaveSuccess = ::consumeSaveSuccess,
        onClearSaveError = ::clearSaveError,
        canProceed = ::canProceed,
        onSelectServer = ::selectServer,
        onEnableCustomMode = ::enableCustomMode,
        onInterfaceNameChange = ::updateInterfaceName,
        onTargetHostChange = ::updateTargetHost,
        onTargetPortChange = ::updateTargetPort,
        onNetworkNameChange = ::setNetworkName,
        onPassphraseChange = ::setPassphrase,
        onPassphraseVisibilityToggle = ::togglePassphraseVisibility,
        onNetworkRestrictionChange = ::updateNetworkRestriction,
        onInterfaceModeChange = ::updateInterfaceMode,
        onBootstrapOnlyToggle = ::toggleBootstrapOnly,
        onSocksProxyToggle = ::toggleSocksProxy,
        onSocksProxyHostChange = ::updateSocksProxyHost,
        onSocksProxyPortChange = ::updateSocksProxyPort,
        onKissFramingToggle = ::toggleKissFraming,
        onFixedMtuChange = ::updateFixedMtu,
    )
}

/** Render the production [ServerSelectionStep] wired to this recording stand-in. */
@Composable
fun RecordingTcpClientWizardViewModel.serverSelectionStep() {
    val state by this.state.collectAsState()
    ServerSelectionStep(
        state = state,
        servers = communityServers,
        onSelectServer = ::selectServer,
        onEnableCustomMode = ::enableCustomMode,
    )
}

/** Render the production [ReviewConfigureStep] wired to this recording stand-in. */
@Composable
fun RecordingTcpClientWizardViewModel.reviewConfigureStep() {
    val state by this.state.collectAsState()
    ReviewConfigureStep(
        state = state,
        onInterfaceNameChange = ::updateInterfaceName,
        onTargetHostChange = ::updateTargetHost,
        onTargetPortChange = ::updateTargetPort,
        onNetworkNameChange = ::setNetworkName,
        onPassphraseChange = ::setPassphrase,
        onPassphraseVisibilityToggle = ::togglePassphraseVisibility,
        onNetworkRestrictionChange = ::updateNetworkRestriction,
        onInterfaceModeChange = ::updateInterfaceMode,
        onBootstrapOnlyToggle = ::toggleBootstrapOnly,
        onSocksProxyToggle = ::toggleSocksProxy,
        onSocksProxyHostChange = ::updateSocksProxyHost,
        onSocksProxyPortChange = ::updateSocksProxyPort,
        onKissFramingToggle = ::toggleKissFraming,
        onFixedMtuChange = ::updateFixedMtu,
    )
}
