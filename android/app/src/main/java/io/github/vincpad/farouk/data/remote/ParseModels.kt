package io.github.vincpad.farouk.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** POST /api/parse (server/parse): a validated draft, or "to_parse". */
@Serializable
data class ParseResponse(
    val status: String,
    val provider: String = "",
    val draft: Draft? = null,
    val warnings: List<String> = emptyList(),
    val error: String = "",
)

@Serializable
data class Draft(
    val title: String,
    @SerialName("due_date") val dueDate: String = "",
    @SerialName("due_time") val dueTime: String = "",
    val priority: Int = 4,
    @SerialName("space_id") val spaceId: String = "",
    @SerialName("project_id") val projectId: String = "",
    val labels: List<DraftLabel> = emptyList(),
    val rrule: String = "",
    @SerialName("recurrence_mode") val recurrenceMode: String = "",
    val reminders: List<DraftReminder> = emptyList(),
    val subtasks: List<DraftSubtask> = emptyList(),
)

@Serializable
data class DraftLabel(
    val id: String,
    val name: String,
)

@Serializable
data class DraftReminder(
    @SerialName("offset_minutes") val offsetMinutes: Int,
)

@Serializable
data class DraftSubtask(
    val title: String,
    @SerialName("due_date") val dueDate: String = "",
)

/** One task of a dictated passage (POST /api/parse with "multiple": true). */
@Serializable
data class ParseItem(
    val draft: Draft,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class ParseManyResponse(
    val status: String,
    val provider: String = "",
    val items: List<ParseItem> = emptyList(),
    val error: String = "",
)
