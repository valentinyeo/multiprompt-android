package dev.multiprompt.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.multiprompt.companion.data.CommandPaletteStore

@Composable
internal fun CommandPaletteSheet(
    commands: List<PaletteCommand>,
    context: PaletteContext,
    store: CommandPaletteStore,
    onDismiss: () -> Unit,
    onRun: (PaletteCommand) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var usage by remember { mutableStateOf(store.usage()) }
    val lastUsedId = remember(usage) { store.lastUsedId() }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val sections = CommandPaletteRanking.sections(commands, context, query, lastUsedId, usage)
    val run: (PaletteCommand) -> Unit = { command ->
        store.record(command.id)
        usage = store.usage()
        onDismiss()
        onRun(command)
        command.onRun()
    }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }
    KitSheet(onDismiss = onDismiss) {
        CommandPaletteSearchBar(
            query = query,
            onQueryChange = { query = it },
            onClear = { query = "" },
            focusRequester = focusRequester,
            onSearch = {
                val first = sections.flatMap { it.commands }.firstOrNull { it.enabled }
                if (first != null) run(first)
            },
        )
        KitSheetScrollColumn(
            modifier = Modifier.testTag("command-palette-list"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (sections.isEmpty()) {
                Text(
                    "No matching commands",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange, vertical = 12.dp),
                    style = Kit.Body,
                    color = Kit.TextMuted,
                )
            }
            sections.forEach { section ->
                KitSectionLabel(section.title)
                KitListGroup {
                    section.commands.forEachIndexed { index, command ->
                        if (index > 0) KitDivider()
                        KitListRow(
                            label = command.label,
                            modifier = Modifier.testTag("palette-cmd-${command.id}"),
                            destructive = command.destructive,
                            enabled = command.enabled,
                            trailing = command.detail?.let { detail ->
                                {
                                    Text(
                                        detail,
                                        style = Kit.Hint,
                                        color = if (command.destructive) Kit.Danger else Kit.TextMuted,
                                        maxLines = 1,
                                    )
                                }
                            },
                            onClick = if (command.enabled) ({ run(command) }) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandPaletteSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    focusRequester: FocusRequester,
    onSearch: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(Kit.ControlHeight)
            .kitSurface(Kit.PillShape)
            .padding(start = 16.dp, end = 8.dp)
            .testTag("command-palette-search-bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Default.Search, null, Modifier.size(20.dp), tint = Kit.TextMuted)
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(fontSize = 16.sp, color = Kit.Text),
            cursorBrush = SolidColor(Kit.Text),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSearch() }, onSearch = { onSearch() }),
            modifier = Modifier.weight(1f).focusRequester(focusRequester).testTag("command-palette-search"),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Search commands…", style = Kit.Body, color = Kit.TextMuted, maxLines = 1)
                    }
                    field()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Close, "Clear command search", Modifier.size(18.dp), tint = Kit.TextMuted)
            }
        }
    }
}

@Composable
internal fun rememberCommandPaletteStore(): CommandPaletteStore {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    return remember(context) { CommandPaletteStore(context) }
}
