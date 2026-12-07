package com.wallet.shortcut.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class PaySwitchDatabase internal constructor(
    context: Context,
    dbName: String = DEFAULT_DB_NAME
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_TRANSACTIONS (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_DEDUP_KEY TEXT UNIQUE NOT NULL,
                $COL_SOURCE_PACKAGE TEXT NOT NULL,
                $COL_WALLET_LABEL TEXT NOT NULL,
                $COL_AMOUNT_MINOR INTEGER NOT NULL,
                $COL_CURRENCY TEXT NOT NULL,
                $COL_MERCHANT TEXT NOT NULL,
                $COL_CATEGORY TEXT NOT NULL,
                $COL_CARD_LAST4 TEXT,
                $COL_TX_TIME_MS INTEGER NOT NULL,
                $COL_PARSE_SOURCE TEXT NOT NULL,
                $COL_RAW_TITLE TEXT,
                $COL_RAW_BODY TEXT,
                $COL_NOTE TEXT,
                $COL_CREATED_AT_MS INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_tx_time ON $TABLE_TRANSACTIONS($COL_TX_TIME_MS DESC)"
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_RAW_NOTIFICATIONS (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_DEDUP_KEY TEXT UNIQUE NOT NULL,
                $COL_PACKAGE_NAME TEXT NOT NULL,
                $COL_APP_LABEL TEXT NOT NULL,
                $COL_TITLE TEXT NOT NULL,
                $COL_BODY TEXT NOT NULL,
                $COL_POSTED_AT_MS INTEGER NOT NULL,
                $COL_STATUS TEXT NOT NULL,
                $COL_LAST_ERROR TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_raw_status_time ON $TABLE_RAW_NOTIFICATIONS($COL_STATUS, $COL_POSTED_AT_MS ASC)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial v1 schema
    }

    fun enqueueRawNotification(
        packageName: String,
        appLabel: String,
        title: String,
        body: String,
        postedAtMs: Long,
        dedupKey: String = computeDedupKey(packageName, title, body, postedAtMs)
    ): Long {
        val values = ContentValues().apply {
            put(COL_DEDUP_KEY, dedupKey)
            put(COL_PACKAGE_NAME, packageName)
            put(COL_APP_LABEL, appLabel)
            put(COL_TITLE, title)
            put(COL_BODY, body)
            put(COL_POSTED_AT_MS, postedAtMs)
            put(COL_STATUS, RawNotificationStatus.PENDING.name)
        }
        return writableDatabase.insertWithOnConflict(
            TABLE_RAW_NOTIFICATIONS,
            null,
            values,
            SQLiteDatabase.CONFLICT_IGNORE
        )
    }

    fun getPendingRawNotifications(limit: Int = 50): List<RawNotificationRecord> {
        val results = mutableListOf<RawNotificationRecord>()
        readableDatabase.query(
            TABLE_RAW_NOTIFICATIONS,
            null,
            "$COL_STATUS = ?",
            arrayOf(RawNotificationStatus.PENDING.name),
            null,
            null,
            "$COL_POSTED_AT_MS ASC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                results.add(cursor.toRawNotificationRecord())
            }
        }
        return results
    }

    fun getRecentRawNotifications(limit: Int = 30): List<RawNotificationRecord> {
        val results = mutableListOf<RawNotificationRecord>()
        readableDatabase.query(
            TABLE_RAW_NOTIFICATIONS,
            null,
            null,
            null,
            null,
            null,
            "$COL_POSTED_AT_MS DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                results.add(cursor.toRawNotificationRecord())
            }
        }
        return results
    }

    fun updateRawNotificationStatus(
        id: Long,
        status: RawNotificationStatus,
        lastError: String? = null
    ) {
        val values = ContentValues().apply {
            put(COL_STATUS, status.name)
            put(COL_LAST_ERROR, lastError)
        }
        writableDatabase.update(
            TABLE_RAW_NOTIFICATIONS,
            values,
            "$COL_ID = ?",
            arrayOf(id.toString())
        )
    }

    fun pruneOldRawNotifications(keepCount: Int = 200) {
        writableDatabase.execSQL(
            """
            DELETE FROM $TABLE_RAW_NOTIFICATIONS
            WHERE $COL_ID NOT IN (
                SELECT $COL_ID FROM $TABLE_RAW_NOTIFICATIONS
                ORDER BY $COL_POSTED_AT_MS DESC
                LIMIT ?
            )
            """.trimIndent(),
            arrayOf(keepCount)
        )
    }

    fun upsertTransaction(record: TransactionRecord): Long {
        val existingId = findTransactionIdByDedupKey(record.dedupKey)
        val values = record.toContentValues()
        return if (existingId != null) {
            writableDatabase.update(
                TABLE_TRANSACTIONS,
                values,
                "$COL_ID = ?",
                arrayOf(existingId.toString())
            )
            existingId
        } else {
            writableDatabase.insert(TABLE_TRANSACTIONS, null, values)
        }
    }

    fun updateTransaction(record: TransactionRecord): Boolean {
        val updated = writableDatabase.update(
            TABLE_TRANSACTIONS,
            record.toContentValues(),
            "$COL_ID = ?",
            arrayOf(record.id.toString())
        )
        return updated > 0
    }

    fun deleteTransaction(id: Long): Boolean {
        return writableDatabase.delete(
            TABLE_TRANSACTIONS,
            "$COL_ID = ?",
            arrayOf(id.toString())
        ) > 0
    }

    fun getAllTransactions(): List<TransactionRecord> {
        val results = mutableListOf<TransactionRecord>()
        readableDatabase.query(
            TABLE_TRANSACTIONS,
            null,
            null,
            null,
            null,
            null,
            "$COL_TX_TIME_MS DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                results.add(cursor.toTransactionRecord())
            }
        }
        return results
    }

    fun getTransactionsForMonth(year: Int, monthOneBased: Int): List<TransactionRecord> {
        val start = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthOneBased - 1)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val end = Calendar.getInstance().apply {
            timeInMillis = start
            add(Calendar.MONTH, 1)
        }.timeInMillis

        val results = mutableListOf<TransactionRecord>()
        readableDatabase.query(
            TABLE_TRANSACTIONS,
            null,
            "$COL_TX_TIME_MS >= ? AND $COL_TX_TIME_MS < ?",
            arrayOf(start.toString(), end.toString()),
            null,
            null,
            "$COL_TX_TIME_MS DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                results.add(cursor.toTransactionRecord())
            }
        }
        return results
    }

    fun getHeuristicTransactions(): List<TransactionRecord> {
        val results = mutableListOf<TransactionRecord>()
        readableDatabase.query(
            TABLE_TRANSACTIONS,
            null,
            "$COL_PARSE_SOURCE = ? AND ($COL_RAW_TITLE IS NOT NULL OR $COL_RAW_BODY IS NOT NULL)",
            arrayOf(ParseSource.HEURISTIC.name),
            null,
            null,
            "$COL_TX_TIME_MS DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                results.add(cursor.toTransactionRecord())
            }
        }
        return results
    }

    private fun findTransactionIdByDedupKey(dedupKey: String): Long? {
        readableDatabase.query(
            TABLE_TRANSACTIONS,
            arrayOf(COL_ID),
            "$COL_DEDUP_KEY = ?",
            arrayOf(dedupKey),
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    private fun TransactionRecord.toContentValues(): ContentValues = ContentValues().apply {
        put(COL_DEDUP_KEY, dedupKey)
        put(COL_SOURCE_PACKAGE, sourcePackage)
        put(COL_WALLET_LABEL, walletLabel)
        put(COL_AMOUNT_MINOR, amountMinor)
        put(COL_CURRENCY, currency)
        put(COL_MERCHANT, merchant)
        put(COL_CATEGORY, category.name)
        put(COL_CARD_LAST4, cardLast4)
        put(COL_TX_TIME_MS, transactionTimeMs)
        put(COL_PARSE_SOURCE, parseSource.name)
        put(COL_RAW_TITLE, rawTitle)
        put(COL_RAW_BODY, rawBody)
        put(COL_NOTE, note)
        put(COL_CREATED_AT_MS, createdAtMs)
    }

    private fun Cursor.toTransactionRecord(): TransactionRecord = TransactionRecord(
        id = getLong(getColumnIndexOrThrow(COL_ID)),
        dedupKey = getString(getColumnIndexOrThrow(COL_DEDUP_KEY)),
        sourcePackage = getString(getColumnIndexOrThrow(COL_SOURCE_PACKAGE)),
        walletLabel = getString(getColumnIndexOrThrow(COL_WALLET_LABEL)),
        amountMinor = getLong(getColumnIndexOrThrow(COL_AMOUNT_MINOR)),
        currency = getString(getColumnIndexOrThrow(COL_CURRENCY)),
        merchant = getString(getColumnIndexOrThrow(COL_MERCHANT)),
        category = SpendingCategory.fromName(getString(getColumnIndexOrThrow(COL_CATEGORY))),
        cardLast4 = getStringOrNull(COL_CARD_LAST4),
        transactionTimeMs = getLong(getColumnIndexOrThrow(COL_TX_TIME_MS)),
        parseSource = ParseSource.fromRaw(getString(getColumnIndexOrThrow(COL_PARSE_SOURCE))),
        rawTitle = getStringOrNull(COL_RAW_TITLE),
        rawBody = getStringOrNull(COL_RAW_BODY),
        note = getStringOrNull(COL_NOTE),
        createdAtMs = getLong(getColumnIndexOrThrow(COL_CREATED_AT_MS))
    )

    private fun Cursor.toRawNotificationRecord(): RawNotificationRecord = RawNotificationRecord(
        id = getLong(getColumnIndexOrThrow(COL_ID)),
        dedupKey = getString(getColumnIndexOrThrow(COL_DEDUP_KEY)),
        packageName = getString(getColumnIndexOrThrow(COL_PACKAGE_NAME)),
        appLabel = getString(getColumnIndexOrThrow(COL_APP_LABEL)),
        title = getString(getColumnIndexOrThrow(COL_TITLE)),
        body = getString(getColumnIndexOrThrow(COL_BODY)),
        postedAtMs = getLong(getColumnIndexOrThrow(COL_POSTED_AT_MS)),
        status = RawNotificationStatus.fromRaw(getString(getColumnIndexOrThrow(COL_STATUS))),
        lastError = getStringOrNull(COL_LAST_ERROR)
    )

    private fun Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    companion object {
        private const val DEFAULT_DB_NAME = "payswitch_transactions.db"
        private const val DB_VERSION = 1

        private const val TABLE_TRANSACTIONS = "transactions"
        private const val TABLE_RAW_NOTIFICATIONS = "raw_notifications"

        private const val COL_ID = "id"
        private const val COL_DEDUP_KEY = "dedup_key"
        private const val COL_SOURCE_PACKAGE = "source_package"
        private const val COL_WALLET_LABEL = "wallet_label"
        private const val COL_AMOUNT_MINOR = "amount_minor"
        private const val COL_CURRENCY = "currency"
        private const val COL_MERCHANT = "merchant"
        private const val COL_CATEGORY = "category"
        private const val COL_CARD_LAST4 = "card_last4"
        private const val COL_TX_TIME_MS = "transaction_time_ms"
        private const val COL_PARSE_SOURCE = "parse_source"
        private const val COL_RAW_TITLE = "raw_title"
        private const val COL_RAW_BODY = "raw_body"
        private const val COL_NOTE = "note"
        private const val COL_CREATED_AT_MS = "created_at_ms"

        private const val COL_PACKAGE_NAME = "package_name"
        private const val COL_APP_LABEL = "app_label"
        private const val COL_TITLE = "title"
        private const val COL_BODY = "body"
        private const val COL_POSTED_AT_MS = "posted_at_ms"
        private const val COL_STATUS = "status"
        private const val COL_LAST_ERROR = "last_error"

        private const val DEDUP_WINDOW_MS = 5 * 60 * 1000L

        @Volatile
        private var instance: PaySwitchDatabase? = null

        fun getInstance(context: Context): PaySwitchDatabase {
            return instance ?: synchronized(this) {
                instance ?: PaySwitchDatabase(context.applicationContext).also { instance = it }
            }
        }

        internal fun resetInstanceForTests() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }

        fun computeDedupKey(
            packageName: String,
            title: String,
            body: String,
            postedAtMs: Long
        ): String {
            val bucket = postedAtMs / DEDUP_WINDOW_MS
            val normalized = listOf(
                packageName.trim().lowercase(Locale.ROOT),
                title.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT),
                body.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT),
                bucket.toString()
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun exportTransactionsToCsv(records: List<TransactionRecord>): String {
            val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
            val sb = StringBuilder()
            sb.appendLine("Date,Time,Wallet,Merchant,Category,Amount,Currency,Card,Source,Note")
            for (tx in records) {
                val date = Date(tx.transactionTimeMs)
                val major = tx.amountMinor / 100
                val minor = kotlin.math.abs(tx.amountMinor % 100)
                val amountDecimal = String.format(Locale.US, "%d.%02d", major, minor)
                val row = listOf(
                    dateFmt.format(date),
                    timeFmt.format(date),
                    tx.walletLabel,
                    tx.merchant,
                    tx.category.displayName,
                    amountDecimal,
                    tx.currency,
                    tx.cardLast4.orEmpty(),
                    tx.parseSource.label,
                    tx.note.orEmpty()
                ).joinToString(",") { escapeCsvField(it) }
                sb.appendLine(row)
            }
            return sb.toString()
        }

        private fun escapeCsvField(value: String): String {
            return if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"${value.replace("\"", "\"\"")}\""
            } else {
                value
            }
        }
    }
}
