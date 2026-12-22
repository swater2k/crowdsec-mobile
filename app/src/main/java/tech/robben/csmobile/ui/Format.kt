package tech.robben.csmobile.ui

import android.text.format.DateUtils
import tech.robben.csmobile.data.parseLapiTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun relativeTime(iso: String?): String {
    val instant = parseLapiTime(iso) ?: return iso.orEmpty()
    return relativeTime(instant)
}

fun relativeTime(instant: Instant): String =
    DateUtils.getRelativeTimeSpanString(
        instant.toEpochMilli(),
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()

/** [relativeTime] in lower case, for use in a sentence. */
fun relativeTimeInline(iso: String?): String = relativeTime(iso).replaceFirstChar { it.lowercase() }

fun relativeTimeInline(instant: Instant): String = relativeTime(instant).replaceFirstChar { it.lowercase() }

private val absoluteFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)

fun absoluteTime(iso: String?): String {
    val instant = parseLapiTime(iso) ?: return iso.orEmpty()
    return absoluteTime(instant)
}

fun absoluteTime(instant: Instant): String = absoluteFormatter.format(instant.atZone(ZoneId.systemDefault()))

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
