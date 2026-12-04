package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.reader.MultibotTodoItem

internal const val TODO_DRAWER_SHEET = "todo-drawer-sheet"

internal fun todoMark(status: String): String = when (status) {
    "completed" -> "✓"
    "in_progress" -> "◐"
    else -> "☐"
}

internal fun todoDoneCount(todos: List<MultibotTodoItem>): Int = todos.count { it.status == "completed" }

internal fun todoMenuLabel(done: Int, total: Int): String =
    if (total > 0) "Tasks ($done/$total)" else "Tasks"

@Composable
internal fun TodoDrawerSheet(
    todos: List<MultibotTodoItem>,
    doneTotal: Int = 0,
    totalTotal: Int = 0,
    onDismiss: () -> Unit,
) {
    val done = if (todos.isEmpty()) doneTotal else todoDoneCount(todos)
    val total = if (todos.isNotEmpty()) todos.size else totalTotal
    val progress = ChatInfoFormat.todoProgress(done, total)
    KitSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().testTag(TODO_DRAWER_SHEET), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Tasks", style = Kit.Heading, color = Kit.Text)
            progress?.let { Text(it, style = Kit.Hint, color = Kit.TextMuted) }
            KitSheetScrollColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (todos.isEmpty()) {
                    Text("The agent has not written a task list for this chat.", style = Kit.Body, color = Kit.TextMuted)
                } else {
                    KitListGroup {
                        todos.forEach { todo ->
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange, vertical = 10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(todoMark(todo.status), style = Kit.Body, color = if (todo.status == "completed") Kit.TextMuted else Kit.Text, modifier = Modifier.width(20.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(todo.content, style = Kit.Body, color = if (todo.status == "completed") Kit.TextMuted else Kit.Text)
                                    Text(todoStatusLabel(todo.status), style = Kit.Label, color = Kit.TextMuted)
                                }
                            }
                        }
                    }
                }
            }
        }
        KitPrimaryButton("Close", onClick = onDismiss)
    }
}

internal fun todoStatusLabel(status: String): String = when (status) {
    "completed" -> "Completed"
    "in_progress" -> "In progress"
    else -> "Pending"
}
