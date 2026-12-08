package com.wallet.shortcut.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteQueryBuilder
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.security.MessageDigest
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Local store for transactions and the raw-notification queue.
 *
 * Production builds open the file through SQLCipher (see [DatabaseEncryption]); tests, and devices
 * where encryption cannot be set up, use platform SQLite through [FrameworkSQLiteOpenHelperFactory].
 */
class PaySwitchDatabase internal constructor(
    context: Context,
    dbName: String? = DEFAULT_DB_NAME,
    openHelperFactory: SupportSQLiteOpenHelper.Factory = FrameworkSQLiteOpenHelperFactory()
) : AutoCloseable {

    private val helper: SupportSQLiteOpenHelper = openHelperFactory.create(
        SupportSQLiteOpenHelper.Configuration.builder(context.applicationContext)
            .name(dbName)
            .callback(Schema)
            .build()
    ).apply {
        // WAL lets the notification listener write while the UI reads without lock contention.
        setWriteAheadLoggingEnabled(true)
    }

    private val writableDatabase: SupportSQLiteDatabase get() = helper.writableDatabase
    private val readableDatabase: SupportSQLiteDatabase get() = helper.readableDatabase

    override fun close() = helper.close()

    private object Schema : SupportSQLiteOpenHelper.Callback(DB_VERSION) {
        override fun onCreate(db: SupportSQLiteDatabase) {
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

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) migrateAmountsToCurrencyMinorUnits(db)
        }

        /**
         * v1 stored every amount in hundredths. v2 stores ISO 4217 minor units, so 3-decimal currencies
         * (KWD, BHD, OMR, JOD, …) are scaled ×10 and 0-decimal ones (JPY, KRW, …) ÷100, rounded.
         */
        private fun migrateAmountsToCurrencyMinorUnits(db: SupportSQLiteDatabase) {
            val currencies = buildList {
                db.query("SELECT DISTINCT $COL_CURRENCY FROM $TABLE_TRANSACTIONS").use { c ->
                    while (c.moveToNext()) add(c.getString(0))
                }
            }
            for (currency in currencies) {
                val expression = when (currencyFractionDigits(currency)) {
                    3 -> "$COL_AMOUNT_MINOR * 10"
                    // Round half away from zero; SQLite integer division truncates toward zero.
                    1 ->
                        "CASE WHEN $COL_AMOUNT_MINOR >= 0 THEN ($COL_AMOUNT_MINOR + 5) / 10 " +
                            "ELSE ($COL_AMOUNT_MINOR - 5) / 10 END"
                    0 ->
                        "CASE WHEN $COL_AMOUNT_MINOR >= 0 THEN ($COL_AMOUNT_MINOR + 50) / 100 " +
                            "ELSE ($COL_AMOUNT_MINOR - 50) / 100 END"
                    else -> continue
                }
                db.execSQL(
                    "UPDATE $TABLE_TRANSACTIONS SET $COL_AMOUNT_MINOR = $expression WHERE $COL_CURRENCY = ?",
                    arrayOf<Any>(currency)
                )
            }
        }
    }

    private val _rawNotificationInserts = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /**
     * Emits after a new raw notification is queued, so a visible screen can sync immediately
     * instead of waiting for the next resume. Conflated: bursts collapse into one signal.
     */
    val rawNotificationInserts: SharedFlow<Unit> = _rawNotificationInserts.asSharedFlow()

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
        val db = writableDatabase
        db.beginTransaction()
        val rowId = try {
            val id = if (hasNearDuplicate(db, packageName, title, body, postedAtMs)) {
                -1L
            } else {
                db.insert(TABLE_RAW_NOTIFICATIONS, SQLiteDatabase.CONFLICT_IGNORE, values)
            }
            db.setTransactionSuccessful()
            id
        } finally {
            db.endTransaction()
        }
        if (rowId != -1L) _rawNotificationInserts.tryEmit(Unit)
        return rowId
    }

    /**
     * Sliding-window de-duplication: true if the same app already queued a notification with the same
     * normalized title and body within ±[DEDUP_WINDOW_MS] of [postedAtMs]. Unlike the fixed time
     * buckets in [computeDedupKey], this also catches repeats that fall either side of a bucket
     * boundary (e.g. 12:04:50 and 12:05:10). Must run inside the insert transaction.
     */
    private fun hasNearDuplicate(
        db: SupportSQLiteDatabase,
        packageName: String,
        title: String,
        body: String,
        postedAtMs: Long
    ): Boolean {
        val normalizedTitle = normalizeForDedup(title)
        val normalizedBody = normalizeForDedup(body)
        db.queryTable(
            table = TABLE_RAW_NOTIFICATIONS,
            columns = arrayOf(COL_TITLE, COL_BODY),
            selection = "$COL_PACKAGE_NAME = ? AND $COL_POSTED_AT_MS BETWEEN ? AND ?",
            selectionArgs = arrayOf(
                packageName,
                (postedAtMs - DEDUP_WINDOW_MS).toString(),
                (postedAtMs + DEDUP_WINDOW_MS).toString()
            )
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (normalizeForDedup(cursor.getString(0)) == normalizedTitle &&
                    normalizeForDedup(cursor.getString(1)) == normalizedBody
                ) {
                    return true
                }
            }
        }
        return false
    }

    fun getPendingRawNotifications(limit: Int = 50): List<RawNotificationRecord> {
        return readableDatabase.queryTable(
            table = TABLE_RAW_NOTIFICATIONS,
            selection = "$COL_STATUS = ?",
            selectionArgs = arrayOf(RawNotificationStatus.PENDING.name),
            orderBy = "$COL_POSTED_AT_MS ASC",
            limit = limit.toString()
        ).use { cursor -> cursor.mapRows { toRawNotificationRecord() } }
    }

    fun countPendingRawNotifications(): Int {
        return readableDatabase.query(
            "SELECT COUNT(*) FROM $TABLE_RAW_NOTIFICATIONS WHERE $COL_STATUS = ?",
            arrayOf(RawNotificationStatus.PENDING.name)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun getRecentRawNotifications(limit: Int = 30): List<RawNotificationRecord> {
        return readableDatabase.queryTable(
            table = TABLE_RAW_NOTIFICATIONS,
            orderBy = "$COL_POSTED_AT_MS DESC",
            limit = limit.toString()
        ).use { cursor -> cursor.mapRows { toRawNotificationRecord() } }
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
            SQLiteDatabase.CONFLICT_NONE,
            values,
            "$COL_ID = ?",
            arrayOf(id.toString())
        )
    }

    /**
     * Keeps the [keepCount] most recent *processed* raw notifications. Rows still PENDING are never
     * pruned, so unparsed purchase alerts cannot be lost before the next sync.
     */
    fun pruneOldRawNotifications(keepCount: Int = 200) {
        val pending = RawNotificationStatus.PENDING.name
        writableDatabase.execSQL(
            """
            DELETE FROM $TABLE_RAW_NOTIFICATIONS
            WHERE $COL_STATUS != ?
              AND $COL_ID NOT IN (
                SELECT $COL_ID FROM $TABLE_RAW_NOTIFICATIONS
                WHERE $COL_STATUS != ?
                ORDER BY $COL_POSTED_AT_MS DESC
                LIMIT ?
            )
            """.trimIndent(),
            arrayOf<Any>(pending, pending, keepCount)
        )
    }

    /**
     * Inserts a transaction, or updates the existing row with the same dedup key. The lookup and
     * write run in one transaction. On update the user's note and the original creation time are
     * preserved, and rows the user edited by hand (MANUAL) are left untouched.
     */
    fun upsertTransaction(record: TransactionRecord): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = findTransactionByDedupKey(db, record.dedupKey)
            val id = if (existing != null) {
                if (existing.second != ParseSource.MANUAL) {
                    val values = record.toContentValues().apply {
                        remove(COL_CREATED_AT_MS)
                        if (record.note == null) remove(COL_NOTE)
                    }
                    db.update(
                        TABLE_TRANSACTIONS,
                        SQLiteDatabase.CONFLICT_NONE,
                        values,
                        "$COL_ID = ?",
                        arrayOf(existing.first.toString())
                    )
                }
                existing.first
            } else {
                db.insert(TABLE_TRANSACTIONS, SQLiteDatabase.CONFLICT_ABORT, record.toContentValues())
            }
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    fun updateTransaction(record: TransactionRecord): Boolean {
        val updated = writableDatabase.update(
            TABLE_TRANSACTIONS,
            SQLiteDatabase.CONFLICT_NONE,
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
        return readableDatabase.queryTable(
            table = TABLE_TRANSACTIONS,
            orderBy = "$COL_TX_TIME_MS DESC"
        ).use { cursor -> cursor.mapRows { toTransactionRecord() } }
    }

    fun getTransactionsForMonth(
        year: Int,
        monthOneBased: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<TransactionRecord> {
        val month = YearMonth.of(year, monthOneBased)
        return getTransactionsBetween(
            startMs = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            endMsExclusive = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        )
    }

    /** Transactions with `startMs <= time < endMsExclusive`, newest first (served by `idx_tx_time`). */
    fun getTransactionsBetween(startMs: Long, endMsExclusive: Long): List<TransactionRecord> =
        readableDatabase.queryTable(
            table = TABLE_TRANSACTIONS,
            selection = "$COL_TX_TIME_MS >= ? AND $COL_TX_TIME_MS < ?",
            selectionArgs = arrayOf(startMs.toString(), endMsExclusive.toString()),
            orderBy = "$COL_TX_TIME_MS DESC"
        ).use { cursor -> cursor.mapRows { toTransactionRecord() } }

    fun countTransactions(): Int =
        readableDatabase.query("SELECT COUNT(*) FROM $TABLE_TRANSACTIONS")
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Number of heuristic rows that still have raw text and can be re-parsed with Gemini Nano. */
    fun countReparseableHeuristicTransactions(): Int =
        readableDatabase.query(
            "SELECT COUNT(*) FROM $TABLE_TRANSACTIONS WHERE $COL_PARSE_SOURCE = ? AND " +
                "(($COL_RAW_TITLE IS NOT NULL AND $COL_RAW_TITLE != '') OR " +
                "($COL_RAW_BODY IS NOT NULL AND $COL_RAW_BODY != ''))",
            arrayOf(ParseSource.HEURISTIC.name)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Currency of the most recent transaction, or null when there are none. */
    fun getMostRecentCurrency(): String? =
        readableDatabase.query(
            "SELECT $COL_CURRENCY FROM $TABLE_TRANSACTIONS ORDER BY $COL_TX_TIME_MS DESC LIMIT 1"
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /**
     * Data minimization: drops raw bank-notification text older than [cutoffMs]. Processed queue rows
     * are deleted, and transactions keep their parsed fields but lose `raw_title` / `raw_body` (so they
     * can no longer be re-parsed). PENDING queue rows are kept until they have been parsed.
     */
    fun purgeRawTextOlderThan(cutoffMs: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "DELETE FROM $TABLE_RAW_NOTIFICATIONS WHERE $COL_STATUS != ? AND $COL_POSTED_AT_MS < ?",
                arrayOf<Any>(RawNotificationStatus.PENDING.name, cutoffMs)
            )
            db.execSQL(
                "UPDATE $TABLE_TRANSACTIONS SET $COL_RAW_TITLE = NULL, $COL_RAW_BODY = NULL " +
                    "WHERE $COL_TX_TIME_MS < ? AND ($COL_RAW_TITLE IS NOT NULL OR $COL_RAW_BODY IS NOT NULL)",
                arrayOf<Any>(cutoffMs)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getHeuristicTransactions(): List<TransactionRecord> {
        return readableDatabase.queryTable(
            table = TABLE_TRANSACTIONS,
            selection = "$COL_PARSE_SOURCE = ? AND ($COL_RAW_TITLE IS NOT NULL OR $COL_RAW_BODY IS NOT NULL)",
            selectionArgs = arrayOf(ParseSource.HEURISTIC.name),
            orderBy = "$COL_TX_TIME_MS DESC"
        ).use { cursor -> cursor.mapRows { toTransactionRecord() } }
    }

    private fun findTransactionByDedupKey(
        db: SupportSQLiteDatabase,
        dedupKey: String
    ): Pair<Long, ParseSource>? {
        db.queryTable(
            table = TABLE_TRANSACTIONS,
            columns = arrayOf(COL_ID, COL_PARSE_SOURCE),
            selection = "$COL_DEDUP_KEY = ?",
            selectionArgs = arrayOf(dedupKey),
            limit = "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) {
                cursor.getLong(0) to ParseSource.fromRaw(cursor.getString(1))
            } else {
                null
            }
        }
    }

    private fun SupportSQLiteDatabase.queryTable(
        table: String,
        columns: Array<String>? = null,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        orderBy: String? = null,
        limit: String? = null
    ): Cursor {
        val builder = SupportSQLiteQueryBuilder.builder(table)
            .columns(columns)
            .selection(selection, selectionArgs)
            .orderBy(orderBy)
        if (limit != null) builder.limit(limit)
        return query(builder.create())
    }

    private inline fun <T> Cursor.mapRows(transform: Cursor.() -> T): List<T> {
        val results = ArrayList<T>(count.coerceAtLeast(0))
        while (moveToNext()) results.add(transform())
        return results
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
        internal const val DEFAULT_DB_NAME = "payswitch_transactions.db"
        internal const val DB_VERSION = 2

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

        /** Bucket size for [computeDedupKey] and half-width of the sliding duplicate window. */
        private const val DEDUP_WINDOW_MS = 5 * 60 * 1000L
        private val WHITESPACE = Regex("\\s+")
        private val CSV_FORMULA_PREFIXES = charArrayOf('=', '+', '-', '@', '\t', '\r')

        @Volatile
        private var instance: PaySwitchDatabase? = null

        fun getInstance(context: Context): PaySwitchDatabase {
            return instance ?: synchronized(this) {
                instance ?: run {
                    val appContext = context.applicationContext
                    PaySwitchDatabase(
                        appContext,
                        DEFAULT_DB_NAME,
                        DatabaseEncryption.openHelperFactory(appContext, DEFAULT_DB_NAME)
                    )
                }.also { instance = it }
            }
        }

        internal fun resetInstanceForTests() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }

        /** Whitespace- and case-insensitive form used by both de-duplication checks. */
        private fun normalizeForDedup(text: String): String =
            text.trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)

        /**
         * Stable row key (unique per app, normalized text and fixed 5-minute bucket). Exact replays,
         * such as the reconnect sweep re-posting the same notification, collide here; near-duplicates
         * across bucket boundaries are caught by the sliding-window check in [enqueueRawNotification].
         */
        fun computeDedupKey(
            packageName: String,
            title: String,
            body: String,
            postedAtMs: Long
        ): String {
            val bucket = postedAtMs / DEDUP_WINDOW_MS
            val normalized = listOf(
                packageName.trim().lowercase(Locale.ROOT),
                normalizeForDedup(title),
                normalizeForDedup(body),
                bucket.toString()
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun exportTransactionsToCsv(
            records: List<TransactionRecord>,
            zone: ZoneId = ZoneId.systemDefault()
        ): String {
            val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(zone)
            val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US).withZone(zone)
            val sb = StringBuilder()
            sb.appendLine("Date,Time,Wallet,Merchant,Category,Amount,Currency,Card,Source,Note")
            for (tx in records) {
                val date = Instant.ofEpochMilli(tx.transactionTimeMs)
                val amountDecimal = minorToPlainDecimal(tx.amountMinor, tx.currency)
                val row = listOf(
                    escapeCsvField(dateFmt.format(date)),
                    escapeCsvField(timeFmt.format(date)),
                    escapeCsvField(tx.walletLabel),
                    escapeCsvField(tx.merchant),
                    escapeCsvField(tx.category.displayName),
                    escapeCsvField(amountDecimal, neutralizeFormula = false),
                    escapeCsvField(tx.currency),
                    escapeCsvField(tx.cardLast4.orEmpty()),
                    escapeCsvField(tx.parseSource.label),
                    escapeCsvField(tx.note.orEmpty())
                ).joinToString(",")
                sb.appendLine(row)
            }
            return sb.toString()
        }

        /**
         * RFC-4180 quoting plus spreadsheet formula neutralization: text cells starting with
         * `= + - @ TAB CR` are prefixed with `'` so Excel/Sheets treat them as literal text.
         */
        internal fun escapeCsvField(value: String, neutralizeFormula: Boolean = true): String {
            val safe = if (neutralizeFormula && value.isNotEmpty() && value[0] in CSV_FORMULA_PREFIXES) {
                "'$value"
            } else {
                value
            }
            return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"${safe.replace("\"", "\"\"")}\""
            } else {
                safe
            }
        }
    }
}
