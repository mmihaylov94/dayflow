package app.dayflow.task

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** Missed occurrences are generated only for dates after today minus this many days (U-1). */
const val CATCH_UP_DAYS: Int = 7

/** Generation never reaches further than this many days after today. */
const val MAX_HORIZON_DAYS: Int = 366

private const val DAYS_IN_WEEK = 7

/**
 * Grid dates d of ([schedule], [anchor]) with [after] < d <= [through], ascending; [anchor] is on the grid.
 *
 * - [RepeatRule.DAILY]: `anchor + n days`; [RepeatRule.WEEKLY] (Once per week): `anchor + 7n days`, n >= 0.
 * - [RepeatRule.WEEKDAYS] (Choose days): every date on or after [anchor] whose weekday is selected. Its anchor is
 *   always a selected day ([seriesStart]).
 *
 * Computed only on local dates, so time zones, daylight saving and the year boundary have no effect. No date before
 * [anchor] is on the grid.
 */
fun occurrenceDates(schedule: RepeatSchedule, anchor: LocalDate, after: LocalDate, through: LocalDate): List<LocalDate> {
    val dates = mutableListOf<LocalDate>()
    when (schedule.rule) {
        RepeatRule.DAILY, RepeatRule.WEEKLY -> {
            val step = schedule.rule.stepDays()
            val firstIndex = if (after < anchor) 0 else anchor.daysUntil(after) / step + 1
            var date = anchor.plus(firstIndex * step, DateTimeUnit.DAY)
            while (date <= through) {
                dates += date
                date = date.plus(step, DateTimeUnit.DAY)
            }
        }
        RepeatRule.WEEKDAYS -> {
            var date = maxOf(anchor, after.plus(1, DateTimeUnit.DAY))
            while (date <= through) {
                if (date.dayOfWeek in schedule.weekdays) dates += date
                date = date.plus(1, DateTimeUnit.DAY)
            }
        }
    }
    return dates
}

/** [occurrenceDates] for a rule without weekdays ([RepeatRule.DAILY] or [RepeatRule.WEEKLY]). */
fun occurrenceDates(rule: RepeatRule, anchor: LocalDate, after: LocalDate, through: LocalDate): List<LocalDate> =
    occurrenceDates(RepeatSchedule(rule), anchor, after, through)

/** Exclusive lower bound for catch-up: today − [CATCH_UP_DAYS]. */
fun catchUpFloor(today: LocalDate): LocalDate = today.minus(CATCH_UP_DAYS, DateTimeUnit.DAY)

/**
 * The last date to generate for: the later of the selected week's end and the end of the week after the current one,
 * capped at today + [MAX_HORIZON_DAYS].
 */
fun generationThrough(selected: WeekStart, current: WeekStart, today: LocalDate): LocalDate =
    minOf(maxOf(selected.endDate, current.next().endDate), today.plus(MAX_HORIZON_DAYS, DateTimeUnit.DAY))

/** The grid date that follows the grid date [date] under [schedule]. */
internal fun nextOccurrenceDate(schedule: RepeatSchedule, date: LocalDate): LocalDate = when (schedule.rule) {
    RepeatRule.DAILY, RepeatRule.WEEKLY -> date.plus(schedule.rule.stepDays(), DateTimeUnit.DAY)
    RepeatRule.WEEKDAYS -> firstSlotOnOrAfter(schedule, date.plus(1, DateTimeUnit.DAY))
}

/** [nextOccurrenceDate] for a rule without weekdays. */
internal fun nextOccurrenceDate(rule: RepeatRule, date: LocalDate): LocalDate =
    nextOccurrenceDate(RepeatSchedule(rule), date)

/** Whether [date] is a grid date of ([schedule], [anchor]). */
internal fun isOccurrenceDate(schedule: RepeatSchedule, anchor: LocalDate, date: LocalDate): Boolean =
    date >= anchor && when (schedule.rule) {
        RepeatRule.DAILY, RepeatRule.WEEKLY -> anchor.daysUntil(date) % schedule.rule.stepDays() == 0
        RepeatRule.WEEKDAYS -> date.dayOfWeek in schedule.weekdays
    }

/** [isOccurrenceDate] for a rule without weekdays. */
internal fun isOccurrenceDate(rule: RepeatRule, anchor: LocalDate, date: LocalDate): Boolean =
    isOccurrenceDate(RepeatSchedule(rule), anchor, date)

