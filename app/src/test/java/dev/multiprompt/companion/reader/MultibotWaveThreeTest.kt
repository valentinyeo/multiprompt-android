package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.NativeSkills
import dev.multiprompt.companion.skills.SkillSpan
import dev.multiprompt.companion.ssh.FileUpload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotWaveThreeTest {
    private fun session(hostId: String, id: String, agent: String, title: String, archived: Boolean = false): TmuxSession =
        TmuxSession(
            hostId = hostId, name = id, windows = 1, attachedClients = 0, lastActivityEpochSeconds = 0,
            title = title, multibotSessionId = id, multibotAgent = agent, multibotArchived = archived,
        )

    @Test fun capabilityMatrixCoversAllSixAgents(): Unit {
        val agents = listOf("claude", "codex", "antigravity", "pi", "cursor", "shell")
        for (agent in agents) {
            val caps = MultibotOptions.capabilities(agent)
            assertEquals(agent, agent !in listOf("cursor", "shell"), caps.model)
            assertEquals(agent, caps.model, caps.effort)
            assertEquals(agent, caps.effort, caps.maxEffort)
            assertEquals(agent, agent != "shell", caps.permission)
        }
        val claude = MultibotOptions.capabilities("claude")
        assertTrue(claude.model && claude.effort && claude.maxEffort && claude.permission)
        val cursor = MultibotOptions.capabilities("cursor")
        assertFalse(cursor.model || cursor.effort || cursor.maxEffort)
        assertTrue(cursor.permission)
        val shell = MultibotOptions.capabilities("shell")
        assertFalse(shell.model || shell.effort || shell.maxEffort || shell.permission)
    }

    @Test fun carryingOptionsAcrossSwitchesKeepsCompatibleFieldsOnly(): Unit {
        val agents = listOf("claude", "codex", "antigravity", "pi", "cursor", "shell")
        for (target in agents) {
            val caps = MultibotOptions.capabilities(target)
            for (effort in listOf(null, "high", "max")) {
                for (permission in listOf(null, "ask", "auto", "full_access")) {
                    val original = MultibotSessionOptions(model = "opus", effort = effort, permission = permission)
                    val (carried, dropped) = MultibotOptions.carryOptionsTo(target, original)
                    val keepsModel = caps.model && MultibotOptions.modelChoices(target).any { it.id == "opus" }
                    assertEquals(if (keepsModel) "opus" else null, carried.model)
                    assertEquals(if (caps.effort) effort else null, carried.effort)
                    assertEquals(if (caps.permission) permission else null, carried.permission)
                    assertEquals(!caps.effort && effort != null, "Effort" in dropped)
                    assertEquals(
                        !caps.permission && permission != null && permission != "full_access",
                        "Permission" in dropped,
                    )
                }
            }
        }
        val carried = MultibotOptions.carryOptionsTo("cursor", MultibotSessionOptions(model = "opus", effort = "max", permission = "auto"))
        assertEquals(MultibotSessionOptions(permission = "auto"), carried.first)
        assertEquals(listOf("Effort"), carried.second)
    }

    @Test fun permissionStaysProviderDefaultUntilTheUserPicksALevel(): Unit {
        val untouched = MultibotSessionOptions()
        assertTrue(untouched.isEmpty)
        assertNull(untouched.permission)
        assertEquals("Default", MultibotOptions.permissionLabel(untouched))
        assertEquals("Default", MultibotOptions.permissionLabel(MultibotSessionOptions(permission = "future_level")))
        val picked = MultibotOptions.carryOptionsTo("claude", MultibotSessionOptions(permission = "full_access"))
        assertEquals("full_access", picked.first.permission)
        assertTrue(picked.second.isEmpty())
        val carried = MultibotOptions.carryOptionsTo("shell", MultibotSessionOptions(permission = "full_access"))
        assertNull(carried.first.permission)
        assertTrue(carried.second.isEmpty())
        val ask = MultibotOptions.carryOptionsTo("shell", MultibotSessionOptions(permission = "ask"))
        assertNull(ask.first.permission)
        assertEquals(listOf("Permission"), ask.second)
        assertEquals(listOf("Default", "Ask", "Auto", "Full access"), MultibotOptions.permissionChoices.map { it.label })
        assertEquals(listOf(null, "ask", "auto", "full_access"), MultibotOptions.permissionChoices.map { it.value })
        assertEquals(listOf("low", "medium", "high", "max"), MultibotOptions.effortChoices.map { it.value })
        assertEquals(listOf("Ask", "Auto", "Full access"), MultibotOptions.composerPermissionChoices.map { it.label })
        assertEquals(listOf("ask", "auto", "full_access"), MultibotOptions.composerPermissionChoices.map { it.value })
    }

    @Test fun composerSummaryNamesOnlyPickedOptionsForCapableAgents(): Unit {
        assertEquals(emptyList<String>(), MultibotOptions.summary("claude", MultibotSessionOptions()))
        assertEquals(listOf("Opus"), MultibotOptions.summary("claude", MultibotSessionOptions(model = "opus")))
        assertEquals(listOf("Max"), MultibotOptions.summary("claude", MultibotSessionOptions(effort = "max")))
        assertEquals(
            listOf("Sonnet", "High", "Ask"),
            MultibotOptions.summary("claude", MultibotSessionOptions("sonnet", "high", "ask")),
        )
        assertEquals(emptyList<String>(), MultibotOptions.summary("cursor", MultibotSessionOptions("opus", "max")))
        assertEquals(listOf("Full access"), MultibotOptions.summary("cursor", MultibotSessionOptions(permission = "full_access")))
        assertEquals(emptyList<String>(), MultibotOptions.summary("shell", MultibotSessionOptions("opus", "max", "full_access")))
    }

    @Test fun modelChoicesMatchTheDesktopComposerAndDiscoverPiModels(): Unit {
        assertEquals(listOf("Opus", "Sonnet", "Fable"), MultibotOptions.modelChoices("claude").map { it.label })
        assertEquals(listOf("opus", "sonnet", "fable"), MultibotOptions.modelChoices("claude").map { it.id })
        assertTrue(MultibotOptions.modelChoices("claude").contains(MultibotOptions.ModelChoice("Fable", "fable")))
        assertEquals(
            "Fable",
            MultibotOptions.modelLabel("claude", MultibotSessionOptions(model = "fable")),
        )
        assertEquals(
            listOf("gpt-6.1-sol", "gpt-5.4", "gpt-5.3-codex"),
            MultibotOptions.modelChoices("codex").map { it.id },
        )
        assertEquals(
            listOf(
                "gemini-4-neon", "gemini-4-carbon", "gemini-4-argon", "gemini-4-hydrogen", "gemini-3.8-flash",
                "claude-opus-5-5", "claude-sonnet-5-5", "gemini-pro-orchestrator-neon", "gpt-oss-120b-medium",
            ),
            MultibotOptions.modelChoices("antigravity").map { it.id },
        )
        val harnesses = listOf(
            MultibotHarnessChoice("claude", null, "Claude"),
            MultibotHarnessChoice("pi", "pi-35", "Pi 3.5"),
            MultibotHarnessChoice("pi", "pi-5", "Pi 5"),
            MultibotHarnessChoice("pi", null, "Pi"),
        )
        assertEquals(
            listOf("pi-35", "pi-5"),
            MultibotOptions.modelChoices("pi", harnesses).map { it.id },
        )
        assertTrue(MultibotOptions.modelChoices("cursor").isEmpty())
        assertTrue(MultibotOptions.modelChoices("shell").isEmpty())
        assertTrue(MultibotOptions.modelChoices("pi").isEmpty())
    }

    @Test fun nativeSkillDefaultsStayBackwardsCompatible(): Unit {
        assertEquals(NativeSkill("plan", "Enable plan mode"), NativeSkill("plan", "Enable plan mode", "/", "", false))
        assertEquals("/", NativeSkill("plan", "Enable plan mode").trigger)
        assertFalse(NativeSkill("plan", "Enable plan mode").opensInTerminal)
    }

    @Test fun dollarTriggerTokensMatchInsertAndRender(): Unit {
        val skills = listOf(NativeSkill("review", "Review the diff", "${'$'}"), NativeSkill("compact", "Compact context"))
        val token = NativeSkills.token("run ${'$'}review on it", 8)
        assertEquals('$', token!!.trigger)
        assertEquals("rev", token.text)
        assertEquals(4, token.start)
        assertNull(NativeSkills.token("run ${'$'}review", 4))
        val menu = NativeSkills.menu(skills, "rev", '$')
        assertEquals(listOf("review"), menu.map { it.name })
        assertTrue(NativeSkills.menu(skills, "comp", '$').isEmpty())
        val insertion = NativeSkills.insert("run ${'$'}rev on it", skills[0], 8)
        assertEquals("run ${'$'}review on it", insertion.text)
        assertEquals(12, insertion.cursor)
        assertEquals("run /compact now", NativeSkills.insert("run /comp now", skills[1], 8).text)
        assertEquals(listOf(SkillSpan(4, 11, "review")), NativeSkills.spans("run ${'$'}review on", skills))
        assertEquals(emptyList<SkillSpan>(), NativeSkills.spans("/review on", skills))
    }

    @Test fun slashSkillsKeepTheirOriginalBehavior(): Unit {
        val skills = listOf(NativeSkill("compact", "Compact context"))
        val token = NativeSkills.token("/compa", 6)
        assertEquals('/', token!!.trigger)
        assertEquals("compa", token.text)
        assertEquals("/compact ", NativeSkills.insert("", skills[0]))
        assertEquals("/compact world", NativeSkills.insert("hello world", skills[0]))
        assertEquals("/compact world", NativeSkills.insert("/hello world", skills[0], 6).text)
        assertEquals(listOf(SkillSpan(0, 8, "compact")), NativeSkills.spans("/compact x", skills))
        val menu = NativeSkills.menu(skills, "comp")
        assertTrue(menu.first().name == "compact")
        assertEquals('/', NativeSkills.token("cost $5 and /comp", 17)!!.trigger)
        assertNull(NativeSkills.token("a/b", 3))
    }

    @Test fun mentionChatsListMultibotSessionsAcrossHosts(): Unit {
        val hosts = listOf(
            HostProfile(id = "h1", label = "Home", hostname = "home.test", username = "valentin", backend = HostBackend.MULTIBOT),
            HostProfile(id = "h2", label = "Far", hostname = "far.test", username = "valentin", backend = HostBackend.MULTIBOT),
        )
        val sessions = listOf(
            session("h1", "s1", "claude", "Local chat"),
            session("h2", "s2", "codex", "Remote chat"),
            session("h2", "s3", "shell", "Remote shell"),
            session("h2", "s4", "antigravity", "Old remote", archived = true),
        )
        val chats = MultibotMentions.chats(sessions, hosts, session("h1", "s1", "claude", "Local chat"))
        assertEquals(listOf("Local chat", "Remote chat"), chats.map { it.name })
        assertEquals(listOf("h1", "h2"), chats.map { it.hostId })
        assertEquals(listOf("Home", "Far"), chats.map { it.hostLabel })
        val singleHost = MultibotMentions.chats(sessions, hosts.take(1), session("h1", "s1", "claude", "Local chat"))
        assertEquals(listOf(""), singleHost.map { it.hostLabel })
        assertTrue(MultibotMentions.chats(sessions, emptyList(), session("h1", "s1", "claude", "Local chat")).isEmpty())
    }

    @Test fun mentionTargetsResolveDedupeExcludeSelfAndSkipQuotesAndFences(): Unit {
        val hosts = listOf(
            HostProfile(id = "h1", label = "Home", hostname = "home.test", username = "valentin", backend = HostBackend.MULTIBOT),
            HostProfile(id = "h2", label = "Far", hostname = "far.test", username = "valentin", backend = HostBackend.MULTIBOT),
        )
        val chats = MultibotMentions.chats(
            listOf(session("h1", "s1", "claude", "Local chat"), session("h2", "s2", "codex", "Remote chat")),
            hosts,
            session("h1", "s1", "claude", "Local chat"),
        )
        val picks = listOf(MentionChat("Remote chat", "s2", "h2"))
        val target = MultibotMentions.Target("h2", "s2", "Remote chat")
        assertEquals(
            listOf(target),
            MultibotMentions.targets("ask @Remote chat and @Local chat please", picks, chats, "h1", "s1"),
        )
        assertEquals(
            listOf(target),
            MultibotMentions.targets("@Remote chat @Remote chat", picks, chats, "h1", "s1"),
        )
        assertEquals(emptyList<MultibotMentions.Target>(), MultibotMentions.targets("@Local chat", picks, chats, "h1", "s1"))
        assertEquals(
            listOf(target),
            MultibotMentions.targets("> @Remote chat\nand @Remote chat", picks, chats, "h1", "s1"),
        )
        assertEquals(emptyList<MultibotMentions.Target>(), MultibotMentions.targets("> @Remote chat", picks, chats, "h1", "s1"))
        assertEquals(emptyList<MultibotMentions.Target>(), MultibotMentions.targets("```\n@Remote chat\n```", picks, chats, "h1", "s1"))
        assertEquals(
            listOf(target),
            MultibotMentions.targets("```\nquoted\n```\nafter @Remote chat", picks, chats, "h1", "s1"),
        )
        assertEquals(
            listOf(target),
            MultibotMentions.targets("look at @Remote chat{s2} now", emptyList(), chats, "h1", "s1"),
        )
        assertEquals(emptyList<MultibotMentions.Target>(), MultibotMentions.targets("nothing here", picks, chats, "h1", "s1"))
        assertEquals(emptyList<MultibotMentions.Target>(), MultibotMentions.targets("@Remote chat", picks, chats, "h2", "s2"))
    }

    @Test fun uploadsTargetMultibotOwnedStorageOnMultibotHosts(): Unit {
        val legacy = FileUpload.command("chat one", "a.pdf", 10)
        assertTrue(legacy.contains("\$HOME/.multiprompt/uploads/chat_one"))
        assertFalse(legacy.contains(".multibot"))
        val multibot = FileUpload.command("chat one", "a.pdf", 10, FileUpload.MULTIBOT_ROOT)
        assertTrue(multibot.contains("\$HOME/.multibot/uploads/chat_one"))
        assertFalse(multibot.contains(".multiprompt"))
        assertEquals(
            "/home/v/.multibot/uploads/chat_one/1-a.pdf",
            FileUpload.parsePath("/home/v/.multibot/uploads/chat_one/1-a.pdf\n", "a.pdf"),
        )
        assertEquals(".multiprompt", FileUpload.LEGACY_ROOT)
        assertEquals(".multibot", FileUpload.MULTIBOT_ROOT)
    }

    @Test fun multibotOptionsFlowThroughTheReaderState(): Unit {
        val reader = ReaderState()
        assertTrue(reader.multibotOptions.isEmpty)
        assertFalse(MultibotSessionOptions(model = "opus").isEmpty)
    }
}
