from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ElementTree

DEFAULT_ROOT = Path(__file__).resolve().parents[2]
GRADLE_FILES = ("build.gradle.kts", "app/build.gradle.kts")
VERSION_CATALOG = "gradle/libs.versions.toml"
GRADLE_PROPERTIES = "gradle.properties"
UI_ROOT = "app/src/main/java/dev/multiprompt/companion/ui"
MAIN_ROOT = "app/src/main/java"
NETWORK_CONFIG = "app/src/main/res/xml/network_security_config.xml"
SCRIPT_ROOT = ".claude/skills/verify-multiprompt-android/scripts"
LOOPBACK_HOSTS = {"127.0.0.1", "localhost"}
PASSWORD_AUTH = "authenticateWithPassword"
SSH_REPOSITORY = "SshRepository"

CONFIGURATIONS = (
    "implementation",
    "api",
    "testImplementation",
    "androidTestImplementation",
    "debugImplementation",
    "releaseImplementation",
    "ksp",
    "kapt",
    "compileOnly",
    "runtimeOnly",
)
INLINE_COORDINATE = re.compile(
    r"(?<![\w.])(" + "|".join(CONFIGURATIONS) + r")\s*\(\s*[\"']([^\"'\n]+)[\"']"
)
FORBIDDEN_FRAMEWORK = re.compile(
    r"\b(?:dagger|hilt|koin|navigation-compose|navigation-fragment)\b", re.IGNORECASE
)
SECRET_NAME = re.compile(r"(?:DEEPGRAM|CF_ACCESS_CLIENT_SECRET)", re.IGNORECASE)
RUN_AS = re.compile(r"\brun-as\b")
WRITE_INDICATOR = re.compile(
    r"(?:^|[\s\"'(\\])(?:cp|mv|install|dd|tee|mkdir|touch|ln|set|push)(?=[\s\"'()\\]|$)|>>?"
)


def text_of(path):
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def existing(root, relatives):
    return [relative for relative in relatives if (root / relative).is_file()]


def kotlin_sources(root, relative):
    folder = root / relative
    if not folder.is_dir():
        return []
    return sorted(folder.rglob("*.kt"))


def reported(code, relative, number=None):
    return f"{code} {relative}" + (f":{number}" if number else "")


def inline_coordinate_errors(root):
    found = []
    for relative in existing(root, GRADLE_FILES):
        for number, line in enumerate(text_of(root / relative).splitlines(), 1):
            for match in INLINE_COORDINATE.finditer(line):
                coordinate = match.group(2)
                if coordinate.startswith(":") or coordinate.count(":") < 2:
                    continue
                found.append(reported("INLINE_DEPENDENCY_COORD", relative, number))
    return found


def forbidden_framework_errors(root):
    found = []
    for relative in existing(root, (VERSION_CATALOG,) + GRADLE_FILES):
        for number, line in enumerate(text_of(root / relative).splitlines(), 1):
            if FORBIDDEN_FRAMEWORK.search(line):
                found.append(reported("FORBIDDEN_FRAMEWORK", relative, number))
    return found


def ui_ssh_boundary_errors(root):
    found = []
    for path in kotlin_sources(root, UI_ROOT):
        relative = path.relative_to(root).as_posix()
        for number, line in enumerate(text_of(path).splitlines(), 1):
            if SSH_REPOSITORY in line:
                found.append(reported("UI_SSH_BOUNDARY", relative, number))
    return found


def security_invariant_errors(root):
    found = []
    for path in kotlin_sources(root, MAIN_ROOT):
        relative = path.relative_to(root).as_posix()
        for number, line in enumerate(text_of(path).splitlines(), 1):
            if PASSWORD_AUTH in line:
                found.append(reported("SECURITY_INVARIANT_VIOLATION", relative, number))
    for relative in existing(root, GRADLE_FILES + (GRADLE_PROPERTIES,)):
        for number, line in enumerate(text_of(root / relative).splitlines(), 1):
            if SECRET_NAME.search(line):
                found.append(reported("SECURITY_INVARIANT_VIOLATION", relative, number))
    return found


def cleartext_errors(root):
    path = root / NETWORK_CONFIG
    if not path.is_file():
        return [reported("CLEARTEXT_TRAFFIC_EXPOSED", NETWORK_CONFIG)]
    try:
        document = ElementTree.fromstring(text_of(path))
    except ElementTree.ParseError:
        return [reported("CLEARTEXT_TRAFFIC_EXPOSED", NETWORK_CONFIG)]
    found = []
    base = document.find("base-config")
    if base is None or base.get("cleartextTrafficPermitted") != "false":
        found.append(reported("CLEARTEXT_TRAFFIC_EXPOSED", NETWORK_CONFIG))
    for index, config in enumerate(document.findall("domain-config")):
        if config.get("cleartextTrafficPermitted") != "true":
            continue
        allowed = [
            child
            for child in config
            if child.tag == "domain"
            and child.get("includeSubdomains") == "false"
            and (child.text or "").strip() in LOOPBACK_HOSTS
        ]
        if len(allowed) != len(list(config)):
            found.append(f"{reported('CLEARTEXT_TRAFFIC_EXPOSED', NETWORK_CONFIG)} domain-config {index}")
    return found


def script_sources(root):
    folder = root / SCRIPT_ROOT
    if not folder.is_dir():
        return []
    return sorted(path for path in folder.rglob("*") if path.suffix in (".sh", ".py"))


def writes_into_shared_prefs(text):
    index = text.find("shared_prefs")
    if index < 0:
        return False
    return bool(WRITE_INDICATOR.search(text[:index]))


def secret_injection_errors(root):
    found = []
    for path in script_sources(root):
        relative = path.relative_to(root).as_posix()
        for number, line in enumerate(text_of(path).splitlines(), 1):
            if RUN_AS.search(line) and writes_into_shared_prefs(line):
                found.append(reported("SECRET_INJECTION_BYPASS", relative, number))
    return found


def violations(root):
    return [
        *inline_coordinate_errors(root),
        *forbidden_framework_errors(root),
        *ui_ssh_boundary_errors(root),
        *security_invariant_errors(root),
        *cleartext_errors(root),
        *secret_injection_errors(root),
    ]


def root_argument(argv):
    if "--root" in argv:
        index = argv.index("--root")
        if index + 1 >= len(argv):
            raise SystemExit("--root needs a directory")
        return Path(argv[index + 1]).resolve()
    return DEFAULT_ROOT


def main(argv):
    found = violations(root_argument(argv))
    if found:
        for item in found:
            print(item, file=sys.stderr)
        return 1
    print("ARCH_INVARIANTS_OK")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
