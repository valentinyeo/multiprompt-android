package dev.multiprompt.companion.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectDirsTest {
    @Test
    fun daemonProjectsBecomeOnePickerList() {
        val listing = ProjectDirs.listing(
            listOf("/home/me/projects/api", "/home/me/projects/web", "/home/me/code/tool", "/home/me/projects/api"),
        )

        assertEquals("/home/me", listing.root)
        assertEquals(listOf("code/tool", "projects/api", "projects/web"), listing.directories.map { it.name })
        assertTrue(listing.directories.all { it.isRepo })
    }

    @Test
    fun singleProjectPutsThePickerInItsParent() {
        val listing = ProjectDirs.listing(listOf("/home/me/projects/api/"))

        assertEquals("/home/me/projects", listing.root)
        assertEquals(listOf(RemoteDirectory("api", isRepo = true)), listing.directories)
    }

    @Test
    fun browsingShowsTheDaemonFoldersUnderThatRoot() {
        val paths = listOf("/home/me/projects/api", "/home/me/projects/web", "/home/me/code/tool")
        val listing = ProjectDirs.browse(paths, "/home/me/projects")

        assertEquals("/home/me/projects", listing.root)
        assertEquals(listOf("api", "web"), listing.directories.map { it.name })
        assertTrue(listing.directories.all { it.isRepo })
    }

    @Test
    fun browsingOneLevelUpShowsIntermediateFoldersBeforeTheProjects() {
        val paths = listOf("/home/me/projects/api/web")
        val listing = ProjectDirs.browse(paths, "/home/me/projects")

        assertEquals(listOf(RemoteDirectory("api", isRepo = false)), listing.directories)
        assertEquals(listOf(RemoteDirectory("web", isRepo = true)), ProjectDirs.browse(paths, "/home/me/projects/api").directories)
    }

    @Test
    fun theProjectsRootItselfIsNotOfferedAsAProject() {
        val listing = ProjectDirs.listing(listOf("/home/me/projects", "/home/me/projects/api"))

        assertEquals("/home/me/projects", listing.root)
        assertEquals(listOf("api"), listing.directories.map { it.name })
    }

    @Test
    fun blankAndRelativePathsDoNotReachThePicker() {
        val listing = ProjectDirs.listing(listOf("", "  ", "relative/dir"))

        assertEquals("/", listing.root)
        assertTrue(listing.directories.isEmpty())
    }

    @Test
    fun parentAndFolderNamesHandleTheRootPath() {
        assertEquals("/home/me/projects", ProjectDirs.parentOf("/home/me/projects/api"))
        assertEquals("/", ProjectDirs.parentOf("/home"))
        assertEquals("/", ProjectDirs.parentOf("/"))
        assertEquals("api", ProjectDirs.folderName("/home/me/projects/api/"))
        assertEquals("/home/me/projects/api", ProjectDirs.parentOf("/home/me/projects/api") + "/api")
    }
}
