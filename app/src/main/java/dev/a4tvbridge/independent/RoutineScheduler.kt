package dev.a4tvbridge.independent

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.widget.LinearLayout
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

internal data class ScheduledTvRoutine(
    val id: String,
    val routineId: String,
    val routineName: String,
    val targetAddress: String,
    val targetName: String,
    val hour24: Int,
    val minute: Int,
    val daysOfWeek: Set<Int>, // Calendar.SUNDAY (1) .. Calendar.SATURDAY (7); empty = every day
    val wakeOnLanFirst: Boolean = false,
    val enabled: Boolean = true
) {
    fun timeLabel(): String = String.format(Locale.US, "%02d:%02d", hour24.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun daysLabel(): String {
        if (daysOfWeek.isEmpty() || daysOfWeek.size == 7) return "Every day"
        val names = mapOf(
            Calendar.MONDAY to "Mon",
            Calendar.TUESDAY to "Tue",
            Calendar.WEDNESDAY to "Wed",
            Calendar.THURSDAY to "Thu",
            Calendar.FRIDAY to "Fri",
            Calendar.SATURDAY to "Sat",
            Calendar.SUNDAY to "Sun"
        )
        return listOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
        ).filter { it in daysOfWeek }.mapNotNull { names[it] }.joinToString(", ")
    }
}

internal fun computeNextScheduleTriggerMillis(schedule: ScheduledTvRoutine, nowMs: Long = System.currentTimeMillis()): Long {
    val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    cal.set(Calendar.HOUR_OF_DAY, schedule.hour24.coerceIn(0, 23))
    cal.set(Calendar.MINUTE, schedule.minute.coerceIn(0, 59))
    val allowedDays = if (schedule.daysOfWeek.isEmpty()) (1..7).toSet() else schedule.daysOfWeek
    for (offset in 0..7) {
        val candidate = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
        if (candidate.timeInMillis > nowMs && candidate.get(Calendar.DAY_OF_WEEK) in allowedDays) {
            return candidate.timeInMillis
        }
    }
    return nowMs + 24L * 60L * 60L * 1000L
}

internal fun serializeScheduledRoutines(items: List<ScheduledTvRoutine>): String {
    val arr = JSONArray()
    items.forEach { s ->
        val daysArr = JSONArray()
        s.daysOfWeek.sorted().forEach { daysArr.put(it) }
        arr.put(
            JSONObject()
                .put("id", s.id)
                .put("routineId", s.routineId)
                .put("routineName", s.routineName)
                .put("targetAddress", s.targetAddress)
                .put("targetName", s.targetName)
                .put("hour24", s.hour24)
                .put("minute", s.minute)
                .put("days", daysArr)
                .put("wol", s.wakeOnLanFirst)
                .put("enabled", s.enabled)
        )
    }
    return arr.toString()
}

internal fun parseScheduledRoutines(raw: String?): List<ScheduledTvRoutine> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        val out = mutableListOf<ScheduledTvRoutine>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").ifBlank { UUID.randomUUID().toString() }
            val routineId = o.optString("routineId")
            val routineName = o.optString("routineName")
            val targetAddress = o.optString("targetAddress")
            if (routineId.isBlank() || targetAddress.isBlank()) continue
            val daysArr = o.optJSONArray("days")
            val days = mutableSetOf<Int>()
            if (daysArr != null) {
                for (d in 0 until daysArr.length()) {
                    val v = daysArr.optInt(d, -1)
                    if (v in 1..7) days += v
                }
            }
            out += ScheduledTvRoutine(
                id = id,
                routineId = routineId,
                routineName = routineName.ifBlank { "TV Routine" },
                targetAddress = targetAddress,
                targetName = o.optString("targetName", targetAddress),
                hour24 = o.optInt("hour24", 22).coerceIn(0, 23),
                minute = o.optInt("minute", 0).coerceIn(0, 59),
                daysOfWeek = days,
                wakeOnLanFirst = o.optBoolean("wol", false),
                enabled = o.optBoolean("enabled", true)
            )
        }
        out
    }.getOrDefault(emptyList())
}

