package com.wallet.shortcut.parser

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParsedTransactionCandidate
import com.wallet.shortcut.data.SpendingCategory
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import org.json.JSONObject
import kotlin.math.roundToLong

sealed interface AiParseOutcome {
    data class Parsed(val candidate: ParsedTransactionCandidate) : AiParseOutcome
    data class Unavailable(val reason: String) : AiParseOutcome
    data class Failed(val reason: String) : AiParseOutcome
}

interface AiTransactionParser {
    val lastStatusDetail: String?
        get() = null

    suspend fun checkStatus(): AiParserStatus
    suspend fun ensureDownloaded(onProgress: (String) -> Unit = {}): AiParserStatus
    suspend fun parse(appLabel: String, title: String, body: String): AiParseOutcome
    fun close() {}
}

class GeminiNanoTransactionParser : AiTransactionParser {

    // Construct the client eagerly (wrapped safely for unit tests) to avoid the AICore
    // first-contact binding race documented in googlesamples/mlkit#1071.
    private var cachedModel: GenerativeModel? = runCatching { Generation.getClient() }.getOrNull()

    @Volatile
    override var lastStatusDetail: String? = null
        private set

    private fun getOrCreateModel(): GenerativeModel {
        return cachedModel ?: Generation.getClient().also { cachedModel = it }
    }

    override suspend fun checkStatus(): AiParserStatus {
        val firstAttempt = runCatching {
            getOrCreateModel().checkStatus()
        }
        val result = if (firstAttempt.isFailure) {
            // Brief retry handles transient AICore service-binding init race on cold start
            delay(350L)
            runCatching { getOrCreateModel().checkStatus() }
        } else {
            firstAttempt
        }

        return result.fold(
            onSuccess = { code ->
                when (code) {
                    FeatureStatus.AVAILABLE -> {
                        lastStatusDetail = null
                        AiParserStatus.READY
                    }
                    FeatureStatus.DOWNLOADABLE -> {
                        lastStatusDetail = null
                        AiParserStatus.DOWNLOADABLE
                    }
                    FeatureStatus.DOWNLOADING -> {
                        lastStatusDetail = null
                        AiParserStatus.DOWNLOADING
                    }
                    FeatureStatus.UNAVAILABLE -> {
                        lastStatusDetail = "AICore reported FeatureStatus.UNAVAILABLE"
                        AiParserStatus.UNAVAILABLE
                    }
                    else -> {
                        lastStatusDetail = "AICore status code: $code"
                        AiParserStatus.UNAVAILABLE
                    }
                }
            },
            onFailure = { error ->
                val detail = error.message?.takeIf { it.isNotBlank() }
                    ?: error::class.java.simpleName
                lastStatusDetail = detail.take(160)
                AiParserStatus.UNAVAILABLE
            }
        )
    }

    override suspend fun ensureDownloaded(onProgress: (String) -> Unit): AiParserStatus {
        val current = checkStatus()
        if (current != AiParserStatus.DOWNLOADABLE) return current

        return runCatching {
            getOrCreateModel().download().collect { status ->
                when (status) {
                    is DownloadStatus.DownloadStarted -> onProgress("Starting Gemini Nano download…")
                    is DownloadStatus.DownloadProgress -> onProgress("Downloading Gemini Nano…")
                    is DownloadStatus.DownloadCompleted -> onProgress("Gemini Nano ready")
                    is DownloadStatus.DownloadFailed -> {
                        lastStatusDetail = status.e.message ?: "Download failed"
                        onProgress("Gemini Nano download failed")
                    }
                }
            }
            checkStatus()
        }.getOrElse { error ->
            lastStatusDetail = (error.message ?: error::class.java.simpleName).take(160)
            AiParserStatus.UNAVAILABLE
        }
    }

    override suspend fun parse(
        appLabel: String,
        title: String,
        body: String
    ): AiParseOutcome {
        val status = checkStatus()
        if (status != AiParserStatus.READY) {
            val detail = lastStatusDetail?.let { "${status.summary} ($it)" } ?: status.summary
            return AiParseOutcome.Unavailable(detail)
        }

        val prompt = buildExtractionPrompt(appLabel, title, body)
        return try {
            val request = generateContentRequest(TextPart(prompt)) {
                temperature = 0.0f
                candidateCount = 1
            }
            val response = getOrCreateModel().generateContent(request)
            val rawOutput = response.candidates.firstOrNull()?.text.orEmpty()
            parseModelJsonResponse(rawOutput, appLabel, title, body)
        } catch (e: Exception) {
            AiParseOutcome.Failed(e.message ?: e::class.java.simpleName)
        }
    }

