package com.wallet.shortcut.parser

import com.wallet.shortcut.data.ParsedTransactionCandidate
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.decimalToMinor
import java.util.Locale
import kotlin.math.abs

object HeuristicTransactionParser {

    private const val DEFAULT_CURRENCY = "EGP"
    private const val ISO_CODE_LENGTH = 3
    private const val MAX_MERCHANT_CHARS = 60

    /** Exact symbols and abbreviations; ISO codes themselves are accepted as-is. */
    private val CURRENCY_SYMBOLS = mapOf(
        "LE" to "EGP",
        "L.E" to "EGP",
        "L.E." to "EGP",
        "$" to "USD",
        "€" to "EUR",
        "£" to "GBP"
    )

    /** Arabic names and shorthands, matched with dots removed, in priority order. */
    private val ARABIC_CURRENCY_MARKERS = listOf(
        "جم" to "EGP",
        "جنيه" to "EGP",
        "رس" to "SAR",
        "دإ" to "AED",
        "دك" to "KWD"
    )

    private val OTP_ONLY_REGEX = Regex(
        """(?i)\b(otp|one[- ]time\s+(?:passcode|password|code)|verification\s+code|""" +
            """security\s+code|auth(?:entication)?\s+code)\b|كود\s+التحقق|رمز\s+التحقق|""" +
            """كلمة\s+المرور\s+لمرة\s+واحدة|الرقم\s+السري\s+المتغير"""
    )

    /**
     * An OTP keyword that is followed (via "is", ":", "=", "هو") or preceded ("123456 is your OTP")
     * by an actual 4–8 digit code. This identifies 3-D Secure / verification messages even when they
     * quote a purchase amount, without rejecting purchase alerts that merely say "never share your OTP".
     */
    private val OTP_CODE_REGEX = Regex(
        """(?i)(?:\b(?:otp|one[- ]time\s+(?:passcode|password|code)|verification\s+code|""" +
            """security\s+code|auth(?:entication)?\s+code|passcode)\b.{0,60}?(?:\bis\b|""" +
            """:|=)\s*\d{4,8}(?![\d.,])|(?<![\d.,])\d{4,8}\s+is\s+(?:your\s+)?(?:otp|""" +
            """one[- ]time|verification|security|auth)|(?:كود|رمز)\s+(?:التحقق|التفعيل|""" +
            """المرور).{0,40}?(?:هو|:)\s*\d{4,8}(?![\d.,]))"""
    )

    /** A balance keyword immediately before an amount ("Avail. bal: EGP 900", "الرصيد المتاح 900"). */
    private val BALANCE_PREFIX_REGEX = Regex(
        """(?i)(?:\bbal(?:ance)?\.?|\bavail(?:able)?\.?(?:\s+bal(?:ance)?\.?)?|الرصيد(?:\s+المتاح)?|المتاح)\s*(?:is|:|-|=|هو)?\s*$"""
    )

    /**
     * Short or ambiguous category keywords ("we", "lab", "mobil", "2b", …). They only count when they
     * appear as a whole word in the merchant name, never as substrings or inside the free-text body
     * ("mobile wallet", "we charged", "B.Laban", hex reference numbers).
     */
    private val WHOLE_WORD_KEYWORDS = setOf("mobil", "we", "lab", "2b", "bim", "tbs", "kfc", "vox", "e&", "h&m")

    private val NON_PURCHASE_REGEX = Regex(
        """(?i)\b(declined|failed|unsuccessful|rejected|insufficient\s+(?:funds|balance)|""" +
            """invalid\s+pin|wrong\s+pin|promo(?:tion)?|special\s+offer|discount\s+code|""" +
            """win\s+up\s+to|cashback\s+offer|logged\s+in|new\s+login|password\s+changed)\b|""" +
            """مرفوض|فشلت|رصيد\s+غير\s+كاف|عرض\s+خاص|خصم\s+يصل|تم\s+تسجيل\s+الدخول"""
    )

    private val PURCHASE_CUE_REGEX = Regex(
        """(?i)\b(spent|paid|purchase|purchased|charged|debited|payment|transaction|""" +
            """approved|pos|tap\s*(?:&|to)?\s*pay|contactless|withdrawn|transfer\s+to)\b|""" +
            """تم\s+خصم|عملية\s+شراء|تم\s+الدفع|تم\s+سحب|مدفوعات|مشتريات|بمبلغ|بقيمة"""
    )

    // Matches currency before amount: "EGP 145.50", "LE 250", "$12.99", "ج.م 150"
    private val CURRENCY_BEFORE_AMOUNT = Regex(
        """(?i)(?:^|[\s:(])(EGP|L\.?E\.?|USD|EUR|GBP|SAR|AED|KWD|BHD|OMR|JOD|QAR|""" +
            """\$|€|£|د\.?\s*ك\.?|ج\.?\s*م\.?|جنيه(?:\s+مصري)?|ر\.?\s*س\.?|د\.?\s*إ\.?)\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,3})?|""" +
            """[0-9]+(?:\.[0-9]{1,3})?)"""
    )

