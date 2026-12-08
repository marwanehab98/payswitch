package com.wallet.shortcut.ui

import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Cached, thread-safe [DateTimeFormatter]s. Unlike `SimpleDateFormat`, these are immutable, so one
 * instance per (pattern, locale) can be shared by every list row instead of allocating per bind.
 */
internal object UiDateFormats {
    private val cache = ConcurrentHashMap<Pair<String, Locale>, DateTimeFormatter>()

    fun formatter(pattern: String, locale: Locale): DateTimeFormatter =
        cache.getOrPut(pattern to locale) { DateTimeFormatter.ofPattern(pattern, locale) }
}
