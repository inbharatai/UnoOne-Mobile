package com.unoone.agent.life

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Everyday questions answered directly, ahead of the brain and the web search (2026-11-29):
 * the weather and what is on the calendar. One sentence in, one answer out, by voice or text.
 * A sentence that is neither returns null and the rest of UnoOne behaves exactly as before.
 */
class QuickAnswers(context: Context, private val offlineOnly: () -> Boolean,
    /** A contact's number for a spoken name, or null when no single contact matches. */
    private val numberFor: (String) -> String? = { null }) {
    private val context = context.applicationContext
    private val prefs by lazy { this.context.getSharedPreferences("unoone_quick_answers", Context.MODE_PRIVATE) }

    /** [text] is what is written to the thread; [spoken] is what is said aloud. */
    data class Answer(val text: String, val spoken: String, val tool: String, val ok: Boolean)

    suspend fun handle(said: String): Answer? {
        val today = LocalDate.now()
        handleClause(said, today)?.let { return it }
        // 2026-12-19 owner cure (compound asks): "search the web and tell me the weather" is a
        // weather ask with extra words — the specific fixed intent beats the generic web lane.
        // The same provider feeds typed text and voice, so both lanes behave identically.
        if (said.length <= 120) quickAnswersClauseSplit(said).forEach { clause ->
            if (!clause.equals(said.trim(), ignoreCase = true)) handleClause(clause, today)?.let { return it }
        }
        return null
    }

    private suspend fun handleClause(said: String, today: LocalDate): Answer? {
        CalendarAsk.parse(said, today)?.let { return calendar(it, today) }
        WeatherAsk.homeCity(said)?.let { return setCity(it) }
        WeatherAsk.parse(said, today)?.let { return weather(it, today) }
        PhoneAsk.parse(said)?.let { return phone(it) }
        return null
    }

    // ── The day planner: add a meeting, is a time free, free slots, clashes ─────────────
    suspend fun plan(said: String): Answer? {
        val now = java.time.LocalDateTime.now()
        val ask = DayPlan.parse(said, now) ?: return null
        val zone = ZoneId.systemDefault()
        fun reply(text: String, ok: Boolean = true) = Answer(text, CalendarAsk.spoken(text), "day_plan", ok)
        fun ms(at: java.time.LocalDateTime) = at.atZone(zone).toInstant().toEpochMilli()
        if (ask is DayPlan.Ask.CannotTell) return reply(ask.why, false)
        // An event that runs past midnight is checked against the next day too.
        fun days(at: java.time.LocalDateTime, minutes: Int) = if (at.plusMinutes(minutes.toLong()).toLocalDate() == at.toLocalDate()) 1 else 2
        val (from, span) = when (ask) {
            is DayPlan.Ask.Add -> ask.at.toLocalDate() to days(ask.at, ask.minutes)
            is DayPlan.Ask.FreeAt -> ask.at.toLocalDate() to days(ask.at, ask.minutes)
            is DayPlan.Ask.FreeSlots -> ask.day to 1
            is DayPlan.Ask.Clashes -> ask.from to ask.days
            is DayPlan.Ask.CannotTell -> return null
        }
        // Adding does not wait on the calendar permission: the Calendar app's own screen is the
        // review. Without permission the clash check is simply reported as not done.
        val events: List<CalendarAsk.Event>? = if (ask is DayPlan.Ask.Add && !PermissionAsk.has(context, Manifest.permission.READ_CALENDAR)) null else {
            val (rows, problem) = eventsFor(CalendarAsk.Ask(from, span), zone)
            if (rows == null && ask !is DayPlan.Ask.Add) return reply(problem ?: CalendarAsk.UNKNOWN, false)
            rows
        }
        Log.i(TAG, "day plan: ${ask.javaClass.simpleName} events=${events?.size}")
        return when (ask) {
            is DayPlan.Ask.FreeAt -> reply(DayPlan.sayFreeAt(ask, events.orEmpty(), ms(ask.at), ms(ask.at.plusMinutes(ask.minutes.toLong())), now, zone))
            is DayPlan.Ask.FreeSlots -> reply(DayPlan.sayFree(ask, events.orEmpty(), DayPlan.window(ask.day, now, zone), now, zone))
            is DayPlan.Ask.Clashes -> reply(DayPlan.sayClashes(ask, DayPlan.clashes(events.orEmpty()), now.toLocalDate(), zone))
            is DayPlan.Ask.Add -> {
                val begins = ms(ask.at); val ends = ms(ask.at.plusMinutes(ask.minutes.toLong()))
                val insert = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begins).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, ends)
                    .putExtra(CalendarContract.Events.TITLE, ask.title)
                // No calendar app that can take a new event: say so rather than send it nowhere.
                if (insert.resolveActivity(context.packageManager) == null) {
                    return reply("I could not find a Calendar app on this phone that accepts a new event, so nothing was added.", false)
                }
                start(insert, DayPlan.sayAdded(ask, events, begins, ends, now, zone), "I couldn't open your Calendar app to add that.", "day_plan")
                    .let { it.copy(spoken = CalendarAsk.spoken(it.text)) }
            }
            is DayPlan.Ask.CannotTell -> null
        }
    }

    /** The events for a span, or what to say when they could not be read (asks for permission once). */
    private suspend fun eventsFor(ask: CalendarAsk.Ask, zone: ZoneId): Pair<List<CalendarAsk.Event>?, String?> {
        if (!PermissionAsk.has(context, Manifest.permission.READ_CALENDAR)) {
            val said = when (PermissionAsk.request(context, Manifest.permission.READ_CALENDAR)) {
                PermissionAsk.Outcome.GRANTED -> null
                PermissionAsk.Outcome.REFUSED -> CalendarAsk.REFUSED
                PermissionAsk.Outcome.SWITCHED_OFF -> CalendarAsk.SWITCHED_OFF
                PermissionAsk.Outcome.NOT_SHOWN -> CalendarAsk.NOT_SHOWN
            }
            if (said != null) return null to said
        }
        val calendars = withContext(Dispatchers.IO) { visibleCalendars() }
        if (calendars == 0) return null to CalendarAsk.NO_CALENDAR
        val events = if (calendars == null) null else withContext(Dispatchers.IO) { read(ask, zone) }
        return events to (if (events == null) CalendarAsk.UNKNOWN else null)
    }

    // ── The phone itself: torch, alarm, timer, music, volume, call ──────────────────────
    private suspend fun phone(ask: PhoneAsk.Ask): Answer {
        fun done(text: String, tool: String) = Answer(text, text, tool, true)
        fun failed(text: String, tool: String) = Answer(text, text, tool, false)
        return when (ask) {
            is PhoneAsk.Ask.Torch -> try {
                val cameras = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                val withFlash = cameras.cameraIdList.firstOrNull { id ->
                    cameras.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                } ?: return failed("This phone did not report a torch I can switch.", "torch")
                cameras.setTorchMode(withFlash, ask.on)
                done(if (ask.on) "Torch on." else "Torch off.", "torch")
            } catch (e: Exception) { Log.w(TAG, "torch failed: ${e.javaClass.simpleName}"); failed("I couldn't switch the torch. The camera may be in use.", "torch") }
            is PhoneAsk.Ask.Alarm -> start(Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
                .putExtra(android.provider.AlarmClock.EXTRA_HOUR, ask.hour).putExtra(android.provider.AlarmClock.EXTRA_MINUTES, ask.minute)
                .apply { ask.label?.let { putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, it) } },
                // The Clock app's own screen is left showing, so the owner sees the alarm it made. UnoOne cannot read it back.
                "I've asked your Clock app for an alarm at ${PhoneAsk.clock(ask.hour, ask.minute)}" + (if (ask.assumed) ", the next time it comes round" else "") + ". It should be on screen now.",
                "I couldn't hand the alarm to the Clock app on this phone.", "alarm")
            is PhoneAsk.Ask.Timer -> start(Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
                .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, ask.seconds),
                "I've asked your Clock app for a ${PhoneAsk.length(ask.seconds)} timer. It should be on screen now.", "I couldn't hand the timer to the Clock app on this phone.", "timer")
            is PhoneAsk.Ask.Media -> try {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val key = when (ask.key) { "PLAY" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY; "PAUSE" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                    "NEXT" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT; else -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS }
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
                audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
                // The key goes to whichever app played last; UnoOne cannot see whether anything started.
                done(when (ask.key) { "PLAY" -> "I've sent play to your music app."; "PAUSE" -> "I've sent pause to whatever is playing."
                    "NEXT" -> "I've sent next to your music app."; else -> "I've sent previous to your music app." }, "media")
            } catch (e: Exception) { failed("I couldn't reach the music controls.", "media") }
            is PhoneAsk.Ask.Volume -> try {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val stream = android.media.AudioManager.STREAM_MUSIC
                val how = when (ask.change) { "UP" -> android.media.AudioManager.ADJUST_RAISE; "DOWN" -> android.media.AudioManager.ADJUST_LOWER
                    "MUTE" -> android.media.AudioManager.ADJUST_MUTE; else -> android.media.AudioManager.ADJUST_UNMUTE }
                repeat(if (ask.change == "UP" || ask.change == "DOWN") 2 else 1) { audio.adjustStreamVolume(stream, how, android.media.AudioManager.FLAG_SHOW_UI) }
                val now = audio.getStreamVolume(stream); val top = audio.getStreamMaxVolume(stream)
                // Media volume only: calls and the ringer are not touched, and the answer says so.
                done(when (ask.change) { "UP" -> "Media volume is now $now of $top."; "DOWN" -> "Media volume is now $now of $top."
                    "MUTE" -> if (audio.isStreamMute(stream) || now == 0) "Media sound is muted. Calls will still ring." else "I asked for mute, but the media volume is still $now of $top."
                    else -> "Media volume is now $now of $top." }, "volume")
            } catch (e: Exception) { failed("I couldn't change the volume.", "volume") }
            is PhoneAsk.Ask.Call -> {
                val isNumber = ask.who.all { it.isDigit() || it in "+ ()-" }
                if (!isNumber && !PermissionAsk.has(context, Manifest.permission.READ_CONTACTS)) when (PermissionAsk.request(context, Manifest.permission.READ_CONTACTS)) {
                    PermissionAsk.Outcome.GRANTED -> Unit
                    PermissionAsk.Outcome.REFUSED -> return failed("I need to see your contacts to find ${ask.who}, and that was not allowed.", "call")
                    PermissionAsk.Outcome.SWITCHED_OFF -> return failed("Contacts access is switched off for UnoOne. I've opened UnoOne's page in Settings: tap Permissions, Contacts, Allow — then ask again.", "call")
                    PermissionAsk.Outcome.NOT_SHOWN -> return failed("I can't see your contacts yet, and I got no answer to the permission question — it may not have appeared. Open UnoOne and ask again.", "call")
                }
                val number = if (isNumber) ask.who.filter { it.isDigit() || it == '+' } else withContext(Dispatchers.IO) { runCatching { numberFor(ask.who) }.getOrNull() }
                    ?: return failed("I couldn't find one contact called ${ask.who}. Say the name as it is saved in your contacts.", "call")
                start(Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", number, null)),
                    "I've asked the Phone app to show ${ask.who}'s number. It should be on screen now — press call when you're ready.", "I couldn't open the dialler.", "call")
            }
        }
    }
    private suspend fun start(intent: Intent, ok: String, notOk: String, tool: String): Answer {
        // Android drops a screen opened from the background without any error. When UnoOne may
        // not open one right now, say so instead of claiming the Clock or dialler was reached.
        if (com.unoone.agent.background.AgentTaskRuntime.isUnattended()) {
            val why = "This needs you at the screen, so I did not do it by myself. Ask me again when you are here."
            return Answer(why, why, tool, false)
        }
        if (!PermissionAsk.canOpenScreens(context)) {
            val why = "I can't open another app's screen from here right now. Unlock the phone and open UnoOne, or allow UnoOne to \"display over other apps\", then ask again."
            return Answer(why, why, tool, false)
        }
        return try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); Answer(ok, ok, tool, true) }
        catch (e: Exception) { Log.w(TAG, "$tool start failed: ${e.javaClass.simpleName}"); Answer(notOk, notOk, tool, false) }
    }

    // ── Calendar ────────────────────────────────────────────────────────────────────────
    private suspend fun calendar(ask: CalendarAsk.Ask, today: LocalDate): Answer {
        if (!PermissionAsk.has(context, Manifest.permission.READ_CALENDAR)) {
            Log.i(TAG, "calendar ask: permission missing, asking")
            val said = when (PermissionAsk.request(context, Manifest.permission.READ_CALENDAR)) {
                PermissionAsk.Outcome.GRANTED -> null
                PermissionAsk.Outcome.REFUSED -> CalendarAsk.REFUSED
                PermissionAsk.Outcome.SWITCHED_OFF -> CalendarAsk.SWITCHED_OFF
                PermissionAsk.Outcome.NOT_SHOWN -> CalendarAsk.NOT_SHOWN
            }
            if (said != null) return Answer(said, said, "calendar_read", false)
        }
        val zone = ZoneId.systemDefault()
        val calendars = withContext(Dispatchers.IO) { visibleCalendars() }
        if (calendars == 0) return Answer(CalendarAsk.NO_CALENDAR, CalendarAsk.NO_CALENDAR, "calendar_read", false)
        val events = (if (calendars == null) null else withContext(Dispatchers.IO) { read(ask, zone) })
            ?: return Answer(CalendarAsk.UNKNOWN, CalendarAsk.UNKNOWN, "calendar_read", false)
        Log.i(TAG, "calendar ask: from=${ask.from} days=${ask.days} events=${events.size}")
        val full = CalendarAsk.say(ask, events, today, zone)
        return Answer(full, CalendarAsk.spoken(full), "calendar_read", true)
    }

    /** How many calendars are switched on in the phone's Calendar app; null when that could not be read. */
    private fun visibleCalendars(): Int? = try {
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.VISIBLE}=1", null, null)?.use { it.count }
    } catch (e: Exception) { Log.w(TAG, "calendar list failed: ${e.javaClass.simpleName}"); null }

    private fun read(ask: CalendarAsk.Ask, zone: ZoneId): List<CalendarAsk.Event>? = try {
        val start = ask.from.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = ask.from.plusDays(ask.days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        // A day either side, so all-day events (kept at UTC midnight) are not lost at the edges.
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this, start - DAY_MS); ContentUris.appendId(this, end + DAY_MS)
        }.build()
        val projection = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY)
        val rows = mutableListOf<CalendarAsk.Event>()
        // Only what the owner would see in the Calendar app: calendars that are switched on,
        // and not events that were cancelled or that the owner declined.
        val shown = "${CalendarContract.Instances.VISIBLE}=1 AND (${CalendarContract.Instances.STATUS} IS NULL OR ${CalendarContract.Instances.STATUS}!=${CalendarContract.Instances.STATUS_CANCELED})" +
            " AND (${CalendarContract.Instances.SELF_ATTENDEE_STATUS} IS NULL OR ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED})"
        context.contentResolver.query(uri, projection, shown, null, "begin ASC")?.use {
            while (it.moveToNext() && rows.size < 300) {
                if (it.isNull(1) || it.isNull(2)) continue
                rows += CalendarAsk.Event(it.getString(0).orEmpty().trim().take(120).ifBlank { "(no title)" },
                    it.getLong(1), it.getLong(2), it.getInt(3) == 1)
            }
            inWindow(rows, ask, zone)
        }
    } catch (e: Exception) { Log.w(TAG, "calendar read failed: ${e.javaClass.simpleName}"); null }

    // ── Weather ─────────────────────────────────────────────────────────────────────────
    private suspend fun weather(ask: WeatherAsk.Ask, today: LocalDate): Answer {
        fun fail(text: String) = Answer(text, text, "weather", false)
        if (offlineOnly()) return fail("Offline only is on, so I did not check the weather — nothing left this phone. Say \"allow web lookups\" to let me.")
        if (!online()) return fail(WeatherReport.NO_NET)
        var from = "named"
        val place: WeatherReport.Place = when {
            ask.place != null -> find(ask.place).let { (found, reached) ->
                found ?: return fail(if (!reached || !online()) WeatherReport.NO_NET
                    else "I could not find a town or city called \"${ask.place}\", so I did not guess. Say the nearest city, for example \"weather in Pune\".")
            }
            else -> here()?.also { from = "here" } ?: remembered()?.also { from = "kept" } ?: run {
                // Ask once for the phone's rough position; a refusal just means the owner names a city.
                if (!PermissionAsk.has(context, Manifest.permission.ACCESS_COARSE_LOCATION) && !prefs.getBoolean(KEY_ASKED, false) &&
                    !com.unoone.agent.background.AgentTaskRuntime.isUnattended()) {
                    val outcome = PermissionAsk.request(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                    // Marked as asked only when the owner really saw the question; a question that could not be shown is asked next time.
                    if (outcome != PermissionAsk.Outcome.NOT_SHOWN) prefs.edit { putBoolean(KEY_ASKED, true) }
                    if (outcome == PermissionAsk.Outcome.GRANTED) here()?.also { from = "here" } else null
                } else null
            } ?: return fail(WeatherReport.WHICH_PLACE)
        }
        val body = get(WeatherReport.forecastUrl(place.lat, place.lon)) ?: return fail(WeatherReport.NO_NET)
        val forecast = WeatherReport.parseForecast(body) ?: return fail("The weather service answered, but I could not read the forecast. Please ask again.")
        // A city named in a question is never kept as "your city": only "my city is …" saves one.
        Log.i(TAG, "weather ask: from=$from offset=${ask.dayOffset} week=${ask.week}")
        val said = WeatherReport.say(ask, place.label, forecast, today)
        // Which place was used is always said, so weather for the wrong place is never passed off as local.
        val note = when (from) {
            "here" -> "This is for where the phone last was, within the past two hours. Only that rough area (about 11 km) was sent."
            "kept" -> "This is for ${place.label}, your saved city — say \"my city is …\" to change it. Only the place was sent."
            else -> "Only the place name was sent."
        }
        val spoken = if (from == "kept") "For ${place.label}, your saved city. " + said.replace("\n", ". ") else said.replace("\n", ". ")
        return Answer("$said\n🌐 From ${WeatherReport.PROVIDER}. $note", spoken, "weather", true)
    }

    /** The place and whether the lookup could be made at all: "not found" is said only when the service really answered. */
    private suspend fun find(name: String): Pair<WeatherReport.Place?, Boolean> {
        // Indian cities and their older names are answered from the phone's own table; nothing is looked up.
        WeatherReport.known(name)?.let { return it to true }
        val body = get(WeatherReport.placesUrl(name)) ?: return null to false
        // The country the phone is in (from the mobile network), else the phone's region setting.
        val country = runCatching { (context.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager)?.networkCountryIso }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: Locale.getDefault().country.takeIf { it.isNotBlank() }
        return WeatherReport.pickPlace(WeatherReport.parsePlaces(body), country, name) to true
    }

    private suspend fun setCity(name: String): Answer {
        fun fail(text: String) = Answer(text, text, "weather_city", false)
        val known = WeatherReport.known(name)
        if (known == null && offlineOnly()) return fail("Offline only is on, so I did not look that city up — nothing left this phone.")
        if (known == null && !online()) return fail(WeatherReport.NO_NET)
        val (place, reached) = find(name)
        if (place == null) return fail(if (!reached) WeatherReport.NO_NET else "I could not find a town or city called \"$name\", so your weather city was not changed.")
        val before = remembered()?.name
        remember(place)
        val text = (if (before != null && !before.equals(place.label, true)) "Changed from $before. " else "Saved. ") +
            "When you don't name a place and I can't tell where the phone is, I'll give the weather for ${place.label}."
        return Answer(text, text, "weather_city", true)
    }

    /** Last position the phone already knows, coarse only; never switches the GPS on. */
    private fun here(): WeatherReport.Place? {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val best = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER).mapNotNull { provider ->
            try { manager.getLastKnownLocation(provider) } catch (_: Exception) { null }
        }.maxByOrNull { it.time } ?: return null
        // An old fix is not "here": the phone may have travelled since. Two hours, else ask or use the saved city.
        if (System.currentTimeMillis() - best.time > 2 * 60 * 60 * 1000L) return null
        return WeatherReport.Place("your area", null, null, best.latitude, best.longitude)
    }
    private fun remembered(): WeatherReport.Place? {
        val name = prefs.getString(KEY_NAME, null) ?: return null
        val lat = prefs.getString(KEY_LAT, null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString(KEY_LON, null)?.toDoubleOrNull() ?: return null
        return WeatherReport.Place(name, null, null, lat, lon)
    }
    private fun remember(place: WeatherReport.Place) = prefs.edit {
        putString(KEY_NAME, place.label); putString(KEY_LAT, place.lat.toString()); putString(KEY_LON, place.lon.toString())
    }
    private fun online(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) { false }

    private suspend fun get(address: String): String? = withContext(Dispatchers.IO) {
        try {
            com.unoone.agent.localbrain.PublicFeed.get(address) { check(!offlineOnly()) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) { Log.w(TAG, "weather fetch failed: ${e.javaClass.simpleName}"); null }
    }

    companion object {
        const val TAG = "UnoOneQuick"
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val KEY_NAME = "weather_place"; private const val KEY_LAT = "weather_lat"
        private const val KEY_LON = "weather_lon"; private const val KEY_ASKED = "asked_location"

        /** Keeps what falls on the asked days: timed events by the phone's clock, all-day events by their calendar date. */
        fun inWindow(rows: List<CalendarAsk.Event>, ask: CalendarAsk.Ask, zone: ZoneId): List<CalendarAsk.Event> {
            val start = ask.from.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = ask.from.plusDays(ask.days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
            val last = ask.from.plusDays(ask.days - 1L)
            val utc = ZoneId.of("UTC")
            return rows.filter { e ->
                if (e.allDay) {
                    val first = Instant.ofEpochMilli(e.start).atZone(utc).toLocalDate()
                    val until = Instant.ofEpochMilli(e.end - 1).atZone(utc).toLocalDate()
                    !first.isAfter(last) && !until.isBefore(ask.from)
                } else e.start < end && e.end > start
            }.sortedBy { it.start }
        }
    }
}

/** " and " / " then " and the Hinglish equivalents separate clauses of a spoken sentence.
 *  2026-12-19 owner compound cure: a clause of a sentence can carry the fixed intent
 *  ("search the web and tell me the weather"); top-level so the router can test compound
 *  ownership before any QuickAnswers instance exists. */
fun quickAnswersClauseSplit(text: String): List<String> =
    text.split(Regex("\\s+(?:and|then|aur|phir|fir)\\s+", RegexOption.IGNORE_CASE))
        .map { it.trim() }.filter { it.isNotEmpty() }
