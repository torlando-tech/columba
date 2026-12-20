package network.columba.app.data.crypto

import android.content.Context
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import network.columba.app.data.db.dao.LocalIdentityDao
import network.columba.app.data.db.entity.LocalIdentityEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides decrypted identity key data at runtime.
 *
 * This class manages:
 * - Decryption of identity keys on demand
 * - In-memory caching of decrypted keys (cleared on app background)
 * - Temporary file handling for Python/Reticulum compatibility
 * - Password verification and protection management
 *
 * Usage:
 * ```
 * val keyData = keyProvider.getDecryptedKeyData(identityHash).getOrThrow()
 * // Use keyData...
 * // The key is automatically cached and wiped when app goes to background
 * ```
 */
@Suppress("TooManyFunctions") // Key management API requires many related functions
@Singleton
class IdentityKeyProvider
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val identityDao: LocalIdentityDao,
        private val encryptor: IdentityKeyEncryptor,
    ) : DefaultLifecycleObserver {
        companion object {
            private const val TAG = "IdentityKeyProvider"
            private const val TEMP_KEY_DIR = "temp_keys"
        }

        // In-memory cache of decrypted keys (identityHash -> keyData)
        private val keyCache = ConcurrentHashMap<String, ByteArray>()

        // Lock for thread-safe cache operations (ReentrantLock works from both
        // suspend and non-suspend contexts, unlike coroutine Mutex)
        private val cacheLock = ReentrantLock()

        // Track active temp files for cleanup
        private val activeTempFiles = ConcurrentHashMap<String, File>()

        private val secureRandom = SecureRandom()

        init {
            // Register for lifecycle events to clear cache when app goes to background
            ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        }

        /**
         * Get decrypted key data for an identity.
         *
         * @param identityHash The identity to get key data for
         * @param password Optional password if the identity is password-protected
         * @return Result containing the 64-byte decrypted key data
         */
        suspend fun getDecryptedKeyData(
            identityHash: String,
            password: CharArray? = null,
        ): Result<ByteArray> =
            withContext(Dispatchers.IO) {
                // Check cache first (under lock to prevent onStop from wiping mid-copy)
                cacheLock.withLock {
                    keyCache[identityHash]?.let { cachedKey ->
                        return@withContext Result.success(cachedKey.copyOf())
                    }
                }

                try {
                    val identity =
                        identityDao.getIdentity(identityHash)
                            ?: return@withContext Result.failure(
                                KeyNotFoundException("Identity not found: ${identityHash.take(8)}..."),
                            )

                    val keyData = decryptIdentityKey(identity, password)
                    if (keyData != null) {
                        // Cache the key (a copy, so we can wipe the cache independently)
                        cacheLock.withLock {
                            keyCache[identityHash] = keyData.copyOf()
                        }
                        Result.success(keyData)
                    } else {
                        Result.failure(KeyNotFoundException("No key data available for identity"))
                    }
                } catch (e: WrongPasswordException) {
                    Result.failure(e)
                } catch (e: CorruptedKeyException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to get key data for ${identityHash.take(8)}...", e)
                    Result.failure(e)
                }
            }

        /**
         * Get the portable encrypted form of a password-protected identity's
         * key — the inner password blob, restorable on any device — without
         * needing the password. Only possible for v3 storage (device layer
         * outermost); legacy v2 blobs keep their password layer outermost and
         * cannot be peeled without the password.
         */
        suspend fun getPortableEncryptedKeyData(identityHash: String): Result<ByteArray> =
            withContext(Dispatchers.IO) {
                try {
                    val identity =
                        identityDao.getIdentity(identityHash)
                            ?: return@withContext Result.failure(
                                KeyNotFoundException("Identity not found: ${identityHash.take(8)}..."),
                            )

                    if (identity.keyEncryptionVersion != IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()) {
                        return@withContext Result.failure(
                            IllegalStateException(
                                "Identity key is not in portable encrypted form (v3); password required to export",
                            ),
                        )
                    }

                    val encryptedData = identity.encryptedKeyData
                        ?: return@withContext Result.failure(
                            CorruptedKeyException("No encrypted key data for password-protected identity"),
                        )

                    Result.success(encryptor.peelToPortableEncrypted(encryptedData))
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to peel portable key for ${identityHash.take(8)}...", e)
                    Result.failure(e)
                }
            }

        /**
         * Verify and unwrap a portable password blob with the identity's
         * password. Used on import of individually exported encrypted key
         * files, where the identity hash can only be derived after unwrap.
         */
        fun decryptPortableBlob(
            portableBlob: ByteArray,
            password: CharArray,
        ): ByteArray = encryptor.decryptFromExport(portableBlob, password)

        /**
         * Check if an identity requires a password to unlock.
         */
        suspend fun requiresPassword(identityHash: String): Boolean =
            withContext(Dispatchers.IO) {
                val identity = identityDao.getIdentity(identityHash) ?: return@withContext false
                identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt() ||
                    identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()
            }

        /**
         * Check if a password is correct for a password-protected identity.
         */
        suspend fun verifyPassword(
            identityHash: String,
            password: CharArray,
        ): Boolean =
            withContext(Dispatchers.IO) {
                val identity = identityDao.getIdentity(identityHash) ?: return@withContext false

                if (identity.keyEncryptionVersion != IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt() &&
                    identity.keyEncryptionVersion != IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()
                ) {
                    return@withContext true // Not password protected
                }

                val salt = identity.passwordSalt
                val expectedHash = identity.passwordVerificationHash
                if (salt != null && expectedHash != null) {
                    encryptor.verifyPassword(password, salt, expectedHash)
                } else {
                    // Portable (v3) blobs imported from another device carry no
                    // verification hash — it cannot be derived without the
                    // password. The decrypt attempt itself is the verification:
                    // only the correct password unwraps the blob. Decrypt from
                    // the stored bytes directly — the cache-first getter would
                    // accept any password once the key is already cached.
                    try {
                        decryptIdentityKey(identity, password) != null
                    } catch (_: WrongPasswordException) {
                        false
                    } catch (_: CorruptedKeyException) {
                        false
                    }
                }
            }

        /**
         * Enable password protection on an identity.
         *
         * @param identityHash The identity to protect
         * @param password The password to use
         * @return Result indicating success or failure
         */
        suspend fun enablePasswordProtection(
            identityHash: String,
            password: CharArray,
        ): Result<Unit> =
            withContext(Dispatchers.IO) {
                try {
                    val identity =
                        identityDao.getIdentity(identityHash)
                            ?: return@withContext Result.failure(KeyNotFoundException("Identity not found"))

                    // Get current encrypted data
                    val currentEncryptedData =
                        identity.encryptedKeyData
                            ?: return@withContext Result.failure(
                                IllegalStateException("Identity not yet encrypted with device key"),
                            )

                    if (identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt() ||
                        identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()
                    ) {
                        return@withContext Result.failure(
                            IllegalStateException("Identity is already password protected"),
                        )
                    }

                    // Get salt for password verification (reuse from encryption or generate new)
                    val salt = ByteArray(32)
                    secureRandom.nextBytes(salt)

                    // Create password verification hash
                    val verificationHash = encryptor.createPasswordVerificationHash(password, salt)

                    // Add password protection as a v3 portable layer: device
                    // layer outermost, portable password blob innermost, so the
                    // stored key can be exported without the password.
                    val plainKeyData = encryptor.decryptWithDeviceKey(currentEncryptedData)
                    val passwordEncrypted = encryptor.encryptForLocalStore(plainKeyData, password)

                    // Update database
                    identityDao.updatePasswordProtection(
                        identityHash = identityHash,
                        encryptedKeyData = passwordEncrypted,
                        version = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                        passwordSalt = salt,
                        passwordVerificationHash = verificationHash,
                    )

                    // Clear cache for this identity (will need password next time)
                    clearCachedKey(identityHash)

                    Log.i(TAG, "Enabled password protection for ${identityHash.take(8)}...")
                    Result.success(Unit)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to enable password protection", e)
                    Result.failure(e)
                }
            }

        /**
         * Load an identity that must be password-protected (v2 or v3) and
         * return it with its encrypted key data. Shared by the disable and
         * change-password flows.
         */
        private suspend fun loadProtectedIdentity(
            identityHash: String,
        ): Result<Pair<LocalIdentityEntity, ByteArray>> =
            withContext(Dispatchers.IO) {
                val identity =
                    identityDao.getIdentity(identityHash)
                        ?: return@withContext Result.failure(KeyNotFoundException("Identity not found"))

                if (identity.keyEncryptionVersion != IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt() &&
                    identity.keyEncryptionVersion != IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()
                ) {
                    return@withContext Result.failure(
                        IllegalStateException("Identity is not password protected"),
                    )
                }

                val encryptedData =
                    identity.encryptedKeyData
                        ?: return@withContext Result.failure(IllegalStateException("No encrypted data"))

                Result.success(identity to encryptedData)
            }

        /**
         * Disable password protection on an identity.
         *
         * @param identityHash The identity to unprotect
         * @param currentPassword The current password
         * @return Result indicating success or failure
         */
        suspend fun disablePasswordProtection(
            identityHash: String,
            currentPassword: CharArray,
        ): Result<Unit> =
            withContext(Dispatchers.IO) {
                try {
                    val (identity, encryptedData) = loadProtectedIdentity(identityHash).getOrThrow()

                    // Remove password protection
                    val deviceOnlyEncrypted =
                        if (identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()) {
                            val plainKeyData = encryptor.decryptForLocalStore(encryptedData, currentPassword)
                            encryptor.encryptWithDeviceKey(plainKeyData)
                        } else {
                            encryptor.removePasswordProtection(encryptedData, currentPassword)
                        }

                    // Update database: set device-only key data and clear password metadata
                    identityDao.clearPasswordProtection(
                        identityHash = identityHash,
                        encryptedKeyData = deviceOnlyEncrypted,
                        version = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                    )

                    Log.i(TAG, "Disabled password protection for ${identityHash.take(8)}...")
                    Result.success(Unit)
                } catch (e: WrongPasswordException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to disable password protection", e)
                    Result.failure(e)
                }
            }

        /**
         * Change the password on a password-protected identity.
         */
        suspend fun changePassword(
            identityHash: String,
            oldPassword: CharArray,
            newPassword: CharArray,
        ): Result<Unit> =
            withContext(Dispatchers.IO) {
                try {
                    val (identity, encryptedData) = loadProtectedIdentity(identityHash).getOrThrow()

                    // Change password
                    val newEncrypted =
                        if (identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()) {
                            val plainKeyData = encryptor.decryptForLocalStore(encryptedData, oldPassword)
                            encryptor.encryptForLocalStore(plainKeyData, newPassword)
                        } else {
                            // Legacy v2 (password layer outermost): a password
                            // change is the natural point to upgrade to v3 —
                            // unwrap with the old password, re-wrap as portable
                            // v3 (device layer outermost), and store the v3
                            // label the blob now actually carries.
                            val plainKeyData = encryptor.decryptWithPassword(encryptedData, oldPassword)
                            val rewrapped = encryptor.encryptForLocalStore(plainKeyData, newPassword)
                            encryptor.secureWipe(plainKeyData)
                            rewrapped
                        }

                    // Generate new salt and verification hash
                    val newSalt = ByteArray(32)
                    secureRandom.nextBytes(newSalt)
                    val newVerificationHash = encryptor.createPasswordVerificationHash(newPassword, newSalt)

                    // Update database
                    identityDao.updatePasswordProtection(
                        identityHash = identityHash,
                        encryptedKeyData = newEncrypted,
                        version = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                        passwordSalt = newSalt,
                        passwordVerificationHash = newVerificationHash,
                    )

                    // Clear cache
                    clearCachedKey(identityHash)

                    Log.i(TAG, "Changed password for ${identityHash.take(8)}...")
                    Result.success(Unit)
                } catch (e: WrongPasswordException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to change password", e)
                    Result.failure(e)
                }
            }

        /**
         * Create a temporary decrypted key file for Python/Reticulum.
         *
         * The file is automatically tracked and deleted when cleanupTempFile is called
         * or when the app goes to background.
         *
         * @param identityHash The identity to create temp file for
         * @param password Optional password if password-protected
         * @return Path to the temporary file
         */
        suspend fun createTempKeyFile(
            identityHash: String,
            password: CharArray? = null,
        ): Result<String> =
            withContext(Dispatchers.IO) {
                try {
                    val keyData = getDecryptedKeyData(identityHash, password).getOrThrow()

                    val tempDir = File(context.cacheDir, TEMP_KEY_DIR).apply { mkdirs() }
                    val tempFile = File(tempDir, "temp_${identityHash}_${System.currentTimeMillis()}")

                    tempFile.writeBytes(keyData)
                    tempFile.setReadable(true, true) // Only readable by owner

                    // Track for cleanup
                    activeTempFiles[identityHash] = tempFile

                    Log.d(TAG, "Created temp key file for ${identityHash.take(8)}...")
                    Result.success(tempFile.absolutePath)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to create temp key file", e)
                    Result.failure(e)
                }
            }

        /**
         * Clean up a temporary key file.
         */
        fun cleanupTempFile(identityHash: String) {
            activeTempFiles.remove(identityHash)?.let { file ->
                secureDeleteFile(file)
                Log.d(TAG, "Cleaned up temp key file for ${identityHash.take(8)}...")
            }
        }

        /**
         * Clear a specific key from the cache.
         */
        suspend fun clearCachedKey(identityHash: String) {
            cacheLock.withLock {
                keyCache.remove(identityHash)?.let { keyData ->
                    encryptor.secureWipe(keyData)
                }
            }
        }

        /**
         * Whether a decrypted key for this identity is currently in the cache.
         * Used by the Reticulum auto-init password gate: a password-verified
         * unlock leaves the verified key cached, so init may proceed without
         * re-prompting.
         */
        suspend fun hasCachedKey(identityHash: String): Boolean =
            cacheLock.withLock {
                keyCache.containsKey(identityHash)
            }

        /**
         * Clear all cached keys (called when app goes to background).
         */
        suspend fun clearAllCachedKeys() {
            cacheLock.withLock {
                wipeCacheUnsafe()
            }
        }

        /**
         * Clear all cached keys under the lock.
         * Callable from non-suspend contexts (e.g., lifecycle callbacks)
         * since ReentrantLock works from any thread.
         */
        private fun clearCacheInternal() {
            cacheLock.withLock {
                wipeCacheUnsafe()
            }
            Log.d(TAG, "Cleared all cached keys")
        }

        /** Wipe and clear cache entries. Caller must hold [cacheLock]. */
        private fun wipeCacheUnsafe() {
            keyCache.values.forEach { keyData ->
                encryptor.secureWipe(keyData)
            }
            keyCache.clear()
        }

        /**
         * Clean up all temporary key files.
         */
        private fun cleanupAllTempFiles() {
            activeTempFiles.values.forEach { file ->
                secureDeleteFile(file)
            }
            activeTempFiles.clear()

            // Also clean up any orphaned temp files
            val tempDir = File(context.cacheDir, TEMP_KEY_DIR)
            if (tempDir.exists()) {
                tempDir.listFiles()?.forEach { file ->
                    secureDeleteFile(file)
                }
            }
            Log.d(TAG, "Cleaned up all temp key files")
        }

        /**
         * Securely delete a file by overwriting with random data.
         */
        private fun secureDeleteFile(file: File) {
            try {
                if (file.exists()) {
                    val randomData = ByteArray(file.length().toInt())
                    secureRandom.nextBytes(randomData)
                    file.writeBytes(randomData)
                    file.delete()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to securely delete file: ${file.name}", e)
                file.delete() // Try normal delete as fallback
            }
        }

        /**
         * Decrypt identity key based on encryption version.
         */
        @Suppress("DEPRECATION", "ThrowsCount") // Different encryption versions require different handling
        private fun decryptIdentityKey(identity: LocalIdentityEntity, password: CharArray?): ByteArray? {
            val keyData =
                when (identity.keyEncryptionVersion) {
                    0 -> {
                        // Unencrypted (legacy/not yet migrated)
                        identity.keyData ?: readKeyFromFile(identity)
                    }
                    IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt() -> {
                        // Device-only encryption
                        val encryptedData =
                            identity.encryptedKeyData
                                ?: throw CorruptedKeyException("No encrypted key data for device-encrypted identity")
                        encryptor.decryptWithDeviceKey(encryptedData)
                    }
                    IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt() -> {
                        // Device + password encryption (legacy v2: password outermost)
                        if (password == null) {
                            throw WrongPasswordException("Password required for this identity")
                        }
                        val encryptedData =
                            identity.encryptedKeyData
                                ?: throw CorruptedKeyException("No encrypted key data for password-protected identity")
                        encryptor.decryptWithPassword(encryptedData, password)
                    }
                    IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt() -> {
                        // Portable password storage (v3: device layer outermost)
                        if (password == null) {
                            throw WrongPasswordException("Password required for this identity")
                        }
                        val encryptedData =
                            identity.encryptedKeyData
                                ?: throw CorruptedKeyException("No encrypted key data for password-protected identity")
                        encryptor.decryptForLocalStore(encryptedData, password)
                    }
                    else -> {
                        throw CorruptedKeyException("Unknown encryption version: ${identity.keyEncryptionVersion}")
                    }
                }

            // Enforce the canonical 64-byte keypair (X25519_prv || Ed25519_prv) before
            // the key can be used to reconstruct an RNS identity. A wrong-length blob —
            // a legacy raw `keyData` half-key, a truncated import, or a corrupted Keystore
            // unwrap — would otherwise reach RNS.Identity.from_bytes() in the :reticulum
            // backend, whose load_private_key() splits at byte 32 and feeds the malformed
            // remainder to Ed25519PrivateKey.from_private_bytes(), raising an uncaught
            // "An Ed25519 private key is 32 bytes long" that crash-loops startup
            // (Sentry COLUMBA-B8). Reject it here so callers route to the recovery/unlock
            // path. Symmetric with IdentityKeyEncryptor.encrypt*'s require(size == 64).
            if (keyData != null && keyData.size != IdentityKeyEncryptor.IDENTITY_KEY_SIZE) {
                // Best-effort wipe of the rejected key-derived bytes before discarding,
                // matching the codebase's secureWipe hygiene (clearCachedKey /
                // wipeCacheUnsafe). Reachable in practice only on the v0 legacy path,
                // where keyData is a raw DB blob — GCM auth makes a wrong-length decrypt
                // near-impossible on the encrypted paths. Capture the size first since
                // the array contents are zeroed by the wipe.
                val actualSize = keyData.size
                encryptor.secureWipe(keyData)
                throw CorruptedKeyException(
                    "Identity key is $actualSize bytes, expected ${IdentityKeyEncryptor.IDENTITY_KEY_SIZE}",
                )
            }
            return keyData
        }

        /**
         * Read key data from the identity file.
         */
        private fun readKeyFromFile(identity: LocalIdentityEntity): ByteArray? {
            val file = File(identity.filePath)
            return if (file.exists() && file.length() == IdentityKeyEncryptor.IDENTITY_KEY_SIZE.toLong()) {
                try {
                    file.readBytes()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to read key from file: ${identity.filePath}", e)
                    null
                }
            } else {
                null
            }
        }

        // Lifecycle callbacks

        override fun onStop(owner: LifecycleOwner) {
            // App going to background - clear sensitive data
            clearCacheInternal()
            cleanupAllTempFiles()
        }
    }

/**
 * Exception thrown when an identity key is not found.
 */
class KeyNotFoundException(message: String) : Exception(message)