private fun RepeatRule.stepDays(): Int = when (this) {
    RepeatRule.DAILY -> 1
    RepeatRule.WEEKLY -> DAYS_IN_WEEK
    RepeatRule.WEEKDAYS -> throw IllegalArgumentException("A weekday schedule has no fixed step")
}

/**
 * Whether [date] is a slot of a day-based [schedule]: every day for [RepeatRule.DAILY], a selected weekday for
 * [RepeatRule.WEEKDAYS]. [RepeatRule.WEEKLY] has no slots; its grid follows its anchor.
 */
fun isSlot(schedule: RepeatSchedule, date: LocalDate): Boolean = when (schedule.rule) {
    RepeatRule.DAILY -> true
    RepeatRule.WEEKDAYS -> date.dayOfWeek in schedule.weekdays
    RepeatRule.WEEKLY -> throw IllegalArgumentException("Once per week has no slots")
}

/** The first slot ([isSlot]) of a day-based [schedule] on or after [date]; at most 6 days later. */
fun firstSlotOnOrAfter(schedule: RepeatSchedule, date: LocalDate): LocalDate {
    var day = date
    while (!isSlot(schedule, day)) day = day.plus(1, DateTimeUnit.DAY)
    return day
}

/**
 * The deadline offset a day-based [schedule] stores for an occurrence due on [deadline] (plan revision 003 section A):
 * `max(0, deadline − B)`. The base B is [deadline] itself when it is a slot; otherwise the latest slot before it in its
 * week, or, when none comes before it, the week's first slot. So it is 0 for [RepeatRule.DAILY] and whenever the
 * deadline's weekday is selected.
 */
fun dueOffsetDays(schedule: RepeatSchedule, deadline: LocalDate): Int {
    if (isSlot(schedule, deadline)) return 0
    val monday = WeekStart.containing(deadline).date
    var base: LocalDate? = null
    var day = monday
    while (day < deadline) {
        if (isSlot(schedule, day)) base = day
        day = day.plus(1, DateTimeUnit.DAY)
    }
    val b = base ?: firstSlotOnOrAfter(schedule, monday)
    return maxOf(0, b.daysUntil(deadline))
}

/**
 * The deadline of a generated occurrence on [occurrence] for a series storing [offsetDays] (null: an undated series):
 * `min(occurrence + offset, Sunday of the occurrence's week)`. With a non-negative offset it never falls before the
 * occurrence date and never leaves its week.
 */
fun generatedDueDate(occurrence: LocalDate, offsetDays: Int?): LocalDate? {
    val offset = offsetDays ?: return null
    return minOf(occurrence.plus(offset, DateTimeUnit.DAY), WeekStart.containing(occurrence).endDate)
}

/**
 * Where a new Daily or Choose-days series starts ([seriesStart]).
 * - [floor] (F) is the series' anchor and start date and the start of its generation: no date before it is ever
 *   generated, not even by catch-up.
 * - [slot] (S) is the edited row's occurrence date. It only places the row.
 * - [weekShift] (k) is the number of whole weeks the edited row moves forward: 0 when a slot is left in its week,
 *   otherwise its week becomes the week of [floor] and its deadline moves by k weeks; its reminder follows
 *   [startReminder].
 * - [dueOffset] is the series' `due_offset_days` ([dueOffsetDays] of the shifted deadline), null for an undated series.
 */
data class SeriesStart(val floor: LocalDate, val slot: LocalDate, val weekShift: Int, val dueOffset: Int?)

/**
 * The start of a Daily or Choose-days [schedule] created, added to a task that never had a series, restarted or
 * re-enabled (plan revision 003 section A, owner decision Q4). Pure.
 *
 * - The earliest allowed date E is `max(week's Monday, today)`, raised to [position] (the chain position P, restart or
 *   re-enable only).
 * - F is the first slot on or after E; k is the number of weeks from [week] to F's week.
 * - S is the [deadline] moved forward k weeks when that is a slot on or after F; otherwise, and for an undated series,
 *   S = F.
 *
 * Not for Once per week ([RepeatRule.WEEKLY]), which keeps its v6 anchor.
 */
fun seriesStart(
    schedule: RepeatSchedule,
    week: WeekStart,
    today: LocalDate,
    deadline: LocalDate?,
    position: LocalDate?,
): SeriesStart {
    require(schedule.rule != RepeatRule.WEEKLY) { "Once per week keeps its own anchor" }
    val earliest = maxOf(week.date, today).let { if (position == null) it else maxOf(it, position) }
    val floor = firstSlotOnOrAfter(schedule, earliest)
    val weekShift = week.date.daysUntil(WeekStart.containing(floor).date) / DAYS_IN_WEEK
    val shifted = deadline?.plus(weekShift * DAYS_IN_WEEK, DateTimeUnit.DAY)
    val slot = if (shifted != null && shifted >= floor && isSlot(schedule, shifted)) shifted else floor
    return SeriesStart(floor, slot, weekShift, shifted?.let { dueOffsetDays(schedule, it) })
}

