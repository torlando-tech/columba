package network.columba.app.test

import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.Conversation
import network.columba.app.data.repository.CustomThemeData
import network.columba.app.data.repository.ThemeColorSet
import network.columba.app.service.RelayInfo
import org.msgpack.core.MessagePack

/**
 * Factory functions for creating test objects with sensible defaults.
 * Shared across multiple test files for consistent test data.
 */
object TestFactories {
    const val TEST_IDENTITY_HASH = "test_identity_hash_123"
    const val TEST_DEST_HASH = "0123456789abcdef0123456789abcdef"
    const val TEST_DEST_HASH_2 = "fedcba9876543210fedcba9876543210"
    const val TEST_DEST_HASH_3 = "aabbccdd11223344aabbccdd11223344"
    val TEST_PUBLIC_KEY = ByteArray(64) { it.toByte() }

    fun createLocalIdentity(
        identityHash: String = TEST_IDENTITY_HASH,
        displayName: String = "Test Identity",
        isActive: Boolean = true,
    ) = LocalIdentityEntity(
        identityHash = identityHash,
        displayName = displayName,
        destinationHash = "dest_$identityHash",
        filePath = "/data/identity_$identityHash",
        createdTimestamp = System.currentTimeMillis(),
        lastUsedTimestamp = System.currentTimeMillis(),
        isActive = isActive,
    )

    /**
     * Configuration for creating test ContactEntity objects.
     */
    data class ContactConfig(
        val destinationHash: String = TEST_DEST_HASH,
        val identityHash: String = TEST_IDENTITY_HASH,
        val publicKey: ByteArray? = TEST_PUBLIC_KEY,
        val customNickname: String? = null,
        val status: ContactStatus = ContactStatus.ACTIVE,
        val isPinned: Boolean = false,
        val isMyRelay: Boolean = false,
        val addedVia: String = "MANUAL",
    )

    fun createContactEntity(config: ContactConfig = ContactConfig()) =
        ContactEntity(
            destinationHash = config.destinationHash,
            identityHash = config.identityHash,
            publicKey = config.publicKey,
            customNickname = config.customNickname,
            notes = null,
            tags = null,
            addedTimestamp = System.currentTimeMillis(),
            addedVia = config.addedVia,
            lastInteractionTimestamp = 0,
            isPinned = config.isPinned,
            status = config.status,
            isMyRelay = config.isMyRelay,
        )

    /** Convenience overload for simple cases. */
    fun createContactEntity(
        destinationHash: String = TEST_DEST_HASH,
        identityHash: String = TEST_IDENTITY_HASH,
        status: ContactStatus = ContactStatus.ACTIVE,
        isMyRelay: Boolean = false,
    ) = createContactEntity(
        ContactConfig(
            destinationHash = destinationHash,
            identityHash = identityHash,
            status = status,
            isMyRelay = isMyRelay,
        ),
    )

    /**
     * Configuration for creating test EnrichedContact objects.
     */
    data class EnrichedContactConfig(
        val destinationHash: String = TEST_DEST_HASH,
        val publicKey: ByteArray? = TEST_PUBLIC_KEY,
        val displayName: String = "Test Contact",
        val customNickname: String? = null,
        val announceName: String? = null,
        val lastSeenTimestamp: Long? = System.currentTimeMillis(),
        val isPinned: Boolean = false,
        val isMyRelay: Boolean = false,
        val status: ContactStatus = ContactStatus.ACTIVE,
        val hops: Int? = 1,
        val isOnline: Boolean = true,
        val nodeType: String? = "PEER",
        val hasConversation: Boolean = false,
        val unreadCount: Int = 0,
        val tags: String? = null,
    )

    fun createEnrichedContact(config: EnrichedContactConfig = EnrichedContactConfig()) =
        EnrichedContact(
            destinationHash = config.destinationHash,
            publicKey = config.publicKey,
            displayName = config.displayName,
            customNickname = config.customNickname,
            announceName = config.announceName ?: config.displayName,
            lastSeenTimestamp = config.lastSeenTimestamp,
            hops = config.hops,
            isOnline = config.isOnline,
            hasConversation = config.hasConversation,
            unreadCount = config.unreadCount,
            lastMessageTimestamp = null,
            notes = null,
            tags = config.tags,
            addedTimestamp = System.currentTimeMillis(),
            addedVia = "ANNOUNCE",
            isPinned = config.isPinned,
            status = config.status,
            isMyRelay = config.isMyRelay,
            nodeType = config.nodeType,
        )

    /** Convenience overload for simple cases. */
    fun createEnrichedContact(
        destinationHash: String = TEST_DEST_HASH,
        displayName: String = "Test Contact",
        status: ContactStatus = ContactStatus.ACTIVE,
        isMyRelay: Boolean = false,
        isPinned: Boolean = false,
    ) = createEnrichedContact(
        EnrichedContactConfig(
            destinationHash = destinationHash,
            displayName = displayName,
            status = status,
            isMyRelay = isMyRelay,
            isPinned = isPinned,
        ),
    )

    @Suppress("LongParameterList")
    fun createRelayInfo(
        destinationHash: String = TEST_DEST_HASH,
        displayName: String = "Test Relay",
        hops: Int = 1,
        isAutoSelected: Boolean = true,
        lastSeenTimestamp: Long = System.currentTimeMillis(),
    ) = RelayInfo(
        destinationHash = destinationHash,
        displayName = displayName,
        hops = hops,
        isAutoSelected = isAutoSelected,
        lastSeenTimestamp = lastSeenTimestamp,
    )

