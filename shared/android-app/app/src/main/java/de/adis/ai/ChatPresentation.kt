package de.adis.ai

import org.json.JSONObject

/** Unchanged preferences may have been updated on another paired device. */
internal fun answerChanges(saved: JSONObject, prompt: String, temperature: Float, context: String): JSONObject? {
    val size = context.toIntOrNull()?.takeIf { it in 512..16384 } ?: return null
    if (prompt.length > 8000 || temperature !in 0f..2f) return null
    return JSONObject().apply {
        if (prompt != saved.optString("systemPrompt", "Du bist ADIS KI. Antworte hilfreich auf Deutsch.")) put("systemPrompt", prompt)
        if (temperature != saved.optDouble("temperature", .7).toFloat()) put("temperature", temperature.toString().toDouble())
        if (size != saved.optInt("num_ctx", 4096)) put("num_ctx", size)
    }
}

internal data class WorkGroup(val steps: List<JSONObject>, val note: String = "")

internal fun workGroups(steps: List<JSONObject>): List<WorkGroup> = buildList {
    var start = 0
    var previous = ""
    steps.forEachIndexed { index, step ->
        val note = step.optString("note").trim()
        if (step.optString("phase") == "finished" && note.isNotEmpty() && note != previous) {
            add(WorkGroup(steps.subList(start, index + 1), note))
            start = index + 1
            previous = note
        }
    }
    if (start < steps.size) add(WorkGroup(steps.subList(start, steps.size)))
}

// Historical server replies may contain a tool diagnostic in place of an approval.
// Never turn a diagnostic into an executable request or hide the rest of the chat.
internal fun JSONObject.nonEmptyText(key: String) =
    (opt(key) as? String)?.takeIf { it.isNotBlank() && it != "null" }

private fun JSONObject.listOfObjects(key: String): List<JSONObject> {
    val items = optJSONArray(key) ?: return emptyList()
    return (0 until items.length()).mapNotNull { items.optJSONObject(it) }
}

internal fun JSONObject.chatMessages(): List<Message> {
    val entries = optJSONArray("messages") ?: return emptyList()
    return List(entries.length()) { index ->
        // Preserve the server index for edits even if an old record is unreadable.
        val row = entries.optJSONObject(index)
            ?: return@List Message("assistant", "Nachricht nicht lesbar", status = "unavailable")
        val approvals = row.listOfObjects("approvals")
        val actionable = approvals.filter { it.nonEmptyText("id") != null }
        val errors = approvals.filter { it.nonEmptyText("id") == null }.mapNotNull { it.nonEmptyText("error") }.distinct()
        val content = row.nonEmptyText("content").orEmpty()
        Message(
            role = row.nonEmptyText("role") ?: "assistant",
            content = if (errors.isEmpty()) content else
                (listOf(content) + errors.filterNot { content.contains(it) }).filter(String::isNotBlank).joinToString("\n\n"),
            model = row.nonEmptyText("model").orEmpty(),
            status = if (errors.isNotEmpty() && actionable.isEmpty()) "failed" else row.nonEmptyText("status") ?: "completed",
            artifacts = row.listOfObjects("artifacts").filter { it.nonEmptyText("name") != null },
            approvals = actionable,
            kind = row.nonEmptyText("kind").orEmpty(),
            id = row.nonEmptyText("id").orEmpty(),
            executionId = row.nonEmptyText("executionId").orEmpty(),
            execution = row.optJSONObject("execution"),
            remembered = row.optJSONArray("memorySaved")?.length() ?: 0,
            imageFiles = row.optJSONArray("imageFiles")?.let { files ->
                (0 until files.length()).mapNotNull { files.opt(it) as? String }
            }.orEmpty(),
            mediaFrames = row.listOfObjects("mediaFrames"), sources = row.listOfObjects("sources"),
            generation = row.optJSONObject("generation"), workSteps = row.listOfObjects("workSteps")
        )
    }
}

internal fun IndexedValue<Message>.chatRowKey() = "msg:$index:" + value.id.ifBlank { value.role }
