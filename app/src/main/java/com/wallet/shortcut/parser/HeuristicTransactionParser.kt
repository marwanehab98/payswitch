package com.wallet.shortcut.parser

import com.wallet.shortcut.data.ParsedTransactionCandidate
import com.wallet.shortcut.data.SpendingCategory
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

object HeuristicTransactionParser {

    private val OTP_ONLY_REGEX = Regex(
        """(?i)\b(otp|one[- ]time\s+(?:passcode|password|code)|verification\s+code|security\s+code|auth(?:entication)?\s+code)\b|كود\s+التحقق|رمز\s+التحقق|كلمة\s+المرور\s+لمرة\s+واحدة|الرقم\s+السري\s+المتغير"""
    )

    private val NON_PURCHASE_REGEX = Regex(
        """(?i)\b(declined|failed|unsuccessful|rejected|insufficient\s+(?:funds|balance)|invalid\s+pin|wrong\s+pin|promo(?:tion)?|special\s+offer|discount\s+code|win\s+up\s+to|cashback\s+offer|logged\s+in|new\s+login|password\s+changed)\b|مرفوض|فشلت|رصيد\s+غير\s+كاف|عرض\s+خاص|خصم\s+يصل|تم\s+تسجيل\s+الدخول"""
    )

    private val PURCHASE_CUE_REGEX = Regex(
        """(?i)\b(spent|paid|purchase|purchased|charged|debited|payment|transaction|approved|pos|tap\s*(?:&|to)?\s*pay|contactless|withdrawn|transfer\s+to)\b|تم\s+خصم|عملية\s+شراء|تم\s+الدفع|تم\s+سحب|مدفوعات|مشتريات|بمبلغ|بقيمة"""
    )