private const val SCHEDULES_PREF_KEY = "scheduled_tv_routines_v1"
private const val ACTION_RUN_SCHEDULED_ROUTINE = "dev.a4tvbridge.app.ACTION_RUN_SCHEDULED_ROUTINE"
private const val EXTRA_SCHEDULE_ID = "extra_schedule_id"
private const val SCHEDULE_CHANNEL_ID = "a4_routine_schedules"

internal fun Context.loadScheduledRoutines(): List<ScheduledTvRoutine> =
    parseScheduledRoutines(getSharedPreferences("bridge", Context.MODE_PRIVATE).getString(SCHEDULES_PREF_KEY, null))

internal fun Context.saveScheduledRoutines(items: List<ScheduledTvRoutine>) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
        .putString(SCHEDULES_PREF_KEY, serializeScheduledRoutines(items))
        .apply()
}

internal fun Context.scheduleRoutineAlarm(schedule: ScheduledTvRoutine) {
    val alarm = getSystemService(AlarmManager::class.java) ?: return
    val pi = schedulePendingIntent(schedule.id)
    if (!schedule.enabled) {
        alarm.cancel(pi)
        return
    }
    val triggerAt = computeNextScheduleTriggerMillis(schedule)
    runCatching {
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
    }
}

internal fun Context.cancelRoutineAlarm(scheduleId: String) {
    val alarm = getSystemService(AlarmManager::class.java) ?: return
    alarm.cancel(schedulePendingIntent(scheduleId))
}

internal fun Context.rescheduleAllRoutines() {
    loadScheduledRoutines().forEach { schedule ->
        if (schedule.enabled) scheduleRoutineAlarm(schedule) else cancelRoutineAlarm(schedule.id)
    }
}

private fun Context.schedulePendingIntent(scheduleId: String): PendingIntent {
    val intent = Intent(this, RoutineScheduleReceiver::class.java).apply {
        action = ACTION_RUN_SCHEDULED_ROUTINE
        putExtra(EXTRA_SCHEDULE_ID, scheduleId)
    }
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    return PendingIntent.getBroadcast(this, scheduleId.hashCode(), intent, flags)
}

class RoutineScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            context.rescheduleAllRoutines()
            return
        }
        val scheduleId = intent?.getStringExtra(EXTRA_SCHEDULE_ID) ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Guard against Android's 10-second BroadcastReceiver ANR timeout
                withTimeout(8_500L) {
                    val schedules = context.loadScheduledRoutines()
                    val schedule = schedules.firstOrNull { it.id == scheduleId } ?: return@withTimeout
                    if (!schedule.enabled) return@withTimeout
                    // Re-arm for the next matching day immediately
                    context.scheduleRoutineAlarm(schedule)

                    val routine = context.loadTvRoutines().firstOrNull { it.id == schedule.routineId } ?: return@withTimeout
                    val addr = TvAddress.parse(schedule.targetAddress) ?: return@withTimeout

                    if (schedule.wakeOnLanFirst) {
                        val mac = TvDirectory(context).macFor(addr)
                        if (!mac.isNullOrBlank()) {
                            runCatching { sendWakeOnLan(context, mac, addr.host) }
                            delay(2_500L)
                        }
                    }

                    TvConnection.configureIdentity(context.filesDir)
                    val existing = ActiveTvConnectionHolder.current()
                    val ownConnection = existing == null || existing.address != addr
                    val tv = if (!ownConnection) existing!! else TvConnection.connect(addr)
                    try {
                        for (step in routine.steps) {
                            when (step.type) {
                                RoutineStepType.LAUNCH_APP -> tv.openApp(step.value)
                                RoutineStepType.SEND_KEY -> {
                                    val code = step.value.toIntOrNull() ?: continue
                                    repeat(step.repeatCount.coerceIn(1, 15)) {
                                        tv.key(code)
                                        if (step.repeatCount > 1) delay(140L)
                                    }
                                }
                                RoutineStepType.OPEN_URL -> tv.openUrl(step.value)
                                RoutineStepType.START_SCREENSAVER -> tv.startScreensaverNow()
                                RoutineStepType.SLEEP_TV -> tv.putTvToSleep(SleepTimerAction.PAUSE_AND_SLEEP)
                                RoutineStepType.SWITCH_HDMI -> tv.switchHdmiInputById(step.value.substringBefore('|'))
                                RoutineStepType.DELAY_MS -> delay((step.value.toLongOrNull() ?: 500L).coerceIn(100L, 2_000L))
                            }
                        }
                        postScheduleNotification(context, "Ran \"${routine.name}\"", "Executed on ${schedule.targetName} at ${schedule.timeLabel()}.")
                    } finally {
                        if (ownConnection) runCatching { tv.close() }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                postScheduleNotification(
                    context,
                    "Scheduled TV routine timed out",
                    "TV did not respond within the background execution window on Wi-Fi."
                )
            } catch (err: Exception) {
                postScheduleNotification(context, "Scheduled TV routine skipped", err.message?.take(120) ?: "TV was unreachable on Wi-Fi.")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postScheduleNotification(context: Context, title: String, message: String) {
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(SCHEDULE_CHANNEL_ID, "Scheduled TV Routines", NotificationManager.IMPORTANCE_LOW)
                nm.createNotificationChannel(channel)
            }
            val notif = NotificationCompat.Builder(context, SCHEDULE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_tv_remote)
                .setContentTitle(title)
                .setContentText(message)
                .setAutoCancel(true)
                .build()
            nm.notify(4201, notif)
        }
    }
}