    /**
     * Pack a modern LXMF propagation-node announce app_data payload (array index 0 legacy
     * flag, index 6 metadata map). Defaults produce the valid `lxmd` 1.3.2 announce; passing
     * null for [implementationName] / [version] omits that metadata key for rejection tests.
     */
    fun createPropagationNodeAppData(
        legacyFlag: Boolean = false,
        implementationName: String? = "lxmd",
        version: String? = "1.3.2",
    ): ByteArray {
        val packer = MessagePack.newDefaultBufferPacker()
        packer.packArrayHeader(7)
        packer.packBoolean(legacyFlag)
        packer.packLong(0L)
        packer.packBoolean(false)
        packer.packInt(1)
        packer.packInt(1)
        packer.packArrayHeader(3)
        packer.packInt(10)
        packer.packInt(2)
        packer.packInt(11)
        val entries =
            listOfNotNull(
                version?.let { 0x00 to it },
                implementationName?.let { 0xFE to it },
            )
        packer.packMapHeader(entries.size)
        for ((key, value) in entries) {
            packer.packInt(key)
            packer.packString(value)
        }
        return packer.toByteArray()
    }

    @Suppress("LongParameterList") // pre-existing 10-arg factory; flagged only in the wave-B tree
    fun createAnnounce(
        destinationHash: String = TEST_DEST_HASH,
        peerName: String = "Test Peer",
        publicKey: ByteArray = TEST_PUBLIC_KEY,
        hops: Int = 1,
        nodeType: String = "PROPAGATION_NODE",
        lastSeenTimestamp: Long = System.currentTimeMillis(),
        isFavorite: Boolean = false,
        receivingInterface: String? = null,
        receivingInterfaceType: String? = null,
        recentInterfaceTypes: Set<InterfaceType> = emptySet(),
        appData: ByteArray? = defaultAnnounceAppData(nodeType),
    ) = Announce(
        destinationHash = destinationHash,
        peerName = peerName,
        publicKey = publicKey,
        appData = appData,
        hops = hops,
        lastSeenTimestamp = lastSeenTimestamp,
        nodeType = nodeType,
        receivingInterface = receivingInterface,
        receivingInterfaceType = receivingInterfaceType,
        recentInterfaceTypes = recentInterfaceTypes,
        isFavorite = isFavorite,
    )

    private fun defaultAnnounceAppData(nodeType: String): ByteArray? = if (nodeType == "PROPAGATION_NODE") createPropagationNodeAppData() else null

    /**
     * Create a test Conversation object for ChatsScreen testing.
     */
    fun createConversation(
        peerHash: String = TEST_DEST_HASH,
        peerName: String = "Test Peer",
        peerPublicKey: ByteArray? = TEST_PUBLIC_KEY,
        displayName: String = peerName,
        lastMessage: String = "Hello",
        lastMessageTimestamp: Long = System.currentTimeMillis(),
        unreadCount: Int = 0,
    ) = Conversation(
        peerHash = peerHash,
        peerName = peerName,
        displayName = displayName,
        peerPublicKey = peerPublicKey,
        lastMessage = lastMessage,
        lastMessageTimestamp = lastMessageTimestamp,
        unreadCount = unreadCount,
    )

    /**
     * Create multiple test conversations for list testing.
     */
    fun createMultipleConversations(count: Int = 3): List<Conversation> =
        (0 until count).map { i ->
            createConversation(
                peerHash = "peer_hash_$i",
                peerName = "Peer $i",
                lastMessage = "Message from peer $i",
                lastMessageTimestamp = System.currentTimeMillis() - (i * 60_000L),
                unreadCount = i,
            )
        }

    /**
     * One palette reused for both modes: callers build a [CustomThemeData] to render a screen, and the
     * screens read these values back out as swatches rather than resolving a Material scheme.
     */
    val TEST_THEME_COLORS =
        ThemeColorSet(
            primary = 0xFF6200EE.toInt(),
            onPrimary = 0xFFFFFFFF.toInt(),
            primaryContainer = 0xFF3700B3.toInt(),
            onPrimaryContainer = 0xFFFFFFFF.toInt(),
            secondary = 0xFF03DAC6.toInt(),
            onSecondary = 0xFF000000.toInt(),
            secondaryContainer = 0xFF018786.toInt(),
            onSecondaryContainer = 0xFFFFFFFF.toInt(),
            tertiary = 0xFFCF6679.toInt(),
            onTertiary = 0xFF000000.toInt(),
            tertiaryContainer = 0xFFB00020.toInt(),
            onTertiaryContainer = 0xFFFFFFFF.toInt(),
            error = 0xFFB00020.toInt(),
            onError = 0xFFFFFFFF.toInt(),
            errorContainer = 0xFFF9DEDC.toInt(),
            onErrorContainer = 0xFF410E0B.toInt(),
            background = 0xFFFFFFFF.toInt(),
            onBackground = 0xFF000000.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            onSurface = 0xFF000000.toInt(),
            surfaceVariant = 0xFFF5F5F5.toInt(),
            onSurfaceVariant = 0xFF666666.toInt(),
            outline = 0xFF999999.toInt(),
            outlineVariant = 0xFFCCCCCC.toInt(),
        )

    fun createCustomTheme(
        id: Long = 1L,
        name: String = "Test Theme",
        description: String = "Test theme description",
    ) = CustomThemeData(
        id = id,
        name = name,
        description = description,
        seedPrimary = 0xFF6200EE.toInt(),
        seedSecondary = 0xFF03DAC6.toInt(),
        seedTertiary = 0xFFB00020.toInt(),
        lightColors = TEST_THEME_COLORS,
        darkColors = TEST_THEME_COLORS,
        baseTheme = null,
        createdTimestamp = 1000L,
        modifiedTimestamp = 2000L,
    )
}
