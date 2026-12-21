package network.columba.app.navigation

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.rememberNavController
import androidx.paging.PagingData
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.service.PropagationNodeManager
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.ContactsViewModel
import network.columba.app.viewmodel.MapViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en")
class ContactsNetworkTabTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun filteredWindowRefreshesOnlyOnNetworkTabEvenOffline() {
        val core = mockk<RnsCore>()
        every { core.networkStatus } returns MutableStateFlow(NetworkStatus.SHUTDOWN)
        coEvery { core.isTransportEnabled() } returns false
        val contacts = mockk<ContactRepository>()
        every { contacts.getEnrichedContacts() } returns flowOf(emptyList())
        every { contacts.getContactCountFlow() } returns flowOf(0)
        val relay = mockk<PropagationNodeManager>()
        every { relay.currentRelay } returns MutableStateFlow(null)
        val repository = mockk<AnnounceRepository>()
        every { repository.getAnnounceCountFlow() } returns flowOf(0)
        every { repository.observeAnnounceCountNewerThan(any(), any(), any(), any(), any()) } returns flowOf(0)
        coEvery { repository.getArrivalFloor(any(), any(), any()) } returns null
        var pageLoads = 0
        every { repository.getAnnouncesPaged(any(), any(), any()) } answers {
            pageLoads++
            flowOf(PagingData.empty())
        }

        // Populate the destination store before ContactsBinding resolves its two ViewModels.
        val factory =
            viewModelFactory {
                initializer { ContactsViewModel(contacts, relay, mockk(), mockk()) }
                initializer { AnnounceStreamViewModel(core, repository, contacts, relay, mockk(), mockk(), mockk()) }
            }
        val destination = object : ViewModelStoreOwner by compose.activity {}
        val provider = ViewModelProvider(destination, factory)
        provider[ContactsViewModel::class.java]
        val stream = provider[AnnounceStreamViewModel::class.java]
        stream.updateSelectedInterfaceTypes(setOf(InterfaceType.RNODE))
        val map = mockk<MapViewModel>()
        compose.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides destination) {
                ContactsBinding(null, {}, rememberNavController(), map)
            }
        }

        fun tick() {
            compose.waitForIdle()
            shadowOf(Looper.getMainLooper()).idleFor(AnnounceStreamViewModel.updateIntervalMs + 1, TimeUnit.MILLISECONDS)
            compose.waitForIdle()
        }

        tick()
        assertFalse(stream.windowRefreshPending.value)
        compose.onNodeWithText("Network (0)").performClick()
        compose.waitForIdle()
        assertEquals(1, pageLoads)
        tick()
        // At the top of the list, AnnounceStreamContent consumes the expiry request.
        assertEquals(2, pageLoads)
        assertFalse(stream.windowRefreshPending.value)
        compose.onNodeWithText("My Contacts (0)").performClick()
        tick()
        assertEquals(2, pageLoads)
        assertFalse(stream.windowRefreshPending.value)
    }
}