    // Matches currency before amount: "EGP 145.50", "LE 250", "$12.99", "ج.م 150"
    private val CURRENCY_BEFORE_AMOUNT = Regex(
        """(?i)(?:^|[\s:(])(EGP|L\.?E\.?|USD|EUR|GBP|SAR|AED|KWD|QAR|\$|€|£|ج\.?\s*م\.?|جنيه(?:\s+مصري)?|ر\.?\s*س\.?|د\.?\s*إ\.?)\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    // Matches amount before currency: "145.50 EGP", "250 LE", "145.50 ج.م", "200 جنيه مصري"
    private val AMOUNT_BEFORE_CURRENCY = Regex(
        """(?i)([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)\s*(EGP|L\.?E\.?|USD|EUR|GBP|SAR|AED|KWD|QAR|\$|€|£|ج\.?\s*م\.?|جنيه(?:ا|اً)?(?:\s+مصري)?|ر\.?\s*س\.?|د\.?\s*إ\.?)(?:$|[\s.,،؛)!])"""
    )

    private val ANY_NUMBER_REGEX = Regex(
        """([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    private val CARD_LAST4_REGEX = Regex(
        """(?i)(?:ending\s+in|card(?:\s+no\.?|\s+number)?|\*{2,4}|x{2,4}|#|بطاقة(?:\s+رقم)?|تنتهي\s+بـ?)\s*[-:]?\s*(\d{4})\b"""
    )

    private val MERCHANT_PATTERNS = listOf(
        Regex("""(?i)\b(?:payment\s+made\s+to|paid\s+to|transfer(?:red)?\s+to|sent\s+to|at|from|merchant:?)\s+([^\n\r,.،؛]+?)(?=\s+(?:on\s+\d|using\s+|with\s+card|card\s+|avail|available|bal(?:ance)?|ending\s+in|\*{2,}|ref\b)|[.,،؛\n\r]|$)"""),
        Regex("""(?:لدى|في|من\s+تاجر|بمتجر|إلى)\s+([^\n\r,.،؛]+?)(?=\s+(?:بتاريخ|ببطاقة|بالبطاقة|الرصيد|المتاح|في\s+\d|\*{2,})|[.,،؛\n\r]|$)""")
    )

    fun normalizeDigits(input: String): String {
        if (input.isEmpty()) return input
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                '٫' -> sb.append('.')
                '٬' -> sb.append(',')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Ultra-fast background pre-filter to avoid queueing non-financial noise or pure OTP messages.
     */
    fun shouldQueueNotification(title: String, body: String): Boolean {
        val combined = normalizeDigits("$title $body").trim()
        if (combined.isBlank()) return false
        if (!combined.any { it.isDigit() }) return false

        val hasCurrency = CURRENCY_BEFORE_AMOUNT.containsMatchIn(combined) ||
            AMOUNT_BEFORE_CURRENCY.containsMatchIn(combined)
        val hasPurchaseCue = PURCHASE_CUE_REGEX.containsMatchIn(combined)

        if (OTP_ONLY_REGEX.containsMatchIn(combined) && !hasCurrency && !hasPurchaseCue) {
            return false
        }
        return true
    }

    /**
     * Anti-hallucination guardrail: verifies an AI-extracted amount actually appears as a number
     * in the normalized notification text (within 1 minor unit for rounding).
     */
    fun verifyAmountInText(amountMinor: Long, title: String, body: String): Boolean {
        if (amountMinor <= 0L) return false
        val normalized = normalizeDigits("$title $body")
        for (match in ANY_NUMBER_REGEX.findAll(normalized)) {
            val cleaned = match.groupValues[1].replace(",", "")
            val parsed = cleaned.toDoubleOrNull() ?: continue
            val candidateMinor = (parsed * 100.0).roundToLong()
            if (abs(candidateMinor - amountMinor) <= 1L) {
                return true
            }
        }
        return false
    }

    fun normalizeCurrency(raw: String?): String {
        if (raw.isNullOrBlank()) return "EGP"
        val cleaned = raw.trim().uppercase(Locale.ROOT).replace(" ", "")
        return when {
            cleaned == "EGP" || cleaned == "LE" || cleaned == "L.E" || cleaned == "L.E." ||
                raw.contains("ج.م") || raw.contains("جم") || raw.contains("جنيه") -> "EGP"

            cleaned == "USD" || cleaned == "$" -> "USD"
            cleaned == "EUR" || cleaned == "€" -> "EUR"
            cleaned == "GBP" || cleaned == "£" -> "GBP"
            cleaned == "SAR" || raw.contains("ر.س") -> "SAR"
            cleaned == "AED" || raw.contains("د.إ") -> "AED"
            cleaned.length == 3 && cleaned.all { it in 'A'..'Z' } -> cleaned
            else -> "EGP"
        }
    }

    fun parse(appLabel: String, title: String, body: String): ParsedTransactionCandidate {
        val normTitle = normalizeDigits(title).trim()
        val normBody = normalizeDigits(body).trim()
        val combined = "$normTitle\n$normBody".trim()

        if (combined.isBlank()) {
            return ParsedTransactionCandidate(isTransaction = false)
        }

        if (NON_PURCHASE_REGEX.containsMatchIn(combined)) {
            return ParsedTransactionCandidate(isTransaction = false)
        }

        val amountAndCurrency = extractAmountAndCurrency(combined)
        val hasPurchaseCue = PURCHASE_CUE_REGEX.containsMatchIn(combined)

        if (OTP_ONLY_REGEX.containsMatchIn(combined) && amountAndCurrency == null) {
            return ParsedTransactionCandidate(isTransaction = false)
        }

        val (amountMinor, currency) = amountAndCurrency ?: return ParsedTransactionCandidate(
            isTransaction = false
        )

        // Require either a purchase cue or a merchant preposition or a clear payment notification title
        val extractedMerchant = extractMerchant(normTitle, normBody, appLabel)
        val hasMerchantCue = extractedMerchant.isNotBlank() &&
            !extractedMerchant.equals(appLabel, ignoreCase = true)

        if (!hasPurchaseCue && !hasMerchantCue && !looksLikeWalletTitle(normTitle)) {
            return ParsedTransactionCandidate(isTransaction = false)
        }

        val merchant = extractedMerchant.ifBlank { appLabel.ifBlank { "Card purchase" } }
        val cardLast4 = CARD_LAST4_REGEX.find(combined)?.groupValues?.getOrNull(1)
        val category = inferCategory(merchant, combined)

        return ParsedTransactionCandidate(
            isTransaction = true,
            amountMinor = amountMinor,
            currency = currency,
            merchant = merchant,
            category = category,
            cardLast4 = cardLast4
        )
    }

    fun inferCategory(merchant: String, fullText: String = ""): SpendingCategory {
        val text = "$merchant $fullText".lowercase(Locale.ROOT)
        return when {
            containsAny(
                text,
                "carrefour", "seoudi", "metro market", "spinneys", "gourmet", "kazyon",
                "hyper one", "hyperone", "fathalla", "bim", "oscar", "supermarket",
                "breadfast", "grocery", "سوبر ماركت", "كارفور", "سعودي", "كازيون", "هايبر"
            ) -> SpendingCategory.GROCERIES

            containsAny(
                text,
                "starbucks", "costa", "cilantro", "tbs", "dunkin", "mcdonald", "kfc",
                "burger king", "pizza", "talabat", "elmenus", "bazooka", "buffalo",
                "restaurant", "cafe", "coffee", "bakery", "مطعم", "كافيه", "طلبات", "ستاربكس"
            ) -> SpendingCategory.FOOD_DINING

            containsAny(
                text,
                "uber", "careem", "indrive", "didi", "swvl", "chillout", "wataniya", "watania",
                "wat ind", "totalenergies", "mobil", "emarat misr", "shell", "taqa", "fuel", "petrol",
                "parking", "metro", "transit", "اوبر", "كريم", "بنزين", "وطنية"
            ) -> SpendingCategory.TRANSPORT

            containsAny(
                text,
                "seif", "el ezaby", "elezaby", "19011", "roshdy", "pharmacy", "hospital",
                "clinic", "medical", "lab", "almokhtabar", "al borg", "صيدلية", "العزبي", "سيف", "مستشفى"
            ) -> SpendingCategory.HEALTH

            containsAny(
                text,
                "vodafone", "orange", "etisalat", "e&", "telecom", "we ", "fawry",
                "electricity", "water", "gas bill", "internet", "فودافون", "اورنج", "اتصالات", "فوري", "فاتورة"
            ) -> SpendingCategory.BILLS_UTILITIES

            containsAny(
                text,
                "netflix", "spotify", "anghami", "shahid", "watch it", "vox", "cinema",
                "playstation", "steam", "xbox", "youtube", "سينما", "نتفلكس", "شاهد"
            ) -> SpendingCategory.ENTERTAINMENT

            containsAny(
                text,
                "amazon", "noon", "jumia", "zara", "h&m", "ikea", "lc waikiki", "defacto",
                "adidas", "nike", "pull&bear", "bershka", "b.tech", "2b", "tradeline",
                "mall", "store", "امازون", "نون", "ايكيا"
            ) -> SpendingCategory.SHOPPING

            else -> SpendingCategory.OTHER
        }
    }

    private fun extractAmountAndCurrency(text: String): Pair<Long, String>? {
        val beforeMatch = CURRENCY_BEFORE_AMOUNT.find(text)
        val afterMatch = AMOUNT_BEFORE_CURRENCY.find(text)

        val chosen = when {
            beforeMatch != null && afterMatch != null -> {
                if (beforeMatch.range.first <= afterMatch.range.first) {
                    beforeMatch.groupValues[2] to beforeMatch.groupValues[1]
                } else {
                    afterMatch.groupValues[1] to afterMatch.groupValues[2]
                }
            }
            beforeMatch != null -> beforeMatch.groupValues[2] to beforeMatch.groupValues[1]
            afterMatch != null -> afterMatch.groupValues[1] to afterMatch.groupValues[2]
            else -> null
        } ?: return null

        val numeric = chosen.first.replace(",", "").toDoubleOrNull() ?: return null
        val minor = (numeric * 100.0).roundToLong()
        if (minor <= 0L) return null
        return minor to normalizeCurrency(chosen.second)
    }

    private fun extractMerchant(title: String, body: String, appLabel: String): String {
        for (pattern in MERCHANT_PATTERNS) {
            val bodyMatch = pattern.find(body)?.groupValues?.getOrNull(1)?.let(::cleanMerchantName)
            if (!bodyMatch.isNullOrBlank()) return bodyMatch
            val titleMatch = pattern.find(title)?.groupValues?.getOrNull(1)?.let(::cleanMerchantName)
            if (!titleMatch.isNullOrBlank()) return titleMatch
        }

        // Google Wallet & some bank apps put the merchant directly in the notification title
        val cleanedTitle = cleanMerchantName(title)
        if (
            cleanedTitle.isNotBlank() &&
            !cleanedTitle.equals(appLabel, ignoreCase = true) &&
            !cleanedTitle.any { it.isDigit() } &&
            !GENERIC_TITLES.any { cleanedTitle.equals(it, ignoreCase = true) }
        ) {
            return cleanedTitle
        }

        return ""
    }

    private fun cleanMerchantName(raw: String): String {
        return raw
            .trim()
            .trim('"', '\'', '-', ':', '.', '،', '؛', '(', ')')
            .replace(Regex("""\s{2,}"""), " ")
            .take(60)
    }

    private fun looksLikeWalletTitle(title: String): Boolean {
        val lower = title.lowercase(Locale.ROOT)
        return lower.contains("purchase") ||
            lower.contains("payment") ||
            lower.contains("paid") ||
            lower.contains("transaction") ||
            lower.contains("شراء") ||
            lower.contains("خصم") ||
            lower.contains("دفع")
    }

    private fun containsAny(haystack: String, vararg needles: String): Boolean {
        return needles.any { haystack.contains(it) }
    }

    private val GENERIC_TITLES = setOf(
        "purchase", "payment", "transaction", "card purchase", "tap & pay", "tap to pay",
        "debit alert", "transaction alert", "payment successful", "purchase approved",
        "عملية شراء", "إشعار عملية", "اشعار عملية", "تم الدفع", "تم الخصم"
    )
}
