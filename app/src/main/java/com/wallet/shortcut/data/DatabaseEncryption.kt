package com.wallet.shortcut.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.VisibleForTesting
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.wallet.shortcut.ignoringFailures
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * At-rest encryption for the transaction database (SQLCipher, AES-256).
 *
 * - The database passphrase is 32 random bytes, hex-encoded. It is stored only in wrapped form:
 *   AES-256-GCM encrypted under a non-exportable Android Keystore key, in `no_backup/`.
 * - On first run after the upgrade, an existing plaintext database is copied into a new encrypted
 *   file with `sqlcipher_export` and then swapped in, so no user data is lost.
 * - If the passphrase can no longer be unwrapped (for example the Keystore key was wiped), the
 *   encrypted file is unreadable by design; it is deleted and an empty database is created.
 */
internal object DatabaseEncryption {

    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAPPING_KEY_ALIAS = "tap_to_pay_db_passphrase_wrap"
    private const val WRAPPED_PASSPHRASE_FILE = "db_passphrase.bin"
    private const val GCM_TAG_BITS = 128
    private const val PASSPHRASE_BYTES = 32
    private const val WRAPPING_KEY_BITS = 256
    private val SQLITE_PLAINTEXT_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    @Volatile
    private var nativeLibraryLoaded = false

    /**
     * Returns an encrypting open-helper factory for [dbName], migrating a plaintext file first.
     * Falls back to platform SQLite only when SQLCipher or the Keystore is unavailable *and* the
     * file is not already encrypted (e.g. under Robolectric), so existing data is never orphaned.
     */
    // A missing native library surfaces as UnsatisfiedLinkError, so this must catch Throwable.
    @Suppress("TooGenericExceptionCaught")
    fun openHelperFactory(context: Context, dbName: String): SupportSQLiteOpenHelper.Factory {
        val dbFile = context.getDatabasePath(dbName)
        return try {
            loadNativeLibrary()
            val passphrase = obtainPassphrase(context, dbFile)
            encryptPlaintextDatabaseIfNeeded(dbFile, passphrase)
            SupportOpenHelperFactory(passphrase.toByteArray(Charsets.US_ASCII), null, true)
        } catch (e: Throwable) {
            if (dbFile.exists() && !isPlaintextDatabase(dbFile)) throw e
            FrameworkSQLiteOpenHelperFactory()
        }
    }

    private fun loadNativeLibrary() {
        if (!nativeLibraryLoaded) {
            System.loadLibrary("sqlcipher")
            nativeLibraryLoaded = true
        }
    }

    private fun obtainPassphrase(context: Context, dbFile: File): String {
        val wrappedFile = File(context.noBackupFilesDir, WRAPPED_PASSPHRASE_FILE)
        val stored = readStoredPassphrase(wrappedFile)
        if (stored is StoredPassphrase.Available) return stored.passphrase

        // No passphrase, or one that can never be decrypted again: an encrypted file without its key
        // is unreadable, so start over. Transient Keystore or I/O errors never reach this point.
        if (dbFile.exists() && !isPlaintextDatabase(dbFile)) {
            deleteDatabaseFiles(dbFile)
        }
        return randomPassphrase().also { writeWrappedPassphrase(wrappedFile, it) }
    }

    @VisibleForTesting
    internal sealed interface StoredPassphrase {
        data class Available(val passphrase: String) : StoredPassphrase

        /** Never created: a fresh install, or a database that is not encrypted yet. */
        data object Missing : StoredPassphrase

        /** The wrapping key is gone or invalidated, or the stored file fails authentication. */
        data object Unrecoverable : StoredPassphrase
    }

    /**
     * Reads the wrapped passphrase. Only definite, permanent failures count as [StoredPassphrase.Unrecoverable];
     * anything else (a Keystore or binder hiccup, an I/O error) is thrown, so the caller retries later
     * instead of deleting the user's data.
     */
    @VisibleForTesting
    internal fun readStoredPassphrase(wrappedFile: File): StoredPassphrase {
        if (!wrappedFile.exists()) return StoredPassphrase.Missing
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val key = keyStore.getKey(WRAPPING_KEY_ALIAS, null) as? SecretKey
        val bytes = wrappedFile.readBytes()
        val ivLength = bytes.firstOrNull()?.toInt() ?: 0
        val wellFormed = ivLength > 0 && bytes.size > 1 + ivLength
        return if (key == null || !wellFormed) {
            StoredPassphrase.Unrecoverable
        } else {
            decryptPassphrase(key, bytes, ivLength)
        }
    }

