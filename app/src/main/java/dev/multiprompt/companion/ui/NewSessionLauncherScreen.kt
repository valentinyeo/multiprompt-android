package dev.multiprompt.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.NewSessionPicker
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.LauncherDestination
import dev.multiprompt.companion.model.LauncherFolderEntry
import dev.multiprompt.companion.model.LauncherScope
import dev.multiprompt.companion.model.MergedGitHubRepo
import dev.multiprompt.companion.model.ProjectCreate
import dev.multiprompt.companion.model.ProjectCreateAction
import dev.multiprompt.companion.model.RecentFolder
import dev.multiprompt.companion.model.availableScopes
import dev.multiprompt.companion.model.collectFolders
import dev.multiprompt.companion.model.createActions
import dev.multiprompt.companion.model.createDestinations
import dev.multiprompt.companion.model.cycleScope
import dev.multiprompt.companion.model.filterGitHubRepos
import dev.multiprompt.companion.model.formatGitHubRepoDetail
import dev.multiprompt.companion.model.mergeGitHubReposWithCheckouts
import dev.multiprompt.companion.model.normalizeGitHubRemoteSlug
import dev.multiprompt.companion.model.repoDestinations
import dev.multiprompt.companion.model.resolveFilter
import kotlinx.coroutines.delay

private const val COLLAPSED_FOLDERS = 6

