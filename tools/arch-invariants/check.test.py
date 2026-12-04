from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

CHECK = Path(__file__).with_name("check.py")
ROOT = Path(__file__).resolve().parents[2]
NETWORK_CONFIG = "app/src/main/res/xml/network_security_config.xml"
UI_SCREEN = "app/src/main/java/dev/multiprompt/companion/ui/Screen.kt"
MAIN_SOURCE = "app/src/main/java/dev/multiprompt/companion/Main.kt"
SCRIPTS = ".claude/skills/verify-multiprompt-android/scripts"

VALID_CONFIG = """<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">127.0.0.1</domain>
        <domain includeSubdomains="false">localhost</domain>
    </domain-config>
</network-security-config>
"""

BASE_FILES = {
    "build.gradle.kts": "plugins {\n}\n",
    "app/build.gradle.kts": "dependencies {\n    implementation(libs.unit.test)\n}\n",
    "gradle/libs.versions.toml": '[libraries]\nunit-test = { module = "junit:junit", version.ref = "junit" }\n',
    "gradle.properties": "org.gradle.jvmargs=-Xmx3g\n",
    NETWORK_CONFIG: VALID_CONFIG,
    UI_SCREEN: 'package dev.multiprompt.companion.ui\n\nval label = "screen"\n',
    MAIN_SOURCE: 'package dev.multiprompt.companion\n\nval app = "main"\n',
    f"{SCRIPTS}/cleanup.sh": '#!/usr/bin/env bash\nadb shell run-as "$package" cat shared_prefs/hosts.xml > "$prefs"\n',
}


def run(root):
    return subprocess.run(
        [sys.executable, "-B", str(CHECK), "--root", str(root)],
        capture_output=True,
        text=True,
    )


class ArchInvariantCheckTest(unittest.TestCase):
    def tree(self, overrides):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        for relative, content in {**BASE_FILES, **overrides}.items():
            target = root / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        return root

    def assertViolation(self, overrides, code):
        result = run(self.tree(overrides))
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn(code, result.stderr)

    def assertPasses(self, overrides):
        result = run(self.tree(overrides))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("ARCH_INVARIANTS_OK", result.stdout)

    def test_real_repository_passes(self):
        result = run(ROOT)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("ARCH_INVARIANTS_OK", result.stdout)

    def test_inline_dependency_coordinate_is_rejected(self):
        self.assertViolation(
            {"app/build.gradle.kts": 'dependencies {\n    implementation("junit:junit:4.13.2")\n}\n'},
            "INLINE_DEPENDENCY_COORD",
        )

    def test_forbidden_dependency_framework_is_rejected(self):
        self.assertViolation(
            {"gradle/libs.versions.toml": '[libraries]\nhilt = { module = "com.google.dagger:hilt-android" }\n'},
            "FORBIDDEN_FRAMEWORK",
        )

    def test_forbidden_navigation_library_is_rejected(self):
        self.assertViolation(
            {"build.gradle.kts": 'dependencies {\n    api("navigation-compose")\n}\n'},
            "FORBIDDEN_FRAMEWORK",
        )

    def test_ui_referencing_the_ssh_repository_is_rejected(self):
        self.assertViolation(
            {
                UI_SCREEN: "package dev.multiprompt.companion.ui\n\n"
                "import dev.multiprompt.companion.ssh.SshRepository\n\n"
                "val repository: SshRepository? = null\n"
            },
            "UI_SSH_BOUNDARY",
        )

    def test_password_authentication_is_rejected(self):
        self.assertViolation(
            {MAIN_SOURCE: "package dev.multiprompt.companion\n\nval auth = client.authenticateWithPassword(user, pass)\n"},
            "SECURITY_INVARIANT_VIOLATION",
        )

    def test_embedded_deepgram_key_is_rejected(self):
        self.assertViolation(
            {"app/build.gradle.kts": 'android {\n    buildConfigField("String", "DEEPGRAM_API_KEY", "\\"key\\"")\n}\n'},
            "SECURITY_INVARIANT_VIOLATION",
        )

    def test_cloudflare_service_token_is_rejected(self):
        self.assertViolation(
            {"gradle.properties": "CF_ACCESS_CLIENT_SECRET=abc\n"},
            "SECURITY_INVARIANT_VIOLATION",
        )

    def test_base_cleartext_traffic_is_rejected(self):
        self.assertViolation(
            {
                NETWORK_CONFIG: '<network-security-config>\n'
                '    <base-config cleartextTrafficPermitted="true" />\n'
                "</network-security-config>\n"
            },
            "CLEARTEXT_TRAFFIC_EXPOSED",
        )

    def test_non_loopback_cleartext_domain_is_rejected(self):
        self.assertViolation(
            {
                NETWORK_CONFIG: '<network-security-config>\n'
                '    <base-config cleartextTrafficPermitted="false" />\n'
                '    <domain-config cleartextTrafficPermitted="true">\n'
                '        <domain includeSubdomains="false">example.com</domain>\n'
                "    </domain-config>\n"
                "</network-security-config>\n"
            },
            "CLEARTEXT_TRAFFIC_EXPOSED",
        )

    def test_cleartext_domain_with_subdomains_is_rejected(self):
        self.assertViolation(
            {
                NETWORK_CONFIG: '<network-security-config>\n'
                '    <base-config cleartextTrafficPermitted="false" />\n'
                '    <domain-config cleartextTrafficPermitted="true">\n'
                '        <domain includeSubdomains="true">localhost</domain>\n'
                "    </domain-config>\n"
                "</network-security-config>\n"
            },
            "CLEARTEXT_TRAFFIC_EXPOSED",
        )

    def test_missing_network_security_config_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for relative, content in BASE_FILES.items():
                if relative == NETWORK_CONFIG:
                    continue
                target = root / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(content, encoding="utf-8")
            result = run(root)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("CLEARTEXT_TRAFFIC_EXPOSED", result.stderr)

    def test_injecting_into_shared_prefs_is_rejected(self):
        self.assertViolation(
            {
                f"{SCRIPTS}/inject.sh": '#!/usr/bin/env bash\n'
                'adb shell run-as "$package" sh -c "cat /tmp/key > shared_prefs/encrypted_secrets.xml"\n'
            },
            "SECRET_INJECTION_BYPASS",
        )

    def test_copying_a_secret_into_shared_prefs_is_rejected(self):
        self.assertViolation(
            {
                f"{SCRIPTS}/inject.py": 'import subprocess\n\n'
                'subprocess.run(["adb", "shell", "run-as", "dev.multiprompt.companion", '
                '"cp", "/tmp/key", "shared_prefs/encrypted_secrets.xml"])\n'
            },
            "SECRET_INJECTION_BYPASS",
        )

    def test_reading_shared_prefs_for_evidence_passes(self):
        self.assertPasses(
            {
                f"{SCRIPTS}/evidence.sh": '#!/usr/bin/env bash\n'
                'adb exec-out run-as "$package" cat shared_prefs/account_layout.xml > "$EVIDENCE/prefs.xml"\n'
            }
        )


if __name__ == "__main__":
    unittest.main()