    // Matches amount before currency: "145.50 EGP", "250 LE", "145.50 ج.م", "200 جنيه مصري"
    private val AMOUNT_BEFORE_CURRENCY = Regex(
        """(?i)([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,3})?|[0-9]+(?:\.[0-9]{1,3})?)\s*(EGP|""" +
            """L\.?E\.?|USD|EUR|GBP|SAR|AED|KWD|BHD|OMR|JOD|QAR|\$|€|£|د\.?\s*ك\.?|ج\.?\s*م\.?|""" +
            """جنيه(?:ا|اً)?(?:\s+مصري)?|ر\.?\s*س\.?|د\.?\s*إ\.?)(?:$|[\s.,،؛)!])"""
    )

    private val ANY_NUMBER_REGEX = Regex(
        """([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,3})?|[0-9]+(?:\.[0-9]{1,3})?)"""
    )

    private val CARD_LAST4_REGEX = Regex(
        """(?i)(?:ending\s+in|card(?:\s+no\.?|\s+number)?|\*{2,4}|x{2,4}|#|بطاقة(?:\s+رقم)?|تنتهي\s+بـ?)\s*[-:]?\s*(\d{4})\b"""
    )

    private val MERCHANT_PATTERNS = listOf(
        Regex(
            """(?i)\b(?:payment\s+made\s+to|paid\s+to|transfer(?:red)?\s+to|sent\s+to|""" +
                """at|from|merchant:?)\s+([^\n\r,.،؛]+?)(?=\s+(?:on\s+\d|using\s+|with\s+card|""" +
                """card\s+|avail|available|bal(?:ance)?|ending\s+in|\*{2,}|ref\b)|[.,،؛\n\r]|""" +
                """$)"""
        ),
        Regex(
            """(?:لدى|في|من\s+تاجر|بمتجر|إلى)\s+([^\n\r,.،؛]+?)(?=\s+(?:بتاريخ|ببطاقة|""" +
                """بالبطاقة|الرصيد|المتاح|في\s+\d|\*{2,})|[.,،؛\n\r]|$)"""
        )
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
        if (combined.none { it.isDigit() }) return false
        if (!OTP_ONLY_REGEX.containsMatchIn(combined)) return true

        // Mentions an OTP: keep it only if it quotes no code and still looks like a purchase.
        val hasCurrency = CURRENCY_BEFORE_AMOUNT.containsMatchIn(combined) ||
            AMOUNT_BEFORE_CURRENCY.containsMatchIn(combined)
        val hasPurchaseCue = PURCHASE_CUE_REGEX.containsMatchIn(combined)
        return !OTP_CODE_REGEX.containsMatchIn(combined) && (hasCurrency || hasPurchaseCue)
    }

    /**
     * Anti-hallucination guardrail: verifies an AI-extracted amount actually appears as a number
     * in the normalized notification text (within 1 minor unit for rounding).
     */
    fun verifyAmountInText(amountMinor: Long, currency: String, title: String, body: String): Boolean = amountMinor > 0L &&
        ANY_NUMBER_REGEX.findAll(normalizeDigits("$title $body")).any { match ->
            val candidateMinor = match.groupValues[1].replace(",", "").toBigDecimalOrNull()
                ?.let { decimalToMinor(it, currency) }
            candidateMinor != null && abs(candidateMinor - amountMinor) <= 1L
        }