internal fun isNewSessionShortcut(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown && event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed && event.key == Key.T

internal fun Modifier.newSessionShortcut(onShortcut: () -> Boolean): Modifier =
    onPreviewKeyEvent { event -> isNewSessionShortcut(event) && onShortcut() }

internal fun isOpenInCliShortcut(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown && event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed && event.key == Key.C

internal fun Modifier.openInCliShortcut(onShortcut: () -> Boolean): Modifier =
    onPreviewKeyEvent { event -> isOpenInCliShortcut(event) && onShortcut() }

private data class DestinationChoice(
    val action: ProjectCreateAction,
    val destinations: List<LauncherDestination>,
)

private fun scopeTag(scope: LauncherScope): String = when (scope) {
    LauncherScope.All -> "launcher-scope-all"
    LauncherScope.GitHub -> "launcher-scope-github"
    is LauncherScope.Host -> "launcher-scope-host-${scope.hostId}"
}

private fun scopeLabel(scope: LauncherScope, hosts: List<HostProfile>): String = when (scope) {
    LauncherScope.All -> "All"
    LauncherScope.GitHub -> "GitHub"
    is LauncherScope.Host -> hosts.firstOrNull { it.id == scope.hostId }?.label ?: "Host"
}

private fun repoSlug(entry: MergedGitHubRepo): String = entry.repo.nameWithOwner.trim().lowercase()

private fun repoCloneAction(entry: MergedGitHubRepo): ProjectCreateAction =
    ProjectCreateAction.Clone(ProjectCreate.githubRepoFolderName(entry.repo), ProjectCreate.githubRepoCloneUrl(entry.repo))

private fun destinationLabel(action: ProjectCreateAction, destination: LauncherDestination): String = when {
    destination.checkoutPath != null -> "Open on ${destination.host.label}"
    action is ProjectCreateAction.Clone -> "Clone to ${destination.host.label}"
    else -> "Create on ${destination.host.label}"
}

@Composable
internal fun NewSessionLauncherScreen(
    picker: NewSessionPicker,
    hosts: List<HostProfile>,
    onChooseFolder: (RecentFolder) -> Unit,
    onBrowseHost: (String) -> Unit,
    onCreateProject: (String, String, String?) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedScope by remember { mutableStateOf(picker.initialScope) }
    var showAllFolders by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf<DestinationChoice?>(null) }
    val scopes = remember(hosts, picker.githubRepos) { availableScopes(hosts, picker.githubRepos.isNotEmpty()) }
    val filter = remember(selectedScope, scopes, query, hosts) {
        resolveFilter(selectedScope.takeIf { it in scopes } ?: LauncherScope.All, query, hosts)
    }
    val folders = remember(hosts, picker.recentFolders, picker.allHostProjectDirs, picker.folderSignals, filter) {
        collectFolders(hosts, picker.recentFolders, picker.allHostProjectDirs, filter, picker.folderSignals)
    }
    val merged = remember(hosts, picker.githubRepos, picker.allHostGitRemotes, picker.allHostProjectDirs) {
        mergeGitHubReposWithCheckouts(hosts, picker.githubRepos, picker.allHostGitRemotes, picker.allHostProjectDirs)
    }
    val repos = remember(merged, filter, hosts) {
        filterGitHubRepos(merged, filter).filter { repoDestinations(it, filter, hosts).isNotEmpty() }
    }
    val actions = remember(filter, hosts, picker.allHostProjectDirs, picker.allHostGitRemotes, repos) {
        val listed = repos.map(::repoSlug).toSet()
        createActions(filter, hosts, picker.allHostProjectDirs, picker.allHostGitRemotes)
            .filterNot { it is ProjectCreateAction.Clone && normalizeGitHubRemoteSlug(it.cloneUrl) in listed }
    }
    val duplicates = remember(folders) {
        folders.groupingBy { it.hostId to it.name }.eachCount().filterValues { it > 1 }.keys
    }
    val collapsed = filter.scope == LauncherScope.All && filter.query.isEmpty() && !showAllFolders
    val visibleFolders = if (collapsed) folders.take(COLLAPSED_FOLDERS) else folders

    fun selectScope(scope: LauncherScope) {
        selectedScope = scope
        query = filter.query
    }

    fun openFolder(entry: LauncherFolderEntry) {
        onChooseFolder(RecentFolder(entry.hostId, entry.hostLabel, entry.path))
    }

    fun follow(action: ProjectCreateAction, destination: LauncherDestination) {
        choice = null
        val path = destination.checkoutPath
        if (path != null) {
            onChooseFolder(RecentFolder(destination.host.id, destination.host.label, path))
        } else if (!picker.creatingProject) {
            val (name, cloneUrl) = ProjectCreatePicker.request(action)
            onCreateProject(destination.host.id, name, cloneUrl)
        }
    }

    fun decide(action: ProjectCreateAction, destinations: List<LauncherDestination>) {
        if (destinations.size == 1) follow(action, destinations.single())
        else if (destinations.isNotEmpty()) choice = DestinationChoice(action, destinations)
    }

    fun openRepo(entry: MergedGitHubRepo) = decide(repoCloneAction(entry), repoDestinations(entry, filter, hosts))

    fun create(action: ProjectCreateAction) =
        decide(action, createDestinations(action, filter, hosts, picker.allHostProjectDirs))

    fun submit() {
        val folder = folders.firstOrNull()
        val repo = repos.firstOrNull()
        val action = actions.firstOrNull()
        when {
            folder != null -> openFolder(folder)
            repo != null -> openRepo(repo)
            action != null -> create(action)
        }
    }

    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        delay(120)
        keyboard?.show()
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .onPreviewKeyEvent { event ->
                if (event.key != Key.Tab || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
                    false
                } else {
                    if (event.type == KeyEventType.KeyDown) selectScope(cycleScope(filter.scope, scopes, event.isShiftPressed))
                    true
                }
            },
    ) {
        PickerSearchBar(
            query = query,
            onQueryChange = { query = it },
            onSubmit = ::submit,
            focusRequester = focusRequester,
            placeholder = "Search folders, servers, or GitHub repos",
            onClose = onClose,
        )
        KitRowPills(Modifier.padding(horizontal = 12.dp)) {
            scopes.forEach { scope ->
                KitOptionPill(
                    text = scopeLabel(scope, hosts),
                    selected = scope == filter.scope,
                    onClick = { selectScope(scope) },
                    modifier = Modifier.testTag(scopeTag(scope)),
                )
            }
        }
        if (picker.creatingProject) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().testTag("launcher-busy"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                trackColor = MaterialTheme.colorScheme.surfaceContainer,
            )
        }
        picker.error?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("new-session-folders"),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(actions, key = { ProjectCreatePicker.rowTag(it) }) { action ->
                ProjectCreateRow(action, picker.creatingProject, ::create)
            }
            val scopedHost = (filter.scope as? LauncherScope.Host)?.let { scope -> hosts.firstOrNull { it.id == scope.hostId } }
            val browseHosts = when {
                scopedHost != null -> listOf(scopedHost)
                filter.scope == LauncherScope.All && folders.isEmpty() && repos.isEmpty() -> hosts
                else -> emptyList()
            }
            items(browseHosts, key = { "browse-${it.id}" }) { host ->
                PickerRow(
                    title = "Browse ${host.label} folders",
                    subtitle = "",
                    onClick = { onBrowseHost(host.id) },
                    modifier = Modifier.testTag("launcher-browse-host-${host.id}"),
                )
            }
            if (visibleFolders.isNotEmpty()) {
                item(key = "folders-title") {
                    KitSectionLabel(if (visibleFolders.all { it.isRecent }) "Recent folders" else "Folders")
                }
            }
            items(visibleFolders, key = { "folder-${it.hostId}\n${it.path}" }) { folder ->
                PickerRow(
                    title = folder.name,
                    subtitle = if ((folder.hostId to folder.name) in duplicates) "${folder.hostLabel} · ${folder.path}" else folder.hostLabel,
                    onClick = { openFolder(folder) },
                    modifier = Modifier.testTag("launcher-folder-${folder.hostId}-${folder.path}"),
                )
            }
            if (visibleFolders.size < folders.size) {
                item(key = "folders-all") {
                    PickerRow(
                        title = "Show all ${folders.size} folders",
                        subtitle = "",
                        onClick = { showAllFolders = true },
                        modifier = Modifier.testTag("launcher-show-all-folders"),
                    )
                }
            }
            if (repos.isNotEmpty()) {
                item(key = "github-repos-title") { KitSectionLabel("GitHub repositories") }
            }
            items(repos, key = { "github-${repoSlug(it)}" }) { entry ->
                PickerRow(
                    title = entry.repo.nameWithOwner,
                    subtitle = formatGitHubRepoDetail(entry).takeUnless { it == entry.repo.nameWithOwner }.orEmpty(),
                    onClick = { openRepo(entry) },
                    modifier = Modifier.testTag("launcher-repo-${repoSlug(entry)}"),
                )
            }
            if (actions.isEmpty() && folders.isEmpty() && repos.isEmpty()) {
                item(key = "launcher-empty") {
                    Text(
                        when {
                            hosts.isEmpty() -> "Add a server first."
                            filter.query.isEmpty() -> "No folders here yet. Browse a server to pick one."
                            else -> "Nothing matches. Try another search or scope."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
    choice?.let { open ->
        KitSheet(onDismiss = { choice = null }) {
            Text(open.action.folder, style = Kit.Heading, color = Kit.Text)
            Column(Modifier.testTag("launcher-target-host-sheet").verticalScroll(rememberScrollState())) {
                open.destinations.forEach { destination ->
                    KitListRow(
                        label = destinationLabel(open.action, destination),
                        modifier = Modifier.testTag("launcher-target-host-${destination.host.id}"),
                        enabled = destination.checkoutPath != null || !picker.creatingProject,
                        onClick = { follow(open.action, destination) },
                    )
                }
            }
        }
    }
}
