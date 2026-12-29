package app.dayflow.sync.rules

import app.dayflow.sync.WireValues
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/*
 * Reads of wire values for the rules. Null means null, missing or malformed, and never throws: a rule that needs the value
 * also asks isSet, so a malformed one breaks the rule instead of passing for an empty one.
 */

/** Whether the row has a value other than null in [column]. */
internal fun WireValues.isSet(column: String): Boolean = (this[column] ?: JsonNull) !is JsonNull

/** The text of a JSON string. */
internal val JsonElement.text: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun WireValues.text(column: String): String? = this[column]?.text

internal fun WireValues.number(column: String): Long? =
    (this[column] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

internal fun WireValues.isTrue(column: String): Boolean =
    (this[column] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

/** A `yyyy-MM-dd` date that exists. */
internal fun WireValues.date(column: String): LocalDate? =
    text(column)?.takeIf { it.length == ISO_DATE_LENGTH }?.let(LocalDate.Formats.ISO::parseOrNull)

/** An `HH:mm` time. */
internal fun WireValues.time(column: String): LocalTime? =
    text(column)?.takeIf { it.length == MINUTE_LENGTH }?.let(LocalTime.Formats.ISO::parseOrNull)

private const val ISO_DATE_LENGTH = 10
private const val MINUTE_LENGTH = 5