    override fun close() {
        runCatching { cachedModel?.close() }
        cachedModel = null
    }

    companion object {
        internal fun buildExtractionPrompt(appLabel: String, title: String, body: String): String {
            return """
You extract bank/wallet purchase transactions from Android notifications (English or Arabic).
Respond with ONLY a single valid JSON object and no extra text or markdown.
Schema:
{"is_transaction":boolean,"amount":number|null,"currency":string,"merchant":string,"category":string,"card_last4":string|null}

Rules:
- Set "is_transaction" to true ONLY for completed purchases, payments, or debits.
- Set "is_transaction" to false for OTPs, login alerts, declined/failed payments, marketing promos, or balance-only alerts.
- Convert Arabic-Indic digits to standard decimal numbers.
- Normalize Egyptian pound (LE, L.E., ج.م, جنيه) to "EGP".
- "category" MUST be exactly one of: Food & Dining, Groceries, Transport, Shopping, Bills & Utilities, Health, Entertainment, Other.
- Keep "merchant" concise without dates, card numbers, or balance text.

App: $appLabel
Title: $title
Body: $body
JSON:
            """.trimIndent()
        }

        internal fun parseModelJsonResponse(
            rawOutput: String,
            appLabel: String,
            title: String,
            body: String
        ): AiParseOutcome {
            val jsonSlice = extractJsonObject(rawOutput)
                ?: return AiParseOutcome.Failed("Model did not return JSON")

            return try {
                val obj = JSONObject(jsonSlice)
                val isTx = obj.optBoolean("is_transaction", false)
                if (!isTx) {
                    return AiParseOutcome.Parsed(ParsedTransactionCandidate(isTransaction = false))
                }

                val amountRaw = obj.opt("amount")
                val amountDouble = when (amountRaw) {
                    is Number -> amountRaw.toDouble()
                    is String -> HeuristicTransactionParser.normalizeDigits(amountRaw)
                        .replace(",", "")
                        .toDoubleOrNull()
                    else -> null
                } ?: return AiParseOutcome.Failed("Missing numeric amount in JSON")

                val amountMinor = (amountDouble * 100.0).roundToLong()
                if (amountMinor <= 0L) {
                    return AiParseOutcome.Failed("Non-positive amount")
                }

                // Approach D guardrail: confirm the extracted number actually exists in the raw notification
                if (!HeuristicTransactionParser.verifyAmountInText(amountMinor, title, body)) {
                    return AiParseOutcome.Failed("Amount failed text verification guardrail")
                }

                val currency = HeuristicTransactionParser.normalizeCurrency(
                    obj.optString("currency", "EGP")
                )
                val merchant = obj.optString("merchant", "")
                    .trim()
                    .take(60)
                    .ifBlank { appLabel.ifBlank { "Card purchase" } }

                val category = SpendingCategory.fromName(obj.optString("category", "Other"))
                    .let { cat ->
                        if (cat == SpendingCategory.OTHER) {
                            HeuristicTransactionParser.inferCategory(merchant, "$title $body")
                        } else {
                            cat
                        }
                    }

                val rawCard = obj.optString("card_last4", "").trim()
                val cardLast4 = rawCard.takeIf { it.length == 4 && it.all(Char::isDigit) }

                AiParseOutcome.Parsed(
                    ParsedTransactionCandidate(
                        isTransaction = true,
                        amountMinor = amountMinor,
                        currency = currency,
                        merchant = merchant,
                        category = category,
                        cardLast4 = cardLast4
                    )
                )
            } catch (e: Exception) {
                AiParseOutcome.Failed("Invalid JSON: ${e.message}")
            }
        }

        private fun extractJsonObject(raw: String): String? {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start == -1 || end <= start) return null
            return raw.substring(start, end + 1)
        }
    }
}
