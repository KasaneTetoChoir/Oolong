package oolong.client.util

import android.content.Context
import oolong.client.R
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import android.text.format.DateFormat as AndroidDateFormat

/** How long ago something was, in the steps a post's time is told in. */
sealed interface RelativeTime {
    /** Under a minute ago, or a little ahead of this device's clock. */
    data object JustNow : RelativeTime

    data class MinutesAgo(val minutes: Int) : RelativeTime

    data class Today(val time: Long) : RelativeTime

    data class Yesterday(val time: Long) : RelativeTime

    data class ThisYear(val time: Long) : RelativeTime

    /** In an earlier year: the date alone, as the time of day no longer matters. */
    data class Earlier(val time: Long) : RelativeTime
}

object DateTimeUtils {
    /**
     * Which step [time] falls in, seen from [now]: minutes by how long has passed, days and years
     * by the calendar in [zone].
     */
    fun relativeTime(time: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): RelativeTime {
        val elapsed = now - time
        if (elapsed < MINUTE) return RelativeTime.JustNow
        if (elapsed < HOUR) return RelativeTime.MinutesAgo((elapsed / MINUTE).toInt())
        val bounds = dayBoundsFor(now, zone)
        return when {
            time >= bounds.todayStart -> RelativeTime.Today(time)
            time >= bounds.yesterdayStart -> RelativeTime.Yesterday(time)
            time >= bounds.yearStart -> RelativeTime.ThisYear(time)
            else -> RelativeTime.Earlier(time)
        }
    }

    /** [timestamp], in seconds or milliseconds, as how long before [now] it was. */
    @JvmStatic
    @JvmOverloads
    fun getRelativeTimeString(context: Context, timestamp: Long, now: Long = System.currentTimeMillis()): String =
        format(context, relativeTime(fixTimestamp(timestamp), now))

    @JvmStatic
    @JvmOverloads
    fun getRelativeTimeString(context: Context, timestampString: String, now: Long = System.currentTimeMillis()): String =
        format(context, relativeTime(fixTimestamp(timestampString), now))

    /** [timestamp], in seconds or milliseconds, as when a thread last had a reply, seen from [now]. */
    fun getRepliedTimeString(context: Context, timestamp: Long, now: Long = System.currentTimeMillis()): String {
        val relative = relativeTime(fixTimestamp(timestamp), now)
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val time = format(context, relative).let { time ->
            // Words go on in lower case, where a language has it; dates keep their capitals
            when (relative) {
                RelativeTime.JustNow, is RelativeTime.Today, is RelativeTime.Yesterday -> time.replaceFirstChar { it.lowercase(locale) }
                else -> time
            }
        }
        // A number and the word after it keep a space between them
        val format = if (time.last().isDigit()) R.string.replied_time_after_number else R.string.replied_time
        return context.getString(format, time)
    }

    fun format(context: Context, relative: RelativeTime): String {
        val res = context.resources
        val locale = res.configuration.locales[0] ?: Locale.getDefault()
        val is24Hour = AndroidDateFormat.is24HourFormat(context)
        fun pattern(skeleton: String, time: Long): String =
            cachedFormatter(locale, skeleton).format(Date(time))
        fun timeOfDay(time: Long) = pattern(if (is24Hour) "Hm" else "hm", time)
        return when (relative) {
            RelativeTime.JustNow -> res.getString(R.string.relative_date_just_now)
            is RelativeTime.MinutesAgo -> res.getQuantityString(R.plurals.relative_date_minutes, relative.minutes, relative.minutes)
            is RelativeTime.Today -> res.getString(R.string.relative_date_today, timeOfDay(relative.time))
            is RelativeTime.Yesterday -> res.getString(R.string.relative_date_yesterday, timeOfDay(relative.time))
            is RelativeTime.ThisYear -> pattern(if (is24Hour) "MMMdHm" else "MMMdhm", relative.time)
            is RelativeTime.Earlier -> pattern("yMMMd", relative.time)
        }
    }

    @JvmStatic
    fun isToday(timestamp: Long): Boolean {
        val date = DateFormat.getDateInstance().format(timestamp)
        val todayDate = DateFormat.getDateInstance().format(System.currentTimeMillis())
        return date == todayDate
    }

    private fun fixTimestamp(timestamp: Long): Long {
        if (timestamp <= 0L) return timestamp
        var value = timestamp
        while (value < 1_000_000_000_000L) value *= 10L
        return value
    }

    private fun fixTimestamp(timestampString: String): Long {
        val parsed = timestampString.toLongOrNull()
        if (parsed != null && parsed >= 0L && !timestampString.startsWith("0")) {
            return fixTimestamp(parsed)
        }
        val timestampStrBuilder = StringBuilder(timestampString)
        while (timestampStrBuilder.length < 13) {
            timestampStrBuilder.append("0")
        }
        return timestampStrBuilder.toString().toLong()
    }

    private data class DayBounds(
        val zoneId: String,
        val todayStart: Long,
        val tomorrowStart: Long,
        val yesterdayStart: Long,
        val yearStart: Long,
    )

    @Volatile
    private var cachedDayBounds: DayBounds? = null

    private fun dayBoundsFor(now: Long, zone: TimeZone): DayBounds {
        val id = zone.id
        val current = cachedDayBounds
        if (current != null && current.zoneId == id && now in current.todayStart until current.tomorrowStart) {
            return current
        }
        val zoneId = zone.toZoneId()
        val today = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()
        return DayBounds(
            zoneId = id,
            todayStart = today.atStartOfDay(zoneId).toInstant().toEpochMilli(),
            tomorrowStart = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli(),
            yesterdayStart = today.minusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli(),
            yearStart = today.withDayOfYear(1).atStartOfDay(zoneId).toInstant().toEpochMilli(),
        ).also { cachedDayBounds = it }
    }

    private data class FormatKey(val locale: Locale, val skeleton: String, val zoneId: String)

    private val formatters = ThreadLocal.withInitial { HashMap<FormatKey, SimpleDateFormat>() }

    private fun cachedFormatter(locale: Locale, skeleton: String): SimpleDateFormat {
        val zone = TimeZone.getDefault()
        val key = FormatKey(locale, skeleton, zone.id)
        return formatters.get()!!.getOrPut(key) {
            val pat = bestPatterns.getOrPut(locale to skeleton) {
                AndroidDateFormat.getBestDateTimePattern(locale, skeleton)
            }
            SimpleDateFormat(pat, locale).apply { timeZone = zone }
        }
    }

    /** Worked out once for each locale and skeleton: every time shown in a list asks again. */
    private val bestPatterns = ConcurrentHashMap<Pair<Locale, String>, String>()

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
}
