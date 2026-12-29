package dev.multiprompt.companion.reader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotSecretsTest {
    private val body = "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6"
    private val dollar = "$"

    private fun key(prefix: String, suffix: String) = prefix + suffix

    private fun found(text: String) = detectPastedSecrets(text).secrets.map { it.name to it.value }

    private fun staged(text: String) = (parseSecretSlashCommand(text) as SecretSlashCommand.Stage).secret

    @Test fun stageSecretsWireCarriesValuesButPrintedFormNeverDoes() {
        val request = MultibotProtocol.Request.StageSecrets(
            "r1",
            listOf(SecretInput("API_KEY", value = "plain-secret-value"), SecretInput("DB", opRef = "op://vault/db/password")),
        )
        val wire = JSONObject(MultibotProtocol.encodeRequest(request))
        assertEquals(setOf("op", "request_id", "secrets"), wire.keys().asSequence().toSet())
        assertEquals("stage_secrets", wire.getString("op"))
        assertEquals("r1", wire.getString("request_id"))
        val value = wire.getJSONArray("secrets").getJSONObject(0)
        val reference = wire.getJSONArray("secrets").getJSONObject(1)
        assertEquals("plain-secret-value", value.getString("value"))
        assertFalse(value.has("op_ref"))
        assertEquals("op://vault/db/password", reference.getString("op_ref"))
        assertFalse(reference.has("value"))
        for (printed in listOf(request.toString(), request.secrets.toString())) {
            assertFalse(printed, "plain-secret-value" in printed)
            assertTrue(printed, "API_KEY" in printed)
        }
        assertTrue("<redacted>" in request.secrets.first().toString())
    }

    @Test fun secretsStagedDecodes() {
        val event = MultibotProtocol.decodeEvent(
            """{"event":"secrets_staged","request_id":"r1","references":[{"name":"API_KEY","path":"/home/u/API_KEY-1.secret","expires_at_ms":9}]}""",
        )
        assertEquals(
            MultibotProtocol.Event.SecretsStaged("r1", listOf(StagedSecretRef("API_KEY", "/home/u/API_KEY-1.secret", 9))),
            event,
        )
    }

    @Test fun namesAndReferencesRejectPathsAndShellInput() {
        for (name in listOf("A", "api-key_2", "x".repeat(64))) assertTrue(name, isValidSecretName(name))
        for (name in listOf("", "../up", "a b", "a/b", "a.b", "ключ", "x".repeat(65))) assertFalse(name, isValidSecretName(name))
        for (reference in listOf("op://vault/item/field", "op://v-1/i_2/section/f.3")) assertTrue(reference, isValidOpRef(reference))
        for (reference in listOf(
            "op://vault/item", "op://vault//field", "op://a/b/c/d/e", "op://my vault/item/field",
            "op://vault/item/$dollar(id)", "op://vault/item/a;b", "op://vault/item/a\nb", "https://vault/item/field",
            "op://vault/item/" + "x".repeat(512),
        )) assertFalse(reference, isValidOpRef(reference))
    }

    @Test fun everyKnownKeyShapeIsTakenOutOfTheText() {
        val jwt = listOf(
            key("ey", "JhbGciOiJIUzI1NiJ9"), key("ey", "JzdWIiOiIxMjM0NTY3ODkwIn0"), "dozjgNryP4J3jVmNHl0w5N_XgL0n3I9P",
        ).joinToString(".")
        for ((value, name) in listOf(
            key("sk-", "ant-api03-$body") to "ANTHROPIC_API_KEY",
            key("sk-", "proj-$body") to "OPENAI_API_KEY",
            key("sk-", "or-$body") to "OPENROUTER_API_KEY",
            key("sk-", body) to "OPENAI_API_KEY",
            key("gh", "p_$body") to "GITHUB_TOKEN",
            key("gh", "o_$body") to "GITHUB_TOKEN",
            key("gh", "u_$body") to "GITHUB_TOKEN",
            key("gh", "s_$body") to "GITHUB_TOKEN",
            key("github_", "pat_$body") to "GITHUB_TOKEN",
            key("xo", "xb-$body") to "SLACK_TOKEN",
            key("xo", "xp-$body") to "SLACK_TOKEN",
            key("xo", "xa-$body") to "SLACK_TOKEN",
            key("xa", "pp-$body") to "SLACK_TOKEN",
            key("AI", "za${body}xyz") to "GOOGLE_API_KEY",
            key("AK", "IAQ7Z2M4N8P1R5T9V3") to "AWS_ACCESS_KEY_ID",
            key("sk_", "live_$body") to "STRIPE_SECRET_KEY",
            key("rk_", "live_$body") to "STRIPE_RESTRICTED_KEY",
            key("wh", "sec_$body") to "STRIPE_WEBHOOK_SECRET",
            jwt to "JWT_TOKEN",
        )) {
            val alone = detectPastedSecrets(value)
            assertEquals(name, "", alone.cleanedText)
            assertEquals(listOf(DetectedSecret(name, value, DetectedSecretKind.RawKey)), alone.secrets)
            assertEquals("Use $name, then deploy.", detectPastedSecrets("Use $value, then deploy.").cleanedText)
        }
    }

    @Test fun anEnvBlockKeepsOnlyItsHarmlessLines() {
        val openai = key("sk-", "proj-$body")
        val database = key("postgres://app:", "hunter22@db/prod")
        val harmless = "# prod\nNODE_ENV=production\nPORT=3000\nVITE_API_TOKEN=$body\nNEXT_PUBLIC_KEY=$body\n"
        val scan = detectPastedSecrets(
            harmless + "export OPENAI_API_KEY=$openai\nDB_PASSWORD=\"correct horse battery\"\n" +
                "DATABASE_URL=$database\nSTRIPE_KEY=op://prod/stripe/key\n",
        )
        assertEquals(harmless, scan.cleanedText)
        assertEquals(
            listOf(
                DetectedSecret("OPENAI_API_KEY", openai, DetectedSecretKind.EnvAssignment),
                DetectedSecret("DB_PASSWORD", "correct horse battery", DetectedSecretKind.EnvAssignment),
                DetectedSecret("DATABASE_URL", database, DetectedSecretKind.EnvAssignment),
                DetectedSecret("STRIPE_KEY", "op://prod/stripe/key", DetectedSecretKind.OnePasswordRef),
            ),
            scan.secrets,
        )
    }

    @Test fun placeholdersPublicValuesAndCodeAreLeftAlone() {
        for (text in listOf(
            "PUBLIC_TOKEN=$body", "NUXT_PUBLIC_API_KEY=$body", "STRIPE_PUBLISHABLE_KEY=" + key("pk_", "test_$body"),
            "HOST=server-with-a-long-name.internal", "PATH=/usr/local/bin:/usr/bin", "API_KEY=changeme",
            "API_KEY=your_key_here", "API_KEY=<paste-key-here>", "API_KEY=xxxxxxxxxxxx", "API_TOKEN=true",
            "API_TOKEN=1234567890", "API_TOKEN=short1", "OPENAI_API_KEY=sk-...", "OPENAI_API_KEY=$dollar{OPENAI_API_KEY}",
            "SSH_KEY_PATH=/home/me/.ssh/id_ed25519", "AUTH_URL=https://auth.internal/login",
            "GIT_COMMIT=9f8e7d6c5b4a39281706f5e4d3c2b1a098765432", "const token = await getToken();",
            "token=getTokenFromRequest(req)", "SESSION_TOKEN=getTokenFromRequest(req)",
            "task-management-system-for-teams-2026", "the sk-loading-indicator-wrapper-element class",
            "Read op://not-a-reference please", "Just a normal sentence, with nothing in it.", "",
        )) assertEquals(SecretPasteScan(text, emptyList()), detectPastedSecrets(text))
    }

    @Test fun secretsInsideCommandsUrlsAndJsonAreFound() {
        val google = key("AI", "za${body}xyz")
        val anthropic = key("sk-", "ant-$body")
        assertEquals(listOf("GOOGLE_API_KEY" to google), found("curl https://api.test/v1?key=$google"))
        assertEquals(listOf("ANTHROPIC_API_KEY" to anthropic), found("""{"apiKey":"$anthropic"}"""))
        assertEquals("DEPLOY_TOKEN ./deploy.sh", detectPastedSecrets("DEPLOY_TOKEN=s3cretvalue ./deploy.sh").cleanedText)
        assertEquals(listOf("STRIPE_KEY" to "op://prod/stripe/key"), found("Use op://prod/stripe/key."))
    }

    @Test fun sameNameGetsASuffixAndRepeatsCollapse() {
        val first = key("sk-", "proj-1$body")
        val second = key("sk-", "proj-2$body")
        val scan = detectPastedSecrets("a $first b $second c $first")
        assertEquals("a OPENAI_API_KEY b OPENAI_API_KEY_2 c OPENAI_API_KEY", scan.cleanedText)
        assertEquals(2, scan.secrets.size)
    }

    @Test fun unicodeAndWindowsLineEndsSurvive() {
        val scan = detectPastedSecrets("Grüße 🚀\r\nAPI_KEY=s3cretvalue\r\nweiter")
        assertEquals("Grüße 🚀\r\nweiter", scan.cleanedText)
        assertEquals("s3cretvalue", scan.secrets.single().value)
        assertFalse("s3cretvalue" in scan.toString())
    }

    @Test fun masksShowFourCharactersAtMost() {
        assertEquals("••••1234", maskSecretValue("abcdefgh1234"))
        assertEquals("••••5678", maskSecretValue("12345678"))
        for (short in listOf("", "1", "1234567")) assertEquals("••••", maskSecretValue(short))
        assertEquals("••••üüüü", maskSecretValue("ééééüüüü"))
    }

    @Test fun secretCommandAcceptsValuesAndReferences() {
        for ((text, expected) in listOf(
            "/secret API_KEY=abc" to Triple("API_KEY", "abc", "API_KEY ••••"),
            "/secret export API_KEY=abc" to Triple("API_KEY", "abc", "API_KEY ••••"),
            "  /secret DB = \"my pass word\" " to Triple("DB", "my pass word", "DB ••••word"),
            "/secret STRIPE op://prod/stripe/key" to Triple("STRIPE", "op://prod/stripe/key", "STRIPE (1Password)"),
            "/secret STRIPE=op://prod/stripe/key" to Triple("STRIPE", "op://prod/stripe/key", "STRIPE (1Password)"),
            "/secret op://prod/stripe/api-key" to Triple("STRIPE_API_KEY", "op://prod/stripe/api-key", "STRIPE_API_KEY (1Password)"),
        )) {
            val secret = staged(text)
            assertEquals(text, expected, Triple(secret.name, secret.value, secret.maskedLabel()))
            assertNotEquals(secret.toInput().value == null, secret.toInput().opRef == null)
        }
        assertTrue(staged("/secret SSH=-----BEGIN KEY-----\nabc\n-----END KEY-----").value.endsWith("-----END KEY-----"))
    }

    @Test fun malformedSecretCommandsAreFlaggedAndOtherTextIsNot() {
        for (text in listOf(
            "/secret", "/secret ", "/secret abc123", "/secret NAME value", "/secret NAME=", "/secret NAME=\"\"",
            "/secret bad name=value", "/secret NAME op://vault/item with space/field", "/secret NAME=op://vault/item",
            "/secret NAME=value\nplease deploy", "/secret=NAME",
        )) assertEquals(text, SecretSlashCommand.Invalid, parseSecretSlashCommand(text))
        for (text in listOf("/secrets", "/secret-scan now", "/secret/path", "say /secret A=b", "")) {
            assertNull(text, parseSecretSlashCommand(text))
        }
    }

    @Test fun draftsNeverStoreSecretCommands() {
        assertNull(storableComposerDraft("/secret API_KEY=abc"))
        assertNull(storableComposerDraft("  /secret "))
        assertNull(storableComposerDraft(" "))
        assertEquals("one\ntwo", storableComposerDraft("one\n/secret API_KEY=abc\ntwo"))
        assertEquals("/secrets stay\n", storableComposerDraft("/secrets stay\n"))
    }

    @Test fun promptLineNamesTheFile() {
        assertEquals(
            "[Secret API_KEY stored privately at /home/u/K.secret (expires in 24h) — read from that file instead of printing it]",
            stagedSecretPromptLine(StagedSecretRef("API_KEY", "/home/u/K.secret", 1)),
        )
    }
}
