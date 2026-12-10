package network.columba.app.data.crypto

import android.content.Context
import android.os.Build
import network.columba.app.data.db.dao.LocalIdentityDao
import network.columba.app.data.db.entity.LocalIdentityEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Unit tests for IdentityKeyProvider.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class IdentityKeyProviderTest {
    private lateinit var context: Context
    private lateinit var identityDao: LocalIdentityDao
    private lateinit var encryptor: IdentityKeyEncryptor
    private lateinit var keyProvider: IdentityKeyProvider

    companion object {
        private val TEST_KEY_DATA = ByteArray(64) { it.toByte() }
        private val ENCRYPTED_KEY_DATA = ByteArray(100) { (it + 50).toByte() }
        private val PASSWORD_ENCRYPTED_DATA = ByteArray(150) { (it + 100).toByte() }
        private val V3_STORED_BLOB = ByteArray(200) { (it + 25).toByte() }
        private val PORTABLE_BLOB = ByteArray(125) { (it + 75).toByte() }
        private val NEW_V3_BLOB = ByteArray(200) { (it + 12).toByte() }
        private val VERIFICATION_HASH = ByteArray(32) { (it + 3).toByte() }
        private val WRONG_PASSWORD = "wrongPassword!".toCharArray()
        private const val TEST_IDENTITY_HASH = "abc123def456"
        private val TEST_PASSWORD = "testPassword123!".toCharArray()
    }

    @Before
    fun setUp() {
        @Suppress("NoRelaxedMocks") // Android Context
        context = mockk(relaxed = true)
        identityDao = mockk()
        encryptor = mockk()

        // Setup Context mock
        val cacheDir = File(System.getProperty("java.io.tmpdir"), "test_cache")
        cacheDir.mkdirs()
        every { context.cacheDir } returns cacheDir

        keyProvider = IdentityKeyProvider(context, identityDao, encryptor)
    }

    // ==================== Get Decrypted Key Data Tests ====================

    @Test
    fun `getDecryptedKeyData returns decrypted key for device-only encryption`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.decryptWithDeviceKey(ENCRYPTED_KEY_DATA) } returns TEST_KEY_DATA

            val result = keyProvider.getDecryptedKeyData(TEST_IDENTITY_HASH)

            assertTrue(result.isSuccess)
            assertArrayEquals(TEST_KEY_DATA, result.getOrThrow())
        }

    @Test
    fun `getDecryptedKeyData returns decrypted key for password encryption`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    passwordSalt = ByteArray(32),
                    passwordVerificationHash = ByteArray(32),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.decryptWithPassword(PASSWORD_ENCRYPTED_DATA, TEST_PASSWORD) } returns TEST_KEY_DATA

            val result = keyProvider.getDecryptedKeyData(TEST_IDENTITY_HASH, TEST_PASSWORD)

            assertTrue(result.isSuccess)
            assertArrayEquals(TEST_KEY_DATA, result.getOrThrow())
        }

    @Test
    fun `getDecryptedKeyData returns failure for unknown identity`() =
        runTest {
            coEvery { identityDao.getIdentity(any()) } returns null

            val result = keyProvider.getDecryptedKeyData("unknown_hash")

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is KeyNotFoundException)
        }

    @Test
    fun `getDecryptedKeyData returns failure when password required but not provided`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            // No password provided
            val result = keyProvider.getDecryptedKeyData(TEST_IDENTITY_HASH, null)

            assertTrue(result.isFailure)
        }

    @Test
    fun `getDecryptedKeyData returns legacy unencrypted key`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = TEST_KEY_DATA,
                    encryptedKeyData = null,
                    keyEncryptionVersion = 0, // Unencrypted
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            val result = keyProvider.getDecryptedKeyData(TEST_IDENTITY_HASH)

            assertTrue(result.isSuccess)
            assertArrayEquals(TEST_KEY_DATA, result.getOrThrow())
        }

    @Test
    fun `getDecryptedKeyData rejects legacy unencrypted key that is not 64 bytes`() =
        runTest {
            // Regression for COLUMBA-B8. A stored 32-byte "half key" (only the
            // signing or encryption half) sails through the legacy version-0 path
            // unchecked, then reaches RNS.Identity.from_bytes() in the :reticulum
            // backend. load_private_key() splits the blob at byte 32 and feeds the
            // empty remainder to Ed25519PrivateKey.from_private_bytes(), raising
            // "ValueError: An Ed25519 private key is 32 bytes long" — an uncaught
            // crash that loops on every launch. The provider must reject it here so
            // callers fall back to the recovery path instead of bricking startup.
            val halfKey = ByteArray(32) { it.toByte() }

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = halfKey,
                    encryptedKeyData = null,
                    keyEncryptionVersion = 0, // Unencrypted (legacy/not yet migrated)
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.secureWipe(halfKey) } returns Unit

            val result = keyProvider.getDecryptedKeyData(TEST_IDENTITY_HASH)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is CorruptedKeyException)
            // The rejected key-derived bytes must be wiped, not left in the heap.
            verify { encryptor.secureWipe(halfKey) }
        }

    @Test
    fun `getDecryptedKeyData rejects device-encrypted key that decrypts to wrong length`() =
        runTest {
            // Defense-in-depth for the same COLUMBA-B8 invariant on the encrypted
            // path: even if a malformed blob ever decrypts to a non-64-byte value,
            // it must never be handed back as a usable identity key.
            val shortKey = ByteArray(63) { it.toByte() }

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.decryptWithDeviceKey(ENCRYPTED_KEY_DATA) } returns shortKey
            every { encryptor.secureWipe(shortKey) } returns Unit

            val result = keyProvider.getDecryptedKeyData(TEST_IDENTITY_HASH)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is CorruptedKeyException)
            verify { encryptor.secureWipe(shortKey) }
        }

    // ==================== Requires Password Tests ====================

    @Test
    fun `requiresPassword returns true for password-protected identity`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            assertTrue(keyProvider.requiresPassword(TEST_IDENTITY_HASH))
        }

    @Test
    fun `requiresPassword returns false for device-only identity`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            assertFalse(keyProvider.requiresPassword(TEST_IDENTITY_HASH))
        }

    @Test
    fun `requiresPassword returns false for unknown identity`() =
        runTest {
            coEvery { identityDao.getIdentity(any()) } returns null

            assertFalse(keyProvider.requiresPassword("unknown_hash"))
        }

    // ==================== Verify Password Tests ====================

    @Test
    fun `verifyPassword returns true for correct password`() =
        runTest {
            val salt = ByteArray(32)
            val verificationHash = ByteArray(32)

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    passwordSalt = salt,
                    passwordVerificationHash = verificationHash,
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.verifyPassword(TEST_PASSWORD, salt, verificationHash) } returns true

            assertTrue(keyProvider.verifyPassword(TEST_IDENTITY_HASH, TEST_PASSWORD))
        }

    @Test
    fun `verifyPassword returns false for wrong password`() =
        runTest {
            val salt = ByteArray(32)
            val verificationHash = ByteArray(32)
            val wrongPassword = "wrongPassword!".toCharArray()

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    passwordSalt = salt,
                    passwordVerificationHash = verificationHash,
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.verifyPassword(wrongPassword, salt, verificationHash) } returns false

            assertFalse(keyProvider.verifyPassword(TEST_IDENTITY_HASH, wrongPassword))
        }

    @Test
    fun `verifyPassword returns true for non-password-protected identity`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            // Non-password-protected identities should return true for any password
            assertTrue(keyProvider.verifyPassword(TEST_IDENTITY_HASH, TEST_PASSWORD))
        }

    // ==================== Enable Password Protection Tests ====================

    @Test
    fun `enablePasswordProtection updates database correctly`() =
        runTest {
            val newPasswordEncrypted = ByteArray(160)
            val newVerificationHash = ByteArray(32)

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.decryptWithDeviceKey(ENCRYPTED_KEY_DATA) } returns TEST_KEY_DATA
            every { encryptor.encryptForLocalStore(TEST_KEY_DATA, TEST_PASSWORD) } returns newPasswordEncrypted
            every { encryptor.createPasswordVerificationHash(any(), any()) } returns newVerificationHash
            coEvery {
                identityDao.updatePasswordProtection(
                    identityHash = any(),
                    encryptedKeyData = any(),
                    version = any(),
                    passwordSalt = any(),
                    passwordVerificationHash = any(),
                )
            } returns Unit

            val result = keyProvider.enablePasswordProtection(TEST_IDENTITY_HASH, TEST_PASSWORD)

            assertTrue(result.isSuccess)
            coVerify {
                identityDao.updatePasswordProtection(
                    identityHash = TEST_IDENTITY_HASH,
                    encryptedKeyData = newPasswordEncrypted,
                    version = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                    passwordSalt = any(),
                    passwordVerificationHash = newVerificationHash,
                )
            }
        }

    @Test
    fun `enablePasswordProtection fails for unknown identity`() =
        runTest {
            coEvery { identityDao.getIdentity(any()) } returns null

            val result = keyProvider.enablePasswordProtection("unknown_hash", TEST_PASSWORD)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is KeyNotFoundException)
        }

    @Test
    fun `enablePasswordProtection fails for already protected identity`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            val result = keyProvider.enablePasswordProtection(TEST_IDENTITY_HASH, TEST_PASSWORD)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
        }

    // ==================== Disable Password Protection Tests ====================

    @Test
    fun `disablePasswordProtection updates database correctly`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.removePasswordProtection(PASSWORD_ENCRYPTED_DATA, TEST_PASSWORD) } returns ENCRYPTED_KEY_DATA
            coEvery {
                identityDao.clearPasswordProtection(
                    identityHash = any(),
                    encryptedKeyData = any(),
                    version = any(),
                )
            } returns Unit

            val result = keyProvider.disablePasswordProtection(TEST_IDENTITY_HASH, TEST_PASSWORD)

            assertTrue(result.isSuccess)
            coVerify {
                identityDao.clearPasswordProtection(
                    identityHash = TEST_IDENTITY_HASH,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    version = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                )
            }
        }

    @Test
    fun `disablePasswordProtection fails for non-password-protected identity`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            val result = keyProvider.disablePasswordProtection(TEST_IDENTITY_HASH, TEST_PASSWORD)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
        }

    @Test
    fun `disablePasswordProtection fails with wrong password`() =
        runTest {
            val wrongPassword = "wrongPassword!".toCharArray()

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every {
                encryptor.removePasswordProtection(PASSWORD_ENCRYPTED_DATA, wrongPassword)
            } throws WrongPasswordException("Wrong password")

            val result = keyProvider.disablePasswordProtection(TEST_IDENTITY_HASH, wrongPassword)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is WrongPasswordException)
        }

    // ==================== Change Password Tests ====================

    @Test
    fun `changePassword updates database correctly`() =
        runTest {
            val newPassword = "newPassword456!".toCharArray()
            val newEncryptedData = ByteArray(170)

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every {
                encryptor.changePassword(PASSWORD_ENCRYPTED_DATA, TEST_PASSWORD, newPassword)
            } returns newEncryptedData
            every { encryptor.createPasswordVerificationHash(any(), any()) } returns ByteArray(32)
            coEvery {
                identityDao.updatePasswordProtection(
                    identityHash = any(),
                    encryptedKeyData = any(),
                    version = any(),
                    passwordSalt = any(),
                    passwordVerificationHash = any(),
                )
            } returns Unit

            val result = keyProvider.changePassword(TEST_IDENTITY_HASH, TEST_PASSWORD, newPassword)

            assertTrue(result.isSuccess)
            coVerify {
                identityDao.updatePasswordProtection(
                    identityHash = TEST_IDENTITY_HASH,
                    encryptedKeyData = newEncryptedData,
                    version = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                    passwordSalt = any(),
                    passwordVerificationHash = any(),
                )
            }
        }

    @Test
    fun `changePassword fails with wrong old password`() =
        runTest {
            val wrongOldPassword = "wrongOld!".toCharArray()
            val newPassword = "newPassword456!".toCharArray()

            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every {
                encryptor.changePassword(PASSWORD_ENCRYPTED_DATA, wrongOldPassword, newPassword)
            } throws WrongPasswordException("Wrong password")

            val result = keyProvider.changePassword(TEST_IDENTITY_HASH, wrongOldPassword, newPassword)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is WrongPasswordException)
        }

    // ==================== Portable (v3) Storage Tests ====================

    /**
     * Build a v3 (portable password) identity row. [salt]/[verificationHash]
     * default to null because migration-imported v3 identities cannot carry
     * them — the hash cannot be derived without the password.
     */
    private fun v3Identity(
        hash: String = TEST_IDENTITY_HASH,
        salt: ByteArray? = null,
        verificationHash: ByteArray? = null,
    ): LocalIdentityEntity =
        LocalIdentityEntity(
            identityHash = hash,
            displayName = "Test Identity",
            destinationHash = "dest123",
            filePath = "",
            keyData = null,
            encryptedKeyData = V3_STORED_BLOB,
            keyEncryptionVersion = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
            createdTimestamp = System.currentTimeMillis(),
            lastUsedTimestamp = System.currentTimeMillis(),
            isActive = true,
            passwordSalt = salt,
            passwordVerificationHash = verificationHash,
        )

    @Test
    fun `getPortableEncryptedKeyData peels v3 blob without needing the password`() =
        runTest {
            val identity = v3Identity()
            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.peelToPortableEncrypted(V3_STORED_BLOB) } returns PORTABLE_BLOB

            val result = keyProvider.getPortableEncryptedKeyData(TEST_IDENTITY_HASH)

            assertTrue(result.isSuccess)
            assertArrayEquals(PORTABLE_BLOB, result.getOrNull())
            verify(exactly = 1) { encryptor.peelToPortableEncrypted(V3_STORED_BLOB) }
        }

    @Test
    fun `getPortableEncryptedKeyData rejects legacy v2 identity`() =
        runTest {
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt(),
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )
            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            val result = keyProvider.getPortableEncryptedKeyData(TEST_IDENTITY_HASH)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
        }

    @Test
    fun `verifyPassword falls back to decrypt for v3 identity without verification hash`() =
        runTest {
            // Separate hashes per assertion: a successful verify caches the key,
            // which would otherwise mask the wrong-password case.
            val correctHash = "v3-no-hash-correct"
            val wrongHash = "v3-no-hash-wrong"

            coEvery { identityDao.getIdentity(correctHash) } returns v3Identity(hash = correctHash)
            every {
                encryptor.decryptForLocalStore(V3_STORED_BLOB, TEST_PASSWORD)
            } returns TEST_KEY_DATA

            assertTrue(keyProvider.verifyPassword(correctHash, TEST_PASSWORD))

            coEvery { identityDao.getIdentity(wrongHash) } returns v3Identity(hash = wrongHash)
            every {
                encryptor.decryptForLocalStore(V3_STORED_BLOB, WRONG_PASSWORD)
            } throws WrongPasswordException("Password incorrect")

            assertFalse(keyProvider.verifyPassword(wrongHash, WRONG_PASSWORD))
        }

    @Test
    fun `enablePasswordProtection rejects v3 identity as already protected`() =
        runTest {
            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns v3Identity()

            val result = keyProvider.enablePasswordProtection(TEST_IDENTITY_HASH, TEST_PASSWORD)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
        }

    @Test
    fun `changePassword for v3 decrypts with old password and rewraps with new`() =
        runTest {
            val oldPassword = TEST_PASSWORD
            val newPassword = "newPassword456!".toCharArray()
            val identity = v3Identity()
            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            every { encryptor.decryptForLocalStore(V3_STORED_BLOB, oldPassword) } returns TEST_KEY_DATA
            every { encryptor.encryptForLocalStore(TEST_KEY_DATA, newPassword) } returns NEW_V3_BLOB
            every {
                encryptor.createPasswordVerificationHash(newPassword, any<ByteArray>())
            } returns VERIFICATION_HASH
            coEvery {
                identityDao.updatePasswordProtection(any(), any(), any(), any(), any())
            } returns Unit

            val result = keyProvider.changePassword(TEST_IDENTITY_HASH, oldPassword, newPassword)

            assertTrue(result.isSuccess)
            coVerify {
                identityDao.updatePasswordProtection(
                    identityHash = TEST_IDENTITY_HASH,
                    encryptedKeyData = NEW_V3_BLOB,
                    version = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                    passwordSalt = any<ByteArray>(),
                    passwordVerificationHash = VERIFICATION_HASH,
                )
            }
        }

    @Test
    fun `disablePasswordProtection for v3 decrypts portable blob and stores device-only`() =
        runTest {
            val identity = v3Identity()
            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            every { encryptor.decryptForLocalStore(V3_STORED_BLOB, TEST_PASSWORD) } returns TEST_KEY_DATA
            every { encryptor.encryptWithDeviceKey(TEST_KEY_DATA) } returns ENCRYPTED_KEY_DATA
            coEvery {
                identityDao.clearPasswordProtection(any(), any(), any())
            } returns Unit

            val result = keyProvider.disablePasswordProtection(TEST_IDENTITY_HASH, TEST_PASSWORD)

            assertTrue(result.isSuccess)
            coVerify {
                identityDao.clearPasswordProtection(
                    identityHash = TEST_IDENTITY_HASH,
                    encryptedKeyData = ENCRYPTED_KEY_DATA,
                    version = IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt(),
                )
            }
        }

    @Test
    fun `verifyPassword falls back to decrypt attempt for imported v3 without verification hash`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                    // A v3 blob imported from another device cannot carry a
                    // verification hash: it is derived from the password,
                    // which the exporting device never had in hashed form.
                    passwordSalt = null,
                    passwordVerificationHash = null,
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every { encryptor.decryptForLocalStore(PASSWORD_ENCRYPTED_DATA, TEST_PASSWORD) } returns TEST_KEY_DATA

            assertTrue(keyProvider.verifyPassword(TEST_IDENTITY_HASH, TEST_PASSWORD))
        }

    @Test
    fun `verifyPassword rejects wrong password for imported v3 without verification hash`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                    passwordSalt = null,
                    passwordVerificationHash = null,
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity
            every {
                encryptor.decryptForLocalStore(PASSWORD_ENCRYPTED_DATA, TEST_PASSWORD)
            } throws WrongPasswordException("wrong password")

            assertFalse(keyProvider.verifyPassword(TEST_IDENTITY_HASH, TEST_PASSWORD))
        }

    @Test
    fun `enablePasswordProtection rejects already-protected v3 identity`() =
        runTest {
            @Suppress("DEPRECATION")
            val identity =
                LocalIdentityEntity(
                    identityHash = TEST_IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "dest123",
                    filePath = "/fake/path",
                    keyData = null,
                    encryptedKeyData = PASSWORD_ENCRYPTED_DATA,
                    keyEncryptionVersion = IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt(),
                    passwordSalt = null,
                    passwordVerificationHash = null,
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { identityDao.getIdentity(TEST_IDENTITY_HASH) } returns identity

            val result = keyProvider.enablePasswordProtection(TEST_IDENTITY_HASH, TEST_PASSWORD)

            // Enabling over an existing v3 identity without the old password
            // would silently reset the password: it must be rejected, and the
            // stored blob must not be touched.
            assertTrue(result.isFailure)
            coVerify(exactly = 0) { encryptor.decryptWithDeviceKey(any()) }
            coVerify(exactly = 0) { identityDao.updatePasswordProtection(any(), any(), any(), any(), any()) }
        }
}

