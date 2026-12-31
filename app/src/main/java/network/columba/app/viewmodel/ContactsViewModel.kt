package network.columba.app.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.ReceivedLocationRepository
import network.columba.app.domain.util.HexCodec
import network.columba.app.rns.api.model.NodeType
import network.columba.app.service.IdentityResolutionManager
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.RelayInfo
import network.columba.app.util.IdentityQrCodeUtils
import network.columba.app.util.validation.IdentityInput
import network.columba.app.util.validation.InputValidator
import network.columba.app.util.validation.ValidationResult
import network.columba.app.util.validation.messageResource
import javax.inject.Inject

@HiltViewModel
class ContactsViewModel
    @Inject
    constructor(
        private val contactRepository: ContactRepository,
        private val propagationNodeManager: PropagationNodeManager,
        private val receivedLocationRepository: ReceivedLocationRepository,
        private val identityResolutionManager: IdentityResolutionManager,
    ) : ViewModel() {
        companion object {
            private const val TAG = "ContactsViewModel"
        }

        // Search query state
        private val _searchQuery = MutableStateFlow("")
        val searchQuery: StateFlow<String> = _searchQuery

        // Contact-type filter state (GH issue #863). An empty set means "All":
        // no restriction, so contacts that never announced — and therefore have
        // no nodeType — stay visible. A non-empty set restricts the list to the
        // selected [NodeType]s (PEER / NODE / PROPAGATION_NODE / PHONE).
        private val _selectedContactTypes = MutableStateFlow<Set<NodeType>>(emptySet())
        val selectedContactTypes: StateFlow<Set<NodeType>> = _selectedContactTypes.asStateFlow()

        // Current relay info (includes isAutoSelected for showing "(auto)" badge)
        val currentRelayInfo: StateFlow<RelayInfo?> = propagationNodeManager.currentRelay

        // All enriched contacts (includes network status and conversation data)
        val contacts: StateFlow<List<EnrichedContact>> =
            contactRepository
                .getEnrichedContacts()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(),
                    initialValue = emptyList(),
                )

        // Filtered contacts based on the search query and the contact-type chips
        val filteredContacts: StateFlow<List<EnrichedContact>> =
            combine(
                contacts,
                searchQuery,
                _selectedContactTypes,
            ) { contacts, rawQuery, selectedTypes ->
                if (rawQuery.isBlank() && selectedTypes.isEmpty()) {
                    contacts
                } else {
                    // The search field preserves trailing spaces while typing, so trim at
                    // match time (mirrors AnnounceStreamViewModel's query.trim() before SQL).
                    val query = rawQuery.trim()
                    // Empty type set = All. `nodeType` is null for contacts that never
                    // announced, so those only survive the unfiltered view.
                    val typeNames = selectedTypes.mapTo(HashSet()) { it.name }
                    contacts.filter { contact ->
                        val matchesQuery =
                            query.isEmpty() ||
                                contact.displayName.contains(query, ignoreCase = true) ||
                                contact.destinationHash.contains(query, ignoreCase = true) ||
                                contact.announceName?.contains(query, ignoreCase = true) == true ||
                                contact.getTagsList().any { it.contains(query, ignoreCase = true) }
                        val matchesType = typeNames.isEmpty() || contact.nodeType in typeNames
                        matchesQuery && matchesType
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(),
                initialValue = emptyList(),
            )

        // Grouped contacts for section headers (relay, pinned, all), with loading state
        // onStart emits loading state each time flow is collected (tab switch, screen entry)
        val contactsState: StateFlow<ContactsState> =
            filteredContacts
                .map { contacts ->
                    val deduplicatedContacts = contacts.distinctBy { it.destinationHash.lowercase() }
                    val relay = deduplicatedContacts.find { it.isMyRelay }
                    Log.d(TAG, "ContactsState: ${deduplicatedContacts.size} filtered, hasRelay=${relay != null}")
                    ContactsState(
                        groupedContacts =
                            ContactGroups(
                                relay = relay,
                                pinned = deduplicatedContacts.filter { it.isPinned && !it.isMyRelay },
                                all = deduplicatedContacts.filterNot { it.isPinned || it.isMyRelay },
                            ),
                        isLoading = false,
                    )
                }.onStart {
                    emit(ContactsState(isLoading = true))
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(),
                    initialValue = ContactsState(isLoading = true),
                )

        // Contact count
        val contactCount: StateFlow<Int> =
            contactRepository
                .getContactCountFlow()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = 0,
                )

        /**
         * Update search query
         */
        fun onSearchQueryChanged(query: String) {
            _searchQuery.value = query
        }

        /**
         * Replace the contact-type filter. An empty set restores "All".
         * Chips are exclusive, so callers normally pass a single type.
         */
        fun updateSelectedContactTypes(types: Set<NodeType>) {
            _selectedContactTypes.value = types
        }

        /**
         * Add a contact from an announce (when user stars an announce)
         */
        fun addContactFromAnnounce(
            destinationHash: String,
            publicKey: ByteArray,
        ) {
            viewModelScope.launch {
                try {
                    contactRepository.addContactFromAnnounce(
                        destinationHash = destinationHash,
                        publicKey = publicKey,
                    )
                    Log.d(TAG, "Added contact from announce: $destinationHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to add contact from announce: $destinationHash", e)
                }
            }
        }

        /**
         * Add a contact from a QR code scan
         */
        fun addContactFromQrCode(
            qrData: String,
            nickname: String? = null,
        ) {
            viewModelScope.launch { saveScannedContact(qrData, nickname) }
        }

        val scannerIdentity by lazy { contactRepository.observeActiveIdentityHash() }

        sealed interface ScanSave {
            data object Idle : ScanSave

            data object Saving : ScanSave

            data object Failed : ScanSave

            data class Saved(
                val hash: String,
                val nickname: String?,
                val owner: String,
            ) : ScanSave
        }

        private val _scanSave = MutableStateFlow<ScanSave>(ScanSave.Idle)
        val scanSave = _scanSave.asStateFlow()

        fun confirmScannedContact(
            payload: String,
            nickname: String?,
            owner: String,
        ) {
            if (!_scanSave.compareAndSet(ScanSave.Idle, ScanSave.Saving)) return
            viewModelScope.launch {
                val hash = saveScannedContact(payload, nickname, owner)
                _scanSave.value = if (hash == null) ScanSave.Failed else ScanSave.Saved(hash, nickname, owner)
            }
        }

        fun consumeScanResult(result: ScanSave): Boolean =
            (result is ScanSave.Saved || result == ScanSave.Failed) && _scanSave.compareAndSet(result, ScanSave.Idle)

        private suspend fun saveScannedContact(
            qrData: String,
            nickname: String?,
            expectedOwner: String? = null,
        ): String? {
            val (hash, key) = decodeQrCode(qrData) ?: return null
            return hash.takeIf { contactRepository.addContactFromQrCode(hash, key, nickname, expectedOwner).isSuccess }
        }

        /**
         * Add a contact manually (paste lxma:// string or enter hash + key separately)
         */
        fun addContactManually(
            destinationHash: String,
            publicKey: ByteArray,
            nickname: String? = null,
        ) {
            viewModelScope.launch {
                try {
                    contactRepository.addContactManually(
                        destinationHash = destinationHash,
                        publicKey = publicKey,
                        nickname = nickname,
                    )
                    Log.d(TAG, "Added contact manually: $destinationHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to add contact manually: $destinationHash", e)
                }
            }
        }

        /**
         * Delete a contact
         */
        fun deleteContact(destinationHash: String) {
            viewModelScope.launch {
                try {
                    contactRepository.deleteContact(destinationHash)
                    Log.d(TAG, "Deleted contact: $destinationHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to delete contact: $destinationHash", e)
                }
            }
        }

        /**
         * Unset a relay contact and delete it.
         * @param autoSelectNew If true, auto-select a new relay (excluding the deleted one).
         */
        fun unsetRelayAndDelete(
            destinationHash: String,
            autoSelectNew: Boolean,
        ) {
            viewModelScope.launch {
                try {
                    contactRepository.deleteContact(destinationHash)
                    propagationNodeManager.onRelayDeleted(
                        autoSelectNew = autoSelectNew,
                        excludeHash = destinationHash,
                    )
                    Log.d(TAG, "Unset relay and deleted: $destinationHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to unset relay: $destinationHash", e)
                }
            }
        }

        /**
         * Update contact nickname
         */
        fun updateNickname(
            destinationHash: String,
            nickname: String?,
        ) {
            viewModelScope.launch {
                try {
                    contactRepository.updateNickname(destinationHash, nickname)
                    Log.d(TAG, "Updated nickname for $destinationHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to update nickname for $destinationHash", e)
                }
            }
        }

        /**
         * Update contact notes
         */
        fun updateNotes(
            destinationHash: String,
            notes: String?,
        ) {
            viewModelScope.launch {
                try {
                    contactRepository.updateNotes(destinationHash, notes)
                    Log.d(TAG, "Updated notes for $destinationHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to update notes for $destinationHash", e)
                }
            }
        }

        /**
         * Toggle pin status for a contact
         */
        fun togglePin(destinationHash: String) {
            viewModelScope.launch {
                try {
                    contactRepository.togglePin(destinationHash)
                    Log.d(TAG, "Toggled pin for $destinationHash")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to toggle pin for $destinationHash", e)
                }
            }
        }

        /**
         * Check if a contact already exists by destination hash.
         * Returns the existing contact if found, null otherwise.
         *
         * This method queries the database directly to avoid timing issues with the StateFlow.
         * If the contact exists in database but not in StateFlow, it fetches and creates a minimal EnrichedContact.
         */
        suspend fun checkContactExists(destinationHash: String): EnrichedContact? {
            return try {
                // First check the database directly (avoids timing/race conditions with StateFlow)
                val existsInDb = contactRepository.hasContact(destinationHash)
                if (!existsInDb) {
                    return null
                }

                // Contact exists in database, try to find it in the loaded contacts
                // Use case-insensitive comparison for safety
                val normalizedHash = destinationHash.lowercase()
                val fromStateFlow =
                    contacts.value.find {
                        it.destinationHash.lowercase() == normalizedHash
                    }

                // If found in StateFlow, return it
                if (fromStateFlow != null) {
                    return fromStateFlow
                }

                // Contact exists in DB but not in StateFlow yet (timing issue)
                // Fetch from database and create a minimal EnrichedContact
                val contactEntity = contactRepository.getContact(destinationHash)
                if (contactEntity != null) {
                    // Create a minimal EnrichedContact with just the basic info
                    EnrichedContact(
                        destinationHash = contactEntity.destinationHash,
                        publicKey = contactEntity.publicKey,
                        displayName = contactEntity.customNickname ?: contactEntity.destinationHash,
                        customNickname = contactEntity.customNickname,
                        announceName = null,
                        lastSeenTimestamp = null,
                        hops = null,
                        isOnline = false,
                        hasConversation = false,
                        unreadCount = 0,
                        lastMessageTimestamp = null,
                        notes = contactEntity.notes,
                        tags = contactEntity.tags,
                        addedTimestamp = contactEntity.addedTimestamp,
                        addedVia = contactEntity.addedVia,
                        isPinned = contactEntity.isPinned,
                        status = contactEntity.status,
                    )
                } else {
                    null
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to check if contact exists: $destinationHash", e)
                null
            }
        }

        /**
         * Decode QR code data and return the destination hash if valid.
         * This is used for checking duplicates before showing the confirmation dialog.
         */
        fun decodeQrCode(qrData: String): Pair<String, ByteArray>? =
            try {
                val decoded = IdentityQrCodeUtils.decodeFromQrString(qrData)
                if (decoded != null) {
                    val hashHex = HexCodec.encode(decoded.destinationHash)
                    Pair(hashHex, decoded.publicKey)
                } else {
                    null
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode QR code data", e)
                null
            }

        // ========== SIDEBAND IMPORT SUPPORT ==========

        /**
         * Add a contact from user input (supports both full lxma:// URL and hash-only).
         *
         * This method handles the unified input flow:
         * 1. Parses the input to determine format
         * 2. Checks for duplicate contacts
         * 3. For hash-only input, checks local caches for existing identity
         * 4. Adds contact as ACTIVE (if identity known) or PENDING_IDENTITY (if not)
         *
         * @param input The user's input (lxma:// URL or 32-char hex hash)
         * @param nickname Optional display name for the contact
         * @return AddContactResult indicating the outcome
         */
        suspend fun addContactFromInput(
            input: String,
            nickname: String? = null,
        ): AddContactResult {
            return try {
                // Step 1: Parse the input
                val parsed = InputValidator.parseIdentityInput(input)
                if (parsed is ValidationResult.Error) {
                    Log.w(TAG, "Input validation failed: ${parsed.reason}")
                    return AddContactResult.Error(
                        AddContactErrorReason.UNKNOWN,
                        UiMessage.Text(parsed.reason.messageResource(), parsed.args),
                    )
                }

                val identityInput = (parsed as ValidationResult.Success).value

                // Step 2: Get destination hash for duplicate check
                val destinationHash =
                    when (identityInput) {
                        is IdentityInput.FullIdentity -> identityInput.destinationHash
                        is IdentityInput.DestinationHashOnly -> identityInput.destinationHash
                    }

                // Step 3: Check for duplicate
                val existingContact = checkContactExists(destinationHash)
                if (existingContact != null) {
                    Log.d(TAG, "Contact already exists: $destinationHash")
                    return AddContactResult.AlreadyExists(existingContact)
                }

                // Step 4: Handle based on input type
                when (identityInput) {
                    is IdentityInput.FullIdentity -> {
                        // Full identity - add immediately as ACTIVE
                        val result =
                            contactRepository.addContactManually(
                                destinationHash = identityInput.destinationHash,
                                publicKey = identityInput.publicKey,
                                nickname = nickname,
                            )
                        if (result.isSuccess) {
                            Log.d(TAG, "Added contact with full identity: $destinationHash")
                            requestPathInBackground(identityInput.destinationHash)
                            AddContactResult.Success
                        } else {
                            val error = result.exceptionOrNull()?.message
                            Log.e(TAG, "Failed to add contact: ${error ?: "unknown"}")
                            AddContactResult.Error(AddContactErrorReason.UNKNOWN, error?.let(UiMessage::Raw))
                        }
                    }

                    is IdentityInput.DestinationHashOnly -> {
                        // Hash only - check announces first, then add as PENDING_IDENTITY if needed
                        val result =
                            contactRepository.addPendingContact(
                                destinationHash = identityInput.destinationHash,
                                nickname = nickname,
                            )
                        if (result.isSuccess) {
                            when (result.getOrNull()) {
                                is ContactRepository.AddPendingResult.ResolvedImmediately -> {
                                    Log.d(TAG, "Contact resolved from existing announce: $destinationHash")
                                    requestPathInBackground(identityInput.destinationHash)
                                    AddContactResult.Success
                                }
                                is ContactRepository.AddPendingResult.AddedAsPending -> {
                                    Log.d(TAG, "Added pending contact: $destinationHash")
                                    requestPathInBackground(identityInput.destinationHash)
                                    AddContactResult.PendingIdentity
                                }
                                null -> {
                                    Log.e(TAG, "Unexpected null result from addPendingContact")
                                    AddContactResult.Error(AddContactErrorReason.UNEXPECTED)
                                }
                            }
                        } else {
                            val error = result.exceptionOrNull()?.message
                            Log.e(TAG, "Failed to add pending contact: ${error ?: "unknown"}")
                            AddContactResult.Error(AddContactErrorReason.UNKNOWN, error?.let(UiMessage::Raw))
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error adding contact from input", e)
                AddContactResult.Error(AddContactErrorReason.UNKNOWN, e.message?.let(UiMessage::Raw))
            }
        }

        /** Kick off a background path request for a freshly added contact. */
        private fun requestPathInBackground(destinationHash: String) {
            viewModelScope.launch(Dispatchers.IO) {
                identityResolutionManager.requestPathForContact(destinationHash)
            }
        }

        /**
         * Retry identity resolution for a pending or unresolved contact.
         * Resets status to PENDING_IDENTITY and triggers a new network search.
         *
         * @param destinationHash The contact's destination hash
         */
        fun retryIdentityResolution(destinationHash: String) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val result = contactRepository.resetContactForRetry(destinationHash)
                    if (result.isSuccess) {
                        Log.d(TAG, "Reset contact for retry: $destinationHash")
                        identityResolutionManager.retryResolution(destinationHash)
                    } else {
                        Log.e(TAG, "Failed to reset contact for retry: ${result.exceptionOrNull()?.message}")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error retrying identity resolution", e)
                }
            }
        }

        /**
         * Get the latest known, non-expired location for a peer.
         * Returns a Pair(latitude, longitude) or null if no valid location is known.
         */
        suspend fun getContactLocation(destinationHash: String): Pair<Double, Double>? = receivedLocationRepository.getContactLocation(destinationHash)
    }
