package network.columba.app.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import network.columba.app.R
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.CustomThemeRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.service.ActiveConversationManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationHelperAnnouncementPolicyTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var realSettingsRepository: SettingsRepository
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var storeScope: CoroutineScope
    private lateinit var countingStore: CountingDataStore
    private val subscriptions = AtomicInteger()
    private val failNextRead = AtomicBoolean()
    private val postedNotifications = mutableListOf<Notification>()

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        notificationManager = mockk()
        every { notificationManager.createNotificationChannel(any()) } just Runs
        every { notificationManager.notify(any<Int>(), any<Notification>()) } answers {
            postedNotifications += secondArg<Notification>()
        }
        every {
            notificationManager.notify(any<String>(), any<Int>(), any<Notification>())
        } answers {
            postedNotifications += thirdArg<Notification>()
        }

        val customThemeRepository = mockk<CustomThemeRepository>()
        every { customThemeRepository.getAllThemes() } returns flowOf(emptyList())
        every { customThemeRepository.getThemeByIdFlow(any()) } returns flowOf(null)
        realSettingsRepository = SettingsRepository(context, customThemeRepository)

        storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val storeFile = File(temporaryFolder.root, "settings.preferences_pb")
        val delegate =
            PreferenceDataStoreFactory.create(
                scope = storeScope,
                produceFile = { storeFile },
            )
        countingStore = CountingDataStore(delegate, subscriptions, failNextRead)

        settingsRepository = mockk()
        coEvery { settingsRepository.announcementNotificationPolicy() } coAnswers {
            realSettingsRepository.announcementNotificationPolicy(countingStore.data)
        }
        notificationHelper =
            NotificationHelper(
                SystemServiceContext(context, notificationManager),
                settingsRepository,
                mockk<ActiveConversationManager>(),
            )
    }

    @After
    fun tearDown() {
        storeScope.cancel()
        clearAllMocks()
    }

    @Test
    fun `unset keys use the existing notification defaults`() =
        runTest {
            val policy = realSettingsRepository.announcementNotificationPolicy(countingStore.data)

            assertEquals(
                AnnouncementNotificationPolicy(
                    notificationsEnabled = true,
                    heardAnnounceEnabled = false,
                    directOnly = true,
                    excludeTcp = true,
                ),
                policy,
            )
            assertEquals(1, subscriptions.get())
        }

    @Test
    fun `eligible announce keeps destination intent and localized content`() =
        runTest {
            writePolicy()
            val destination = "aa0000000000000000000000000000aa"

            notificationHelper.notifyAnnounceHeard(
                destinationHash = destination,
                peerName = "Announcer",
                hops = 1,
                interfaceType = InterfaceType.RNODE,
            )

            assertEquals(1, postedNotifications.size)
            val notification = postedNotifications.single()
            assertEquals(
                context.getString(R.string.notif_announce_from, "Announcer"),
                notification.extras.getCharSequence(Notification.EXTRA_TITLE),
            )
            val hops =
                context.resources.getQuantityString(R.plurals.notif_hops, 1, 1)
            assertEquals(
                context.getString(
                    R.string.notif_via_hops,
                    InterfaceType.RNODE.displayLabel,
                    hops,
                ),
                notification.extras.getCharSequence(Notification.EXTRA_TEXT),
            )
            val intent = shadowOf(notification.contentIntent).savedIntent
            assertEquals(NotificationHelper.ACTION_OPEN_ANNOUNCE, intent.action)
            assertEquals(destination, intent.getStringExtra(NotificationHelper.EXTRA_DESTINATION_HASH))
            assertEquals(1, subscriptions.get())
        }

    @Test
    fun `disabled master and heard preferences build and post nothing`() =
        runTest {
            writePolicy(notificationsEnabled = false)
            notificationHelper.notifyAnnounceHeard("disabled-master", "Peer", hops = 1)
            writePolicy(notificationsEnabled = true, heardAnnounceEnabled = false)
            notificationHelper.notifyAnnounceHeard("disabled-heard", "Peer", hops = 1)

            assertTrue(postedNotifications.isEmpty())
            assertEquals(2, subscriptions.get())
        }

    @Test
    fun `permission is checked dynamically on every event`() =
        runTest {
            writePolicy()
            val app = shadowOf(context as Application)
            app.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            notificationHelper.notifyAnnounceHeard("denied", "Peer", hops = 1)
            assertTrue(postedNotifications.isEmpty())

            app.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            notificationHelper.notifyAnnounceHeard("granted", "Peer", hops = 1)
            assertEquals(1, postedNotifications.size)
            assertEquals(2, subscriptions.get())
        }

    @Test
    fun `completed multi key edits are visible to the next event`() =
        runTest {
            writePolicy()
            notificationHelper.notifyAnnounceHeard("before-disable", "Peer", hops = 1)
            writePolicy(notificationsEnabled = false, heardAnnounceEnabled = false)
            notificationHelper.notifyAnnounceHeard("after-disable", "Peer", hops = 1)
            writePolicy(notificationsEnabled = true, heardAnnounceEnabled = true)
            notificationHelper.notifyAnnounceHeard("after-enable", "Peer", hops = 1)

            assertEquals(2, postedNotifications.size)
            assertEquals(3, subscriptions.get())
        }

    @Test
    fun `a failed snapshot does not prevent a later event`() =
        runTest {
            writePolicy()
            failNextRead.set(true)

            assertThrows(IOException::class.java) {
                runBlocking {
                    notificationHelper.notifyAnnounceHeard("failed", "Peer", hops = 1)
                }
            }
            notificationHelper.notifyAnnounceHeard("after-failure", "Peer", hops = 1)

            assertEquals(1, postedNotifications.size)
            assertEquals(2, subscriptions.get())
        }

    @Test
    fun `one snapshot read per sequential event and burst`() =
        runTest {
            writePolicy()
            repeat(1_000) { index ->
                notificationHelper.notifyAnnounceHeard(
                    destinationHash = "peer-$index",
                    peerName = "Peer",
                    hops = 1,
                    interfaceType = InterfaceType.RNODE,
                )
            }
            assertEquals(1_000, postedNotifications.size)
            assertEquals(1_000, subscriptions.get())

            kotlinx.coroutines.coroutineScope {
                repeat(100) { index ->
                    launch {
                        notificationHelper.notifyAnnounceHeard(
                            destinationHash = "burst-$index",
                            peerName = "Peer",
                            hops = 1,
                            interfaceType = InterfaceType.RNODE,
                        )
                    }
                }
            }
            assertEquals(1_100, postedNotifications.size)
            assertEquals(1_100, subscriptions.get())
        }

    @Test
    fun `legacy four reads compare with one snapshot read`() =
        runTest {
            writePolicy()
            val legacyReads = AtomicInteger()
            val legacyData =
                flow {
                    legacyReads.incrementAndGet()
                    countingStore.data.collect { emit(it) }
                }
            val subscriptionsBefore = subscriptions.get()

            val notificationsEnabled = legacyData.first()[NOTIFICATIONS_ENABLED] ?: true
            val heardAnnounce = legacyData.first()[HEARD_ANNOUNCE] ?: false
            val directOnly = legacyData.first()[DIRECT_ONLY] ?: true
            val excludeTcp = legacyData.first()[EXCLUDE_TCP] ?: true

            assertEquals(4, legacyReads.get())
            assertEquals(4, subscriptions.get() - subscriptionsBefore)
            assertTrue(
                notificationsEnabled && heardAnnounce && !directOnly && !excludeTcp,
            )

            val beforeSnapshot = subscriptions.get()
            realSettingsRepository.announcementNotificationPolicy(countingStore.data)
            assertEquals(1, subscriptions.get() - beforeSnapshot)
        }

    private suspend fun writePolicy(
        notificationsEnabled: Boolean = true,
        heardAnnounceEnabled: Boolean = true,
        directOnly: Boolean = false,
        excludeTcp: Boolean = false,
    ) {
        countingStore.updateData {
            mutablePreferencesOf(
                NOTIFICATIONS_ENABLED to notificationsEnabled,
                HEARD_ANNOUNCE to heardAnnounceEnabled,
                DIRECT_ONLY to directOnly,
                EXCLUDE_TCP to excludeTcp,
            )
        }
    }

    private class CountingDataStore(
        private val delegate: DataStore<Preferences>,
        private val subscriptions: AtomicInteger,
        private val failNextRead: AtomicBoolean,
    ) : DataStore<Preferences> {
        override val data: Flow<Preferences> =
            flow {
                subscriptions.incrementAndGet()
                if (failNextRead.compareAndSet(true, false)) {
                    throw IOException("synthetic store failure")
                }
                delegate.data.collect { emit(it) }
            }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            delegate.updateData(transform)
    }

    private class SystemServiceContext(
        base: Context,
        private val notificationManager: NotificationManager,
    ) : ContextWrapper(base) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.NOTIFICATION_SERVICE) {
                notificationManager
            } else {
                super.getSystemService(name)
            }
    }

    private companion object {
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val HEARD_ANNOUNCE = booleanPreferencesKey("notification_heard_announce")
        val DIRECT_ONLY = booleanPreferencesKey("notification_announce_direct_only")
        val EXCLUDE_TCP = booleanPreferencesKey("notification_announce_exclude_tcp")
    }
}
