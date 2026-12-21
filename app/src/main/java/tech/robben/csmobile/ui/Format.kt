package tech.robben.csmobile.ui

import android.text.format.DateUtils
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun parseInstant(iso: String?): Instant? {
    if (iso.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()
        ?: runCatching { Instant.parse(iso) }.getOrNull()
}

/** "5 minutes ago", "in 3 hours" … */
fun relativeTime(iso: String?): String {
    val instant = parseInstant(iso) ?: return iso.orEmpty()
    return DateUtils.getRelativeTimeSpanString(
        instant.toEpochMilli(),
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()
}

/** [relativeTime] for use inside a sentence: "läuft ab in 3 Stunden", "(vor 7 Minuten)". */
fun relativeTimeInline(iso: String?): String = relativeTime(iso).replaceFirstChar { it.lowercase() }

private val absoluteFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)

fun absoluteTime(iso: String?): String {
    val instant = parseInstant(iso) ?: return iso.orEmpty()
    return absoluteFormatter.format(instant.atZone(ZoneId.systemDefault()))
}

/** "DE" -> 🇩🇪 */
fun countryFlag(code: String?): String {
    if (code == null || code.length != 2 || !code.all { it.isLetter() }) return ""
    val upper = code.uppercase()
    val first = Character.codePointAt(upper, 0) - 'A'.code + 0x1F1E6
    val second = Character.codePointAt(upper, 1) - 'A'.code + 0x1F1E6
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

/** "crowdsecurity/http-probing" -> "http-probing" */
fun shortScenario(scenario: String?): String = scenario?.substringAfterLast('/') ?: "unknown"