/**
 * The edited row's reminder when a Daily or Choose-days series starts [weekShift] (k) whole weeks after the draft's week
 * ([seriesStart]: a create, a repeat added to a task that never had a series, or a restart), from the draft's [reminder]
 * and the stored row's [storedReminder] (null on create). Null without a reminder; minute precision. Pure, so storage
 * and the editor's pre-check agree (F001 FU1, refined by review repair R3). The time is always the one entered; only
 * the date can move.
 * - **Dated** ([deadline] set): the date moves k weeks with the deadline and keeps its offset from it (plan revision
 *   003 section A), whether or not it changed in this save.
 * - **Undated, explicit date** (no [storedReminder], as on every create, or a date that differs from its date): kept
 *   exactly as entered, never moved by k weeks. The series template is measured from the row's slot S.
 * - **Undated, inherited date** (the same date as [storedReminder]: unchanged, or only the time changed): the date moves
 *   k weeks, as before, at the entered time.
 *
 * Once per week never moves the row (k = 0), so its reminder is always kept.
 */
fun startReminder(
    weekShift: Int,
    deadline: LocalDate?,
    reminder: LocalDateTime?,
    storedReminder: LocalDateTime?,
): LocalDateTime? {
    val entered = reminder?.let(::reminderMinute) ?: return null
    return if (deadline == null && hasExplicitDate(entered, storedReminder)) {
        entered
    } else {
        entered.plusDays(weekShift * DAYS_IN_WEEK)
    }
}

/**
 * Whether the reminder [entered] in this save has an explicitly picked date (R3): there is no [storedReminder], or its
 * date differs from the stored one's. A change of time alone leaves the date inherited.
 */
private fun hasExplicitDate(entered: LocalDateTime, storedReminder: LocalDateTime?): Boolean =
    storedReminder == null || entered.date != storedReminder.date

/**
 * Where a "This and following" split with a repeat puts the edited row ([splitPlacement]).
 * - [anchor] (A, or F for a day-based schedule) is the new piece's grid anchor.
 * - [slot] (S) is the edited row's new occurrence date.
 * - [weekShift] (k) is the number of whole weeks the row's week and deadline move forward; its reminder follows
 *   [splitReminder].
 * - [reminderBase] is the date the series reminder template is measured from: the row's deadline after the k-week
 *   move, or [slot] when the draft is undated.
 */
data class SplitPlacement(val anchor: LocalDate, val slot: LocalDate, val weekShift: Int, val reminderBase: LocalDate)

/**
 * Where a "This and following" split of the occurrence on [occurrenceDate] (D) puts the edited row, from the stored row
 * ([storedSchedule], [storedWeek], [storedDeadline]) and the draft ([schedule], [week] (W'), [deadline]). Plan revision
 * 003 section B with decisions 003 and 004; the today floor never applies. Pure, so the repository and the editor's
 * reminder pre-check agree.
 *
 * - **Once per week:** the v6 rule. A = S = D when the deadline is unchanged or removed, else the new deadline; k = 0.
 * - **Daily and Choose days, week not changed by this save** (W' = [storedWeek], decision 004 M1): F is the first slot
 *   of [schedule] on or after D, whichever week the row was moved to earlier, so no unfinished slot after D is lost.
 * - **Week changed by this save:** F is the first slot on or after max(D, W'.monday), or on or after W'.monday when W'
 *   is earlier than D's week (decision 003 item 3).
 * - **S:** D when the save changes neither the schedule, the week nor the deadline (R-4, decision 003 item 4). When the
 *   save keeps the row's week and that week is not D's (a row moved earlier, decision 005 R1), D if it is a slot of
 *   [schedule], else F, whatever the deadline: the row never takes over another date and D is never recreated, and it
 *   keeps the deadline as entered. F when W' is D's week; otherwise the deadline when it is a slot on or after F, else F.
 * - **k:** when S falls after W' because no slot of [schedule] is left in the row's week (for example Fri changed to
 *   Tue/Thu on a Friday), the whole weeks from W' to S's week (decision 003 item 5), but only when W' is D's week or the
 *   save changed the week. A row moved to another week earlier is never relocated because of that move; k = 0 then.
 *   The row's week and deadline move by k weeks; its reminder follows [splitReminder] (F001 FU1, R3): a date picked in
 *   this save stays as entered, the stored date keeps its offset from its base; the time is always the one entered.
 * - **Reminder base:** the series template is measured from the deadline moved by k weeks, or from S when undated.
 */