    fun normalizeCurrency(raw: String?): String {
        val cleaned = raw?.trim()?.uppercase(Locale.ROOT)?.replace(" ", "").orEmpty()
        // Arabic shorthands may be written with or without dots/spaces: "ر.س", "ر س", "رس".
        val compactArabic = cleaned.replace(".", "")
        return CURRENCY_SYMBOLS[cleaned]
            ?: ARABIC_CURRENCY_MARKERS.firstOrNull { (marker, _) -> marker in compactArabic }?.second
            ?: cleaned.takeIf { it.length == ISO_CODE_LENGTH && it.all { c -> c in 'A'..'Z' } }
            ?: DEFAULT_CURRENCY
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

        if (OTP_ONLY_REGEX.containsMatchIn(combined) &&
            (amountAndCurrency == null || OTP_CODE_REGEX.containsMatchIn(combined))
        ) {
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
        val merchantText = merchant.lowercase(Locale.ROOT)
        fun containsAny(vararg needles: String) = containsKeyword(text, merchantText, needles)
        return when {
            containsAny(
                "carrefour", "seoudi", "metro market", "spinneys", "gourmet", "kazyon",
                "hyper one", "hyperone", "fathalla", "bim", "oscar", "supermarket",
                "breadfast", "grocery", "سوبر ماركت", "كارفور", "سعودي", "كازيون", "هايبر"
            ) -> SpendingCategory.GROCERIES

            containsAny(
                "starbucks", "costa", "cilantro", "tbs", "dunkin", "mcdonald", "kfc",
                "burger king", "pizza", "talabat", "elmenus", "bazooka", "buffalo",
                "restaurant", "cafe", "coffee", "bakery", "مطعم", "كافيه", "طلبات", "ستاربكس"
            ) -> SpendingCategory.FOOD_DINING

            containsAny(
                "uber", "careem", "indrive", "didi", "swvl", "chillout", "wataniya", "watania",
                "wat ind", "totalenergies", "mobil", "emarat misr", "shell", "taqa", "fuel", "petrol",
                "parking", "metro", "transit", "اوبر", "كريم", "بنزين", "وطنية"
            ) -> SpendingCategory.TRANSPORT

            containsAny(
                "seif", "el ezaby", "elezaby", "19011", "roshdy", "pharmacy", "hospital",
                "clinic", "medical", "lab", "almokhtabar", "al borg", "صيدلية", "العزبي", "سيف", "مستشفى"
            ) -> SpendingCategory.HEALTH

            containsAny(
                "vodafone", "orange", "etisalat", "e&", "telecom", "we", "fawry",
                "electricity", "water", "gas bill", "internet", "فودافون", "اورنج", "اتصالات", "فوري", "فاتورة"
            ) -> SpendingCategory.BILLS_UTILITIES

            containsAny(
                "netflix", "spotify", "anghami", "shahid", "watch it", "vox", "cinema",
                "playstation", "steam", "xbox", "youtube", "سينما", "نتفلكس", "شاهد"
            ) -> SpendingCategory.ENTERTAINMENT

            containsAny(
                "amazon", "noon", "jumia", "zara", "h&m", "ikea", "lc waikiki", "defacto",
                "adidas", "nike", "pull&bear", "bershka", "b.tech", "2b", "tradeline",
                "mall", "store", "امازون", "نون", "ايكيا"
            ) -> SpendingCategory.SHOPPING

            else -> SpendingCategory.OTHER
        }
    }

    private fun extractAmountAndCurrency(text: String): Pair<Long, String>? {
        // (position, amount, currency) for every amount/currency pair, in reading order
        val candidates = (
            CURRENCY_BEFORE_AMOUNT.findAll(text).map {
                Triple(it.groups[1]?.range?.first ?: it.range.first, it.groupValues[2], it.groupValues[1])
            } + AMOUNT_BEFORE_CURRENCY.findAll(text).map {
                Triple(it.groups[1]?.range?.first ?: it.range.first, it.groupValues[1], it.groupValues[2])
            }
            ).sortedBy { it.first }.toList()
        if (candidates.isEmpty()) return null

        // Skip amounts labelled as a balance ("Avail bal EGP 900") so the purchase amount wins.
        val purchase = candidates.firstOrNull { (start, _, _) ->
            !BALANCE_PREFIX_REGEX.containsMatchIn(text.substring(maxOf(0, start - 30), start))
        } ?: return null
        val chosen = purchase.second to purchase.third

        val currency = normalizeCurrency(chosen.second)
        val numeric = chosen.first.replace(",", "").toBigDecimalOrNull() ?: return null
        val minor = decimalToMinor(numeric, currency) ?: return null
        if (minor <= 0L) return null
        return minor to currency
    }

    private fun extractMerchant(title: String, body: String, appLabel: String): String =
        // Each pattern is tried on the body first, then the title.
        MERCHANT_PATTERNS.asSequence()
            .flatMap { pattern -> sequenceOf(body, title).map { pattern.find(it)?.groupValues?.getOrNull(1) } }
            .map { it?.let(::cleanMerchantName) }
            .firstOrNull { !it.isNullOrBlank() }
            // Google Wallet & some bank apps put the merchant directly in the notification title
            ?: cleanMerchantName(title).takeIf { isPlausibleMerchantTitle(it, appLabel) }.orEmpty()

    private fun isPlausibleMerchantTitle(cleanedTitle: String, appLabel: String): Boolean {
        val isGeneric = cleanedTitle.equals(appLabel, ignoreCase = true) ||
            GENERIC_TITLES.any { cleanedTitle.equals(it, ignoreCase = true) }
        return cleanedTitle.isNotBlank() && !isGeneric && cleanedTitle.none { it.isDigit() }
    }

    private fun cleanMerchantName(raw: String): String = raw
        .trim()
        .trim('"', '\'', '-', ':', '.', '،', '؛', '(', ')')
        .replace(Regex("""\s{2,}"""), " ")
        .take(MAX_MERCHANT_CHARS)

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

    private val wholeWordPatterns = WHOLE_WORD_KEYWORDS.associateWith { keyword ->
        Regex("""(?<![\p{L}\p{N}])${Regex.escape(keyword)}(?![\p{L}\p{N}])""")
    }

    private fun containsKeyword(text: String, merchantText: String, needles: Array<out String>): Boolean = needles.any { needle ->
        val pattern = wholeWordPatterns[needle]
        pattern?.containsMatchIn(merchantText) ?: text.contains(needle)
    }

    private val GENERIC_TITLES = setOf(
        "purchase", "payment", "transaction", "card purchase", "tap & pay", "tap to pay",
        "debit alert", "transaction alert", "payment successful", "purchase approved",
        "عملية شراء", "إشعار عملية", "اشعار عملية", "تم الدفع", "تم الخصم"
    )
}
