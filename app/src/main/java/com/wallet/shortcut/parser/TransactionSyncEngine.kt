package com.wallet.shortcut.parser

import android.content.Context
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.ParsedTransactionCandidate
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.RawNotificationRecord
import com.wallet.shortcut.data.RawNotificationStatus
import com.wallet.shortcut.data.TrackedAppsPreferences
import com.wallet.shortcut.data.TransactionRecord

data class SyncResult(
    val processedCount: Int,
    val savedAiCount: Int,
    val savedLocalCount: Int,
    val ignoredCount: Int,
    val aiStatus: AiParserStatus,
    val aiStatusDetail: String? = null
)

data class TestParseResult(
    val candidate: ParsedTransactionCandidate,
    val source: ParseSource,
    val diagnostic: String
)

class TransactionSyncEngine(
    private val db: PaySwitchDatabase,
    private val aiParser: AiTransactionParser = GeminiNanoTransactionParser()
) {

    val lastAiStatusDetail: String?
        get() = aiParser.lastStatusDetail

    suspend fun checkAiStatus(context: Context): AiParserStatus {
        if (!TrackedAppsPreferences.isAiParserEnabled(context)) {
            return AiParserStatus.DISABLED
        }
        return aiParser.checkStatus()
    }

    suspend fun requestAiDownload(
        context: Context,
        onProgress: (String) -> Unit = {}
    ): AiParserStatus {
        if (!TrackedAppsPreferences.isAiParserEnabled(context)) {
            return AiParserStatus.DISABLED
        }
        return aiParser.ensureDownloaded(onProgress)
    }

    suspend fun syncPendingNotifications(
        context: Context,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): SyncResult {
        val pending = db.getPendingRawNotifications(limit = 50)
        val aiStatus = checkAiStatus(context)
        if (pending.isEmpty()) {
            return SyncResult(0, 0, 0, 0, aiStatus, aiParser.lastStatusDetail)
        }

        val useAi = aiStatus == AiParserStatus.READY
        var savedAi = 0
        var savedLocal = 0
        var ignored = 0

        pending.forEachIndexed { index, raw ->
            onProgress(index + 1, pending.size)
            val outcome = parseSingleNotification(raw, useAi)
            when (outcome.first) {
                RawNotificationStatus.PARSED_AI -> savedAi++
                RawNotificationStatus.PARSED_LOCAL -> savedLocal++
                RawNotificationStatus.IGNORED -> ignored++
                else -> Unit
            }
        }

        db.pruneOldRawNotifications(keepCount = 200)
        return SyncResult(
            processedCount = pending.size,
            savedAiCount = savedAi,
            savedLocalCount = savedLocal,
            ignoredCount = ignored,
            aiStatus = aiStatus,
            aiStatusDetail = aiParser.lastStatusDetail
        )
    }

    suspend fun reparseHeuristicTransactions(
        context: Context,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int {
        val aiStatus = checkAiStatus(context)
        if (aiStatus != AiParserStatus.READY) return 0

        val localItems = db.getHeuristicTransactions()
        var upgraded = 0
        localItems.forEachIndexed { index, tx ->
            onProgress(index + 1, localItems.size)
            val title = tx.rawTitle.orEmpty()
            val body = tx.rawBody.orEmpty()
            val aiOutcome = aiParser.parse(tx.walletLabel, title, body)
            if (aiOutcome is AiParseOutcome.Parsed &&
                aiOutcome.candidate.isTransaction &&
                aiOutcome.candidate.amountMinor != null
            ) {
                val c = aiOutcome.candidate
                db.updateTransaction(
                    tx.copy(
                        amountMinor = c.amountMinor,
                        currency = c.currency,
                        merchant = c.merchant,
                        category = c.category,
                        cardLast4 = c.cardLast4 ?: tx.cardLast4,
                        parseSource = ParseSource.AI
                    )
                )
                upgraded++
            }
        }
        return upgraded
    }

    suspend fun reparseSingleTransaction(
        context: Context,
        tx: TransactionRecord
    ): TransactionRecord? {
        if (checkAiStatus(context) != AiParserStatus.READY) return null
        val title = tx.rawTitle.orEmpty()
        val body = tx.rawBody.orEmpty()
        if (title.isBlank() && body.isBlank()) return null

        val outcome = aiParser.parse(tx.walletLabel, title, body)
        if (outcome is AiParseOutcome.Parsed &&
            outcome.candidate.isTransaction &&
            outcome.candidate.amountMinor != null
        ) {
            val c = outcome.candidate
            val updated = tx.copy(
                amountMinor = c.amountMinor,
                currency = c.currency,
                merchant = c.merchant,
                category = c.category,
                cardLast4 = c.cardLast4 ?: tx.cardLast4,
                parseSource = ParseSource.AI
            )
            db.updateTransaction(updated)
            return updated
        }
        return null
    }

    suspend fun testParse(
        context: Context,
        appLabel: String,
        title: String,
        body: String
    ): TestParseResult {
        val aiStatus = checkAiStatus(context)
        if (aiStatus == AiParserStatus.READY) {
            when (val aiOutcome = aiParser.parse(appLabel, title, body)) {
                is AiParseOutcome.Parsed -> {
                    return TestParseResult(
                        candidate = aiOutcome.candidate,
                        source = ParseSource.AI,
                        diagnostic = "Parsed on-device with Gemini Nano"
                    )
                }

                is AiParseOutcome.Failed -> {
                    val fallback = HeuristicTransactionParser.parse(appLabel, title, body)
                    return TestParseResult(
                        candidate = fallback,
                        source = ParseSource.HEURISTIC,
                        diagnostic = "Gemini Nano fallback (${aiOutcome.reason})"
                    )
                }

                is AiParseOutcome.Unavailable -> {
                    val fallback = HeuristicTransactionParser.parse(appLabel, title, body)
                    return TestParseResult(
                        candidate = fallback,
                        source = ParseSource.HEURISTIC,
                        diagnostic = aiOutcome.reason
                    )
                }
            }
        }

        val fallback = HeuristicTransactionParser.parse(appLabel, title, body)
        val detail = aiParser.lastStatusDetail
        val diag = if (!detail.isNullOrBlank() && aiStatus == AiParserStatus.UNAVAILABLE) {
            "${aiStatus.summary} · $detail"
        } else {
            aiStatus.summary
        }
        return TestParseResult(
            candidate = fallback,
            source = ParseSource.HEURISTIC,
            diagnostic = diag
        )
    }

    fun close() {
        aiParser.close()
    }

    private suspend fun parseSingleNotification(
        raw: RawNotificationRecord,
        useAi: Boolean
    ): Pair<RawNotificationStatus, String?> {
        var fallbackReason: String? = null

        if (useAi) {
            when (val aiOutcome = aiParser.parse(raw.appLabel, raw.title, raw.body)) {
                is AiParseOutcome.Parsed -> {
                    val candidate = aiOutcome.candidate
                    if (!candidate.isTransaction || candidate.amountMinor == null) {
                        db.updateRawNotificationStatus(raw.id, RawNotificationStatus.IGNORED, null)
                        return RawNotificationStatus.IGNORED to null
                    }
                    saveTransaction(raw, candidate, ParseSource.AI)
                    db.updateRawNotificationStatus(raw.id, RawNotificationStatus.PARSED_AI, null)
                    return RawNotificationStatus.PARSED_AI to null
                }

                is AiParseOutcome.Failed -> fallbackReason = aiOutcome.reason
                is AiParseOutcome.Unavailable -> fallbackReason = aiOutcome.reason
            }
        }

        val heuristic = HeuristicTransactionParser.parse(raw.appLabel, raw.title, raw.body)
        if (!heuristic.isTransaction || heuristic.amountMinor == null) {
            db.updateRawNotificationStatus(raw.id, RawNotificationStatus.IGNORED, fallbackReason)
            return RawNotificationStatus.IGNORED to fallbackReason
        }

        saveTransaction(raw, heuristic, ParseSource.HEURISTIC)
        db.updateRawNotificationStatus(raw.id, RawNotificationStatus.PARSED_LOCAL, fallbackReason)
        return RawNotificationStatus.PARSED_LOCAL to fallbackReason
    }

    private fun saveTransaction(
        raw: RawNotificationRecord,
        candidate: ParsedTransactionCandidate,
        source: ParseSource
    ) {
        val amountMinor = candidate.amountMinor ?: return
        db.upsertTransaction(
            TransactionRecord(
                dedupKey = raw.dedupKey,
                sourcePackage = raw.packageName,
                walletLabel = raw.appLabel,
                amountMinor = amountMinor,
                currency = candidate.currency,
                merchant = candidate.merchant,
                category = candidate.category,
                cardLast4 = candidate.cardLast4,
                transactionTimeMs = raw.postedAtMs,
                parseSource = source,
                rawTitle = raw.title,
                rawBody = raw.body
            )
        )
    }
}