fun splitPlacement(
    occurrenceDate: LocalDate,
    storedSchedule: RepeatSchedule,
    storedWeek: WeekStart?,
    storedDeadline: LocalDate?,
    schedule: RepeatSchedule,
    week: WeekStart,
    deadline: LocalDate?,
): SplitPlacement {
    if (schedule.rule == RepeatRule.WEEKLY) {
        val anchor = if (deadline == null || deadline == storedDeadline) occurrenceDate else deadline
        return SplitPlacement(anchor, anchor, weekShift = 0, reminderBase = deadline ?: anchor)
    }
    val occurrenceWeek = WeekStart.containing(occurrenceDate)
    val weekChanged = week != storedWeek
    val from = when {
        !weekChanged -> occurrenceDate
        week < occurrenceWeek -> week.date
        else -> maxOf(occurrenceDate, week.date)
    }
    val floor = firstSlotOnOrAfter(schedule, from)
    val placementUnchanged = !weekChanged && schedule == storedSchedule && deadline == storedDeadline
    val movedRowKeepsItsWeek = !weekChanged && week != occurrenceWeek
    val slot = when {
        placementUnchanged -> occurrenceDate
        movedRowKeepsItsWeek -> if (isSlot(schedule, occurrenceDate)) occurrenceDate else floor
        week == occurrenceWeek -> floor
        deadline != null && deadline >= floor && isSlot(schedule, deadline) -> deadline
        else -> floor
    }
    val relocates = !placementUnchanged && slot > week.endDate && (weekChanged || week == occurrenceWeek)
    val weekShift = if (relocates) week.date.daysUntil(WeekStart.containing(slot).date) / DAYS_IN_WEEK else 0
    val shiftedDeadline = deadline?.plus(weekShift * DAYS_IN_WEEK, DateTimeUnit.DAY)
    return SplitPlacement(floor, slot, weekShift, reminderBase = shiftedDeadline ?: slot)
}

/**
 * The edited row's reminder after a "This and following" split of the occurrence on [occurrenceDate] (D) placed by
 * [placement], from the draft's [reminder] and [deadline] and the stored row's [storedReminder] (F001 FU1). Null without a
 * reminder; minute precision. Pure: the repository's split and the editor's pre-check both use it, and both then measure
 * the result against [SplitPlacement.reminderBase] when the save takes the series template from the draft (whenever
 * the reminder changed in this save, its time included). The time is always the one entered; only the date can move
 * (review repair R3).
 * - **Explicit date** (no [storedReminder], or a date that differs from its date, so the date was picked in this save):
 *   kept exactly as entered, never moved by the split's k weeks. It becomes the new piece's template, measured from
 *   [SplitPlacement.reminderBase] (the deadline moved k weeks, or S when undated); outside that window the save is
 *   refused.
 * - **Inherited date** (the same date as [storedReminder]: unchanged, or only the time changed): it keeps its offset
 *   from its base. Dated, the base is the deadline, which moves k weeks, so the date moves k weeks. Undated, the base is
 *   the occurrence date, so it moves by the days from D to the new slot S (an undated Fri 11 Dec 09:00 row changed to
 *   Tue/Thu goes to Tue 15 Dec 09:00, or to Tue 15 Dec 10:00 when only the time was changed to 10:00). An unchanged
 *   reminder leaves the new piece with the old series' template; a time-only change gives it the moved reminder's.
 */
fun splitReminder(
    placement: SplitPlacement,
    occurrenceDate: LocalDate,
    deadline: LocalDate?,
    reminder: LocalDateTime?,
    storedReminder: LocalDateTime?,
): LocalDateTime? {
    val entered = reminder?.let(::reminderMinute) ?: return null
    if (hasExplicitDate(entered, storedReminder)) return entered
    val days = if (deadline != null) placement.weekShift * DAYS_IN_WEEK else occurrenceDate.daysUntil(placement.slot)
    return entered.plusDays(days)
}

/**
 * The [n]th grid date (n >= 1) of ([schedule], [anchor]) (V2 repeat ends); n = 1 is [anchor], which must be on the
 * grid (for [RepeatRule.WEEKDAYS], a selected day). Pure; local dates only.
 */