internal fun BridgeActivity.showCreateScheduleSheet(onSaved: () -> Unit) {
    val routines = loadTvRoutines()
    val tv = connection
    if (routines.isEmpty()) {
        report("Create a TV Routine first before scheduling.", NoticeTone.INFO)
        return
    }
    showSheet("Schedule TV Routine", icon = Mark.SCHEDULE) { popup, frame ->
        val body = column()
        var chosenRoutine = routines.first()
        var hour = 22
        var minute = 30
        var wolFirst = false
        val selectedDays = mutableSetOf<Int>() // empty = every day

        body.addView(text("ROUTINE TO RUN", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })
        val routineViews = mutableListOf<android.widget.TextView>()
        fun syncRoutinePills() {
            routines.forEachIndexed { idx, r ->
                val active = r.id == chosenRoutine.id
                routineViews[idx].setTextColor(if (active) Color.WHITE else ink)
                routineViews[idx].background = interactiveBackground(
                    if (active) card(accentStrong, 11, false) else card(surfaceElevated, 11, outlined = true),
                    radius = 11
                )
            }
        }
        routines.forEach { r ->
            val pill = text(r.name, 13, ink, bold = true).apply {
                minHeight = px(44)
                minimumHeight = px(44)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(12), px(8), px(12), px(8))
                isClickable = true
                isFocusable = true
                setOnClickListener { chosenRoutine = r; syncRoutinePills() }
            }
            routineViews += pill
            body.addView(pill, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
        }
        syncRoutinePills()

        body.addView(text("TIME (24-HOUR)", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), px(6), 0, px(6))
        })
        val timeDisplay = text(String.format(Locale.US, "%02d:%02d", hour, minute), 22, accent, bold = true).apply {
            typeface = monoTypeface
            gravity = Gravity.CENTER
        }
        fun refreshTime() {
            timeDisplay.text = String.format(Locale.US, "%02d:%02d", hour, minute)
        }
        body.addView(timeDisplay, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        val timeControls = column()
        val timeBtns = listOf(
            button("-1h") { hour = (hour + 23) % 24; refreshTime() },
            button("+1h") { hour = (hour + 1) % 24; refreshTime() },
            button("-15m") { minute = (minute + 45) % 60; refreshTime() },
            button("+15m") { minute = (minute + 15) % 60; refreshTime() }
        )
        adaptiveGrid(timeControls, timeBtns, compactCols = 2, wideCols = 4, gapDp = 6, rowGapDp = 6, compactThresholdDp = 360)
        body.addView(timeControls, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        body.addView(text("DAYS (LEAVE ALL OFF FOR EVERY DAY)", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })
        val dayPairs = listOf(
            "M" to Calendar.MONDAY, "T" to Calendar.TUESDAY, "W" to Calendar.WEDNESDAY,
            "T" to Calendar.THURSDAY, "F" to Calendar.FRIDAY, "S" to Calendar.SATURDAY, "S" to Calendar.SUNDAY
        )
        val dayRow = row()
        val dayViews = mutableListOf<android.widget.TextView>()
        fun syncDays() {
            dayPairs.forEachIndexed { idx, (_, calDay) ->
                val on = calDay in selectedDays
                dayViews[idx].setTextColor(if (on) Color.WHITE else ink)
                dayViews[idx].background = interactiveBackground(
                    if (on) card(accentStrong, 10, false) else card(surfaceElevated, 10, outlined = true),
                    radius = 10
                )
            }
        }
        dayPairs.forEachIndexed { idx, (label, calDay) ->
            val chip = text(label, 12, ink, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = px(44)
                minimumHeight = px(44)
                setPadding(px(2), px(8), px(2), px(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (calDay in selectedDays) selectedDays.remove(calDay) else selectedDays.add(calDay)
                    syncDays()
                }
            }
            dayViews += chip
            dayRow.addView(chip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (idx > 0) marginStart = px(4)
            })
        }
        syncDays()
        body.addView(dayRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        val wolRow = row().apply {
            minimumHeight = px(48)
            setPadding(px(12), px(8), px(12), px(8))
            isClickable = true
            isFocusable = true
        }
        val wolPill = text("Off", 11, muted, bold = true).apply { setPadding(px(10), px(5), px(10), px(5)) }
        fun syncWol() {
            wolRow.background = interactiveBackground(card(if (wolFirst) tint else surfaceElevated, 12, outlined = !wolFirst).apply {
                if (wolFirst) setStroke(px(1), accent)
            }, radius = 12)
            wolPill.text = if (wolFirst) "On" else "Off"
            wolPill.setTextColor(if (wolFirst) Color.WHITE else muted)
            wolPill.background = if (wolFirst) rounded(accentStrong, 9) else card(field, 9, outlined = true)
        }
        wolRow.addView(text("Send Wake-on-LAN before running", 13, ink, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        wolRow.addView(wolPill)
        wolRow.setOnClickListener { wolFirst = !wolFirst; syncWol() }
        syncWol()
        body.addView(wolRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        attachSheetBody(frame, body)

        val footer = column()
        val cancelBtn = button("Cancel") { popup.dismiss() }
        val saveSchedBtn = button("Save Schedule", emphasis = true) {
            val savedTv = tv?.let { it.address.toString() to (tvTitle() ?: it.model) }
                ?: TvDirectory(this).saved().firstOrNull()?.let { it.address.toString() to it.model }
            if (savedTv == null) {
                report("Connect or save a TV first to schedule routines.", NoticeTone.ERROR)
                return@button
            }
            val created = ScheduledTvRoutine(
                id = "sched_${UUID.randomUUID().toString().take(8)}",
                routineId = chosenRoutine.id,
                routineName = chosenRoutine.name,
                targetAddress = savedTv.first,
                targetName = savedTv.second,
                hour24 = hour,
                minute = minute,
                daysOfWeek = selectedDays.toSet(),
                wakeOnLanFirst = wolFirst,
                enabled = true
            )
            saveScheduledRoutines(loadScheduledRoutines() + created)
            scheduleRoutineAlarm(created)
            popup.dismiss()
            report("Scheduled \"${created.routineName}\" at ${created.timeLabel()} (${created.daysLabel()}).", NoticeTone.SUCCESS)
            onSaved()
        }
        adaptiveGrid(footer, listOf(cancelBtn, saveSchedBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
    }
}
