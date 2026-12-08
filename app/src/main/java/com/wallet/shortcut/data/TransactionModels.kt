package com.wallet.shortcut.data

import androidx.annotation.StringRes
import com.wallet.shortcut.R
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Currency
import java.util.Locale

/**
 * [displayName] is the stable English name used in CSV exports and AI prompts; [labelRes] is the
 * localized label shown in the UI.
 */
enum class SpendingCategory(val displayName: String, @param:StringRes val labelRes: Int) {
    FOOD_DINING("Food & Dining", R.string.category_food_dining),
    GROCERIES("Groceries", R.string.category_groceries),
    TRANSPORT("Transport", R.string.category_transport),
    SHOPPING("Shopping", R.string.category_shopping),
    BILLS_UTILITIES("Bills & Utilities", R.string.category_bills_utilities),
    HEALTH("Health", R.string.category_health),
    ENTERTAINMENT("Entertainment", R.string.category_entertainment),
    OTHER("Other", R.string.category_other);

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

/** [label] is the stable English name used in CSV exports; [labelRes] is shown in the UI. */
enum class ParseSource(val label: String, @param:StringRes val labelRes: Int) {
    AI("AI", R.string.source_ai),
    HEURISTIC("Local", R.string.source_local),
    MANUAL("Manual", R.string.source_manual);

    companion object {
        fun fromRaw(raw: String?): ParseSource =
            entries.firstOrNull { it.name == raw } ?: HEURISTIC
    }
}

enum class RawNotificationStatus(@param:StringRes val labelRes: Int) {
    PENDING(R.string.raw_status_pending),
    PARSED_AI(R.string.source_ai),
    PARSED_LOCAL(R.string.source_local),
    IGNORED(R.string.raw_status_ignored),
    FAILED(R.string.raw_status_failed);

    companion object {
        fun fromRaw(raw: String?): RawNotificationStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

/** [summary] is the English text used in diagnostics; [summaryRes] is shown in the UI. */
enum class AiParserStatus(val summary: String, @param:StringRes val summaryRes: Int) {
    CHECKING("Checking Gemini Nano…", R.string.ai_status_checking),
    READY("Gemini Nano ready on device", R.string.ai_status_ready),
    DOWNLOADABLE("Gemini Nano ready to download", R.string.ai_status_downloadable),
    DOWNLOADING("Downloading Gemini Nano…", R.string.ai_status_downloading),
    UNAVAILABLE("Using local parser (Gemini Nano unavailable)", R.string.ai_status_unavailable),
    DISABLED("Paused · Using local parser", R.string.ai_status_disabled)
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

/** Upper bound for a single amount: 1 billion major units, keeping monthly sums far from overflow. */
const val MAX_AMOUNT_MAJOR: Long = 1_000_000_000L

/** [MAX_AMOUNT_MAJOR] in minor units of a 2-decimal currency. */
const val MAX_AMOUNT_MINOR: Long = MAX_AMOUNT_MAJOR * 100

/**
 * ISO 4217 minor-unit digits for [currency]: 3 for KWD/BHD/OMR/JOD/TND/LYD, 0 for JPY/KRW, 2 otherwise.
 * Amounts are stored as integers in these minor units (fils for KWD, cents for USD, piasters for EGP).
 */
fun currencyFractionDigits(currency: String?): Int {
    if (currency.isNullOrBlank()) return 2
    return runCatching { Currency.getInstance(currency.trim().uppercase(Locale.ROOT)).defaultFractionDigits }
        .getOrNull()
        ?.takeIf { it in 0..3 }
        ?: 2
}

/** Converts a plain decimal string ("245.5") to minor units of [currency], or null if invalid. */
fun decimalToMinor(decimal: BigDecimal, currency: String?): Long? = try {
    decimal.movePointRight(currencyFractionDigits(currency)).setScale(0, RoundingMode.HALF_UP).longValueExact()
} catch (_: ArithmeticException) {
    null
}

/** Plain, locale-independent decimal ("1234.500" for KWD, "1234.50" for EGP, "1234" for JPY). */
fun minorToPlainDecimal(amountMinor: Long, currency: String?): String =
    BigDecimal.valueOf(amountMinor, currencyFractionDigits(currency)).toPlainString()

/**
 * Parses a user- or model-supplied decimal amount into minor units of [currency].
 *
 * - Normalizes Arabic-Indic / Persian digits and separators.
 * - Treats a single comma followed by 1–2 digits (and no dot) as a decimal comma ("245,50").
 * - Treats other commas as grouping separators ("1,234.50", "1,234,567").
 * - Rejects NaN, Infinity, non-positive and oversized values instead of throwing.
 */
fun parseAmountToMinor(input: String, currency: String? = null): Long? {
    val normalized = normalizeAmountDigits(input).trim().replace(" ", "")
    if (normalized.isEmpty()) return null
    val canonical = if (
        normalized.count { it == ',' } == 1 &&
        !normalized.contains('.') &&
        normalized.substringAfter(',').length in 1..2
    ) {
        normalized.replace(',', '.')
    } else {
        normalized.replace(",", "")
    }
    if (canonical.any { !(it.isDigit() || it == '.' || it == '-' || it == '+' || it == 'e' || it == 'E') }) {
        return null
    }
    val decimal = canonical.toBigDecimalOrNull() ?: return null
    if (decimal.signum() <= 0 || decimal > BigDecimal.valueOf(MAX_AMOUNT_MAJOR)) return null
    val minor = decimalToMinor(decimal, currency) ?: return null
    return minor.takeIf { it > 0L }
}

private fun normalizeAmountDigits(input: String): String {
    val sb = StringBuilder(input.length)
    for (ch in input) {
        when (ch) {
            in '٠'..'٩' -> sb.append('0' + (ch - '٠'))
            in '۰'..'۹' -> sb.append('0' + (ch - '۰'))
            '٫' -> sb.append('.')
            '٬' -> sb.append(',')
            else -> sb.append(ch)
        }
    }
    return sb.toString()
}

fun formatMinorAmount(amountMinor: Long, currency: String): String {
    val digits = currencyFractionDigits(currency)
    val absValue = BigDecimal.valueOf(amountMinor, digits).abs()
    val formattedNumber = String.format(Locale.US, "%,.${digits}f", absValue)
    val sign = if (amountMinor < 0) "-" else ""
    return "$sign$currency $formattedNumber"
}