fun nthOccurrenceDate(schedule: RepeatSchedule, anchor: LocalDate, n: Int): LocalDate {
    require(n >= 1) { "Occurrences are counted from 1 (n $n)" }
    require(isOccurrenceDate(schedule, anchor, anchor)) { "The anchor $anchor is not on the grid" }
    return when (schedule.rule) {
        RepeatRule.DAILY, RepeatRule.WEEKLY -> anchor.plus((n - 1) * schedule.rule.stepDays(), DateTimeUnit.DAY)
        RepeatRule.WEEKDAYS -> {
            // Every 7 days from a slot hold exactly one slot per selected weekday.
            val perWeek = schedule.weekdays.size
            var date = anchor.plus((n - 1) / perWeek * DAYS_IN_WEEK, DateTimeUnit.DAY)
            repeat((n - 1) % perWeek) { date = nextOccurrenceDate(schedule, date) }
            date
        }
    }
}

/**
 * The number of grid dates of ([schedule], [anchor]) in [from]..[through], both inclusive; 0 when [through] is before
 * [from] or before [anchor]. Equal to the size of [occurrenceDates] after the day before [from]. Pure.
 */
fun slotCount(schedule: RepeatSchedule, anchor: LocalDate, from: LocalDate, through: LocalDate): Int {
    val start = maxOf(from, anchor)
    if (through < start) return 0
    return when (schedule.rule) {
        RepeatRule.DAILY, RepeatRule.WEEKLY -> {
            val step = schedule.rule.stepDays()
            val firstIndex = (anchor.daysUntil(start) + step - 1) / step
            val lastIndex = anchor.daysUntil(through) / step
            maxOf(0, lastIndex - firstIndex + 1)
        }
        RepeatRule.WEEKDAYS -> {
            val days = start.daysUntil(through) + 1
            val fullWeeks = days / DAYS_IN_WEEK
            var count = fullWeeks * schedule.weekdays.size
            var day = start.plus(fullWeeks * DAYS_IN_WEEK, DateTimeUnit.DAY)
            while (day <= through) {
                if (day.dayOfWeek in schedule.weekdays) count++
                day = day.plus(1, DateTimeUnit.DAY)
            }
            count
        }
    }
}

/**
 * One piece of a recurring task's chain as the remaining-count rule ([remainingSlots]) sees it: its [schedule] grid from
 * [anchor], its chain position [start] and its inclusive last date [until]. [until] null means open, which cannot occur
 * in a chain that ends after a count.
 */
data class ChainPiece(val schedule: RepeatSchedule, val anchor: LocalDate, val start: LocalDate, val until: LocalDate?)

/**
 * The slots left from the occurrence on [occurrenceDate] (D) of [own] through the chain's end, D included (V2 "This and
 * following" with an unchanged count end): [own]'s slots in [D, own.until], plus, for each active piece q of [later]
 * that starts after D's chain position (`max(D, own.start)`), q's slots in [max(q.anchor, q.start), q.until]. A piece
 * of [later] that starts on or before that position, or has ended before its anchor (inactive), adds nothing. Requires
 * every until non-null. Pure.
 */
fun remainingSlots(own: ChainPiece, occurrenceDate: LocalDate, later: List<ChainPiece>): Int {
    val ownUntil = requireNotNull(own.until) { "A counted chain has no open piece" }
    val position = maxOf(occurrenceDate, own.start)
    var count = slotCount(own.schedule, own.anchor, occurrenceDate, ownUntil)
    for (piece in later) {
        val until = requireNotNull(piece.until) { "A counted chain has no open piece" }
        if (piece.start <= position || until < piece.anchor) continue
        count += slotCount(piece.schedule, piece.anchor, maxOf(piece.anchor, piece.start), until)
    }
    return count
}

/**
 * The inclusive until a new piece of [schedule] gets for [end], counted from its first slot [first] (on the grid):
 * null for [RepeatEnd.Never], the date for [RepeatEnd.OnDate] (as given; the write boundary refuses one before
 * [first]), and the [RepeatEnd.AfterCount.count]th grid date from [first] for a count (which must be at least 1). Pure.
 */
fun repeatEndUntil(schedule: RepeatSchedule, first: LocalDate, end: RepeatEnd): LocalDate? = when (end) {
    RepeatEnd.Never -> null
    is RepeatEnd.OnDate -> end.date
    is RepeatEnd.AfterCount -> nthOccurrenceDate(schedule, first, end.count)
}

private fun LocalDateTime.plusDays(days: Int): LocalDateTime =
    if (days == 0) this else LocalDateTime(date.plus(days, DateTimeUnit.DAY), time)