    private fun decryptPassphrase(key: SecretKey, bytes: ByteArray, ivLength: Int): StoredPassphrase = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, bytes, 1, ivLength))
        val plain = cipher.doFinal(bytes, 1 + ivLength, bytes.size - 1 - ivLength)
        StoredPassphrase.Available(String(plain, Charsets.US_ASCII))
    } catch (_: KeyPermanentlyInvalidatedException) {
        StoredPassphrase.Unrecoverable
    } catch (_: AEADBadTagException) {
        // Wrong key or a tampered file: authentication can never succeed.
        StoredPassphrase.Unrecoverable
    }

    private fun writeWrappedPassphrase(wrappedFile: File, passphrase: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateWrappingKey())
        val iv = cipher.iv
        val sealed = cipher.doFinal(passphrase.toByteArray(Charsets.US_ASCII))
        val tmp = File(wrappedFile.parentFile, "${wrappedFile.name}.tmp")
        tmp.writeBytes(byteArrayOf(iv.size.toByte()) + iv + sealed)
        check(tmp.renameTo(wrappedFile)) { "Could not store the database key" }
    }

    private fun getOrCreateWrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(WRAPPING_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                WRAPPING_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(WRAPPING_KEY_BITS)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                // The notification listener writes while the device is locked: no auth binding.
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }

    private fun randomPassphrase(): String {
        val bytes = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Copies a plaintext database into an encrypted sibling file, then swaps it in. Crash-safe:
     * the original stays in place until the encrypted copy is complete, and a leftover copy from an
     * interrupted swap is picked up on the next start.
     */
    @VisibleForTesting
    internal fun encryptPlaintextDatabaseIfNeeded(dbFile: File, passphrase: String) {
        val encryptedTmp = File(dbFile.parentFile, "${dbFile.name}.encrypting")
        if (!dbFile.exists()) {
            // Interrupted after the original was removed: finish the swap.
            if (encryptedTmp.exists()) check(encryptedTmp.renameTo(dbFile)) { "Could not restore database" }
            return
        }
        if (!isPlaintextDatabase(dbFile)) {
            encryptedTmp.delete()
            return
        }
        encryptedTmp.delete()
        require(passphrase.all { it in '0'..'9' || it in 'a'..'f' }) { "Unexpected passphrase format" }

        val version = android.database.sqlite.SQLiteDatabase
            .openDatabase(dbFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
            .use { it.version }

        // The encrypted file is the main database and the plaintext one is attached, so no statement
        // after the export has to reference the attached schema (pooled connections need not share it).
        val encrypted = CipherDatabase.openOrCreateDatabase(
            encryptedTmp,
            passphrase.toByteArray(Charsets.US_ASCII),
            null,
            null
        )
        try {
            val source = dbFile.absolutePath.replace("'", "''")
            encrypted.rawExecSQL("ATTACH DATABASE '$source' AS plaintext KEY ''")
            encrypted.rawExecSQL("SELECT sqlcipher_export('main', 'plaintext')")
            encrypted.version = version
            ignoringFailures { encrypted.rawExecSQL("DETACH DATABASE plaintext") }
        } finally {
            encrypted.close()
        }

        deleteDatabaseFiles(dbFile)
        check(encryptedTmp.renameTo(dbFile)) { "Could not install the encrypted database" }
    }

    @VisibleForTesting
    internal fun isPlaintextDatabase(dbFile: File): Boolean {
        if (!dbFile.exists() || dbFile.length() < SQLITE_PLAINTEXT_HEADER.size) return dbFile.exists()
        val header = ByteArray(SQLITE_PLAINTEXT_HEADER.size)
        dbFile.inputStream().use { input ->
            var read = 0
            while (read < header.size) {
                val n = input.read(header, read, header.size - read)
                if (n < 0) return false
                read += n
            }
        }
        return header.contentEquals(SQLITE_PLAINTEXT_HEADER)
    }

    private fun deleteDatabaseFiles(dbFile: File) {
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            File(dbFile.path + suffix).delete()
        }
    }
}
