package com.wallet.shortcut

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wallet.shortcut.data.DatabaseEncryption
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TransactionRecord
import java.io.File
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on a device or emulator: SQLCipher's native library and the Android Keystore are not
 * available under Robolectric.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseEncryptionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "instrumented_${System.nanoTime()}.db"
    private val file: File get() = context.getDatabasePath(name)
    private val opened = mutableListOf<PaySwitchDatabase>()

    @Before
    fun setUp() {
        file.parentFile?.mkdirs()
    }

    @After
    fun tearDown() {
        opened.forEach { it.close() }
        context.deleteDatabase(name)
    }

    @Test
    fun existingPlaintextDatabaseIsEncryptedInPlaceWithoutLosingRows() {
        // A v1 database as written by app 2.0.x (plaintext, amounts in hundredths).
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v1 ->
            v1.execSQL(V1_TRANSACTIONS_DDL)
            v1.execSQL(V1_RAW_DDL)
            v1.execSQL(
                "INSERT INTO transactions (dedup_key, source_package, wallet_label, amount_minor, currency, " +
                    "merchant, category, transaction_time_ms, parse_source, created_at_ms) VALUES " +
                    "('egp', 'com.bank', 'Bank', 24550, 'EGP', 'Carrefour', 'GROCERIES', 1, 'AI', 1), " +
                    "('kwd', 'com.bank', 'Bank', 1234, 'KWD', 'Avenues', 'SHOPPING', 2, 'AI', 2)"
            )
            v1.version = 1
        }
        assertTrue(DatabaseEncryption.isPlaintextDatabase(file))

        val factory = DatabaseEncryption.openHelperFactory(context, name)

        assertTrue("SQLCipher should be used on a device", factory is SupportOpenHelperFactory)
        assertFalse("file must no longer be plaintext", DatabaseEncryption.isPlaintextDatabase(file))
        assertPlatformSqliteCannotRead(file)

        val db = PaySwitchDatabase(context, name, factory).also { opened += it }
        val rows = db.getAllTransactions().associateBy { it.dedupKey }
        assertEquals(setOf("egp", "kwd"), rows.keys)
        assertEquals(24_550L, rows.getValue("egp").amountMinor)
        assertEquals(12_340L, rows.getValue("kwd").amountMinor) // v2 migration ran after encryption
        assertEquals("Carrefour", rows.getValue("egp").merchant)
    }

    @Test
    fun onlyPermanentKeyFailuresCountAsUnrecoverable() {
        DatabaseEncryption.openHelperFactory(context, name) // creates the wrapped passphrase if needed
        val stored = File(context.noBackupFilesDir, "db_passphrase.bin")
        val tampered = File(context.cacheDir, "tampered_passphrase.bin")
        val truncated = File(context.cacheDir, "truncated_passphrase.bin")
        try {
            assertTrue(DatabaseEncryption.readStoredPassphrase(stored) is DatabaseEncryption.StoredPassphrase.Available)
            assertEquals(
                DatabaseEncryption.StoredPassphrase.Missing,
                DatabaseEncryption.readStoredPassphrase(File(context.cacheDir, "absent_passphrase.bin"))
            )

            // A flipped ciphertext bit fails GCM authentication: the key can never decrypt it.
            val bytes = stored.readBytes()
            bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
            tampered.writeBytes(bytes)
            assertEquals(DatabaseEncryption.StoredPassphrase.Unrecoverable, DatabaseEncryption.readStoredPassphrase(tampered))

            truncated.writeBytes(byteArrayOf(12, 1, 2))
            assertEquals(DatabaseEncryption.StoredPassphrase.Unrecoverable, DatabaseEncryption.readStoredPassphrase(truncated))
        } finally {
            tampered.delete()
            truncated.delete()
        }
    }

    @Test
    fun newDatabaseIsEncryptedFromTheStartAndReopens() {
        val first = PaySwitchDatabase(context, name, DatabaseEncryption.openHelperFactory(context, name))
        first.upsertTransaction(record("a"))
        first.close()

        assertFalse(DatabaseEncryption.isPlaintextDatabase(file))
        assertPlatformSqliteCannotRead(file)

        val reopened = PaySwitchDatabase(context, name, DatabaseEncryption.openHelperFactory(context, name))
            .also { opened += it }
        assertEquals(listOf("a"), reopened.getAllTransactions().map { it.dedupKey })
    }

    @Test
    fun plaintextExportStepProducesAnEncryptedCopy() {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v1 ->
            v1.execSQL(V1_RAW_DDL)
            v1.version = 1
        }
        System.loadLibrary("sqlcipher")
        DatabaseEncryption.encryptPlaintextDatabaseIfNeeded(file, "ab".repeat(32))
        assertFalse(DatabaseEncryption.isPlaintextDatabase(file))
    }

    private fun assertPlatformSqliteCannotRead(file: File) {
        try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
            }
            fail("platform SQLite opened the encrypted file")
        } catch (_: SQLiteException) {
            // expected: "file is not a database"
        }
    }

    private fun record(key: String) = TransactionRecord(
        dedupKey = key,
        sourcePackage = "com.bank",
        walletLabel = "Bank",
        amountMinor = 1_000L,
        currency = "EGP",
        merchant = "Shop",
        category = SpendingCategory.OTHER,
        transactionTimeMs = 0L,
        parseSource = ParseSource.MANUAL
    )

    private companion object {
        const val V1_TRANSACTIONS_DDL = """
            CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                dedup_key TEXT UNIQUE NOT NULL,
                source_package TEXT NOT NULL,
                wallet_label TEXT NOT NULL,
                amount_minor INTEGER NOT NULL,
                currency TEXT NOT NULL,
                merchant TEXT NOT NULL,
                category TEXT NOT NULL,
                card_last4 TEXT,
                transaction_time_ms INTEGER NOT NULL,
                parse_source TEXT NOT NULL,
                raw_title TEXT,
                raw_body TEXT,
                note TEXT,
                created_at_ms INTEGER NOT NULL
            )
        """
        const val V1_RAW_DDL = """
            CREATE TABLE raw_notifications (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                dedup_key TEXT UNIQUE NOT NULL,
                package_name TEXT NOT NULL,
                app_label TEXT NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                posted_at_ms INTEGER NOT NULL,
                status TEXT NOT NULL,
                last_error TEXT
            )
        """
    }
}
