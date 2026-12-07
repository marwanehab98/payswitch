package com.wallet.shortcut.data

import java.util.Locale
import kotlin.math.abs

enum class SpendingCategory(val displayName: String) {
    FOOD_DINING("Food & Dining"),
    GROCERIES("Groceries"),
    TRANSPORT("Transport"),
    SHOPPING("Shopping"),
    BILLS_UTILITIES("Bills & Utilities"),
    HEALTH("Health"),
    ENTERTAINMENT("Entertainment"),
    OTHER("Other");

    companion object {
        fun fromName(raw: String?): SpendingCategory {
            if (raw.isNullOrBlank()) return OTHER
            val normalized = raw.trim().lowercase(Locale.ROOT)
            entries.firstOrNull {
                it.name.lowercase(Locale.ROOT) == normalized ||
                    it.displayName.lowercase(Locale.ROOT) == normalized
            }?.let { return it }

            return when {
                normalized.contains("food") || normalized.contains("dining") ||
                    normalized.contains("coffee") || normalized.contains("restaurant") ||
                    normalized.contains("cafe") -> FOOD_DINING

                normalized.contains("grocer") || normalized.contains("supermarket") ||
                    normalized.contains("market") -> GROCERIES

                normalized.contains("transport") || normalized.contains("uber") ||
                    normalized.contains("fuel") || normalized.contains("gas") ||
                    normalized.contains("transit") -> TRANSPORT

                normalized.contains("shop") || normalized.contains("retail") ||
                    normalized.contains("cloth") || normalized.contains("electronics") -> SHOPPING

                normalized.contains("bill") || normalized.contains("util") ||
                    normalized.contains("telecom") || normalized.contains("internet") -> BILLS_UTILITIES

                normalized.contains("health") || normalized.contains("pharm") ||
                    normalized.contains("medical") || normalized.contains("clinic") -> HEALTH

                normalized.contains("entertain") || normalized.contains("cinema") ||
                    normalized.contains("movie") || normalized.contains("subscr") -> ENTERTAINMENT

                else -> OTHER
            }
        }
    }
}

enum class ParseSource(val label: String) {
    AI("AI"),
    HEURISTIC("Local"),
    MANUAL("Manual");

    companion object {
        fun fromRaw(raw: String?): ParseSource =
            entries.firstOrNull { it.name == raw } ?: HEURISTIC
    }
}

enum class RawNotificationStatus(val label: String) {
    PENDING("Pending"),
    PARSED_AI("AI"),
    PARSED_LOCAL("Local"),
    IGNORED("Ignored"),
    FAILED("Failed");

    companion object {
        fun fromRaw(raw: String?): RawNotificationStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class AiParserStatus(val summary: String) {
    CHECKING("Checking Gemini Nano…"),
    READY("Gemini Nano ready on device"),
    DOWNLOADABLE("Gemini Nano ready to download"),
    DOWNLOADING("Downloading Gemini Nano…"),
    UNAVAILABLE("Using local parser (Gemini Nano unavailable)"),
    DISABLED("Paused · Using local parser")
}

data class TransactionRecord(
    val id: Long = 0L,
    val dedupKey: String,
    val sourcePackage: String,
    val walletLabel: String,
    val amountMinor: Long,
    val currency: String,
    val merchant: String,
    val category: SpendingCategory,
    val cardLast4: String? = null,
    val transactionTimeMs: Long,
    val parseSource: ParseSource,
    val rawTitle: String? = null,
    val rawBody: String? = null,
    val note: String? = null,
    val createdAtMs: Long = transactionTimeMs
) {
    fun formattedAmount(): String = formatMinorAmount(amountMinor, currency)
}

data class RawNotificationRecord(
    val id: Long = 0L,
    val dedupKey: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val body: String,
    val postedAtMs: Long,
    val status: RawNotificationStatus = RawNotificationStatus.PENDING,
    val lastError: String? = null
)

data class TrackableAppOption(
    val packageName: String,
    val label: String,
    val isDetectedWallet: Boolean,
    val isTracked: Boolean
)

data class ParsedTransactionCandidate(
    val isTransaction: Boolean,
    val amountMinor: Long? = null,
    val currency: String = "EGP",
    val merchant: String = "",
    val category: SpendingCategory = SpendingCategory.OTHER,
    val cardLast4: String? = null
)

fun formatMinorAmount(amountMinor: Long, currency: String): String {
    val negative = amountMinor < 0
    val absMinor = abs(amountMinor)
    val major = absMinor / 100
    val minor = absMinor % 100
    val formattedNumber = String.format(Locale.US, "%,d.%02d", major, minor)
    val sign = if (negative) "-" else ""
    return "$sign$currency $formattedNumber"
}
