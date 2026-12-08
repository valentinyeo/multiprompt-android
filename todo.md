# MBRU-427 Cohere Transcribe 2 voice engine

## Feature playbook steps
1. Trace the affected subsystem. done: dictation/, account/, ui settings + reader dictation entry points read
2. architect for the shape. done: VoiceProvider + CohereKey + CohereTranscribe pure helpers, DualEngine DeepgramDictation, VoiceSettingsSheet
3. Throughput checkpoint
   - Blocking first steps: dictation core API (VoiceProvider/CohereKey/CohereTranscribe) before dependents
   - Independent workstreams: dictation core, account client, DeepgramDictation, UI, ViewModel wiring are disjoint files
   - Shared mutable state: none; one owner per file
   - Smallest safe decomposition: two waves (core+account, then dictation+ui+viewmodel)
4. Delegate code-writing to subagents with file scope and success criteria. done wave 1 (A core, B account), wave 2 (C dictation, D ui, E viewmodel+auth)
5. Verify on the matching surface: JVM unit tests, Compose UI test, CI on PR head, release manifest
6. Rebase into small ordered commits
7. interrogate: skip: no contested design, Desktop is the authoritative reference
8. Opening a PR

## Gates before PR
- todo: delete brief.txt
- todo: node tools/strip-comments.mjs --check
- todo: python3 tools/kit-controls/check.py
- todo: python3 tools/arch-invariants/check.py
- todo: python3 .claude/skills/formal-verify-sync/scripts/check_invariants.py
- todo: node .github/scripts/pstack-verifier/coverage.cjs check
- todo: node tools/release-notes/notes.mjs --pr-title "MBRU-427: Add Cohere Transcribe 2 voice engine option in Settings"
- todo: ship-ready-check --repo <worktree>
- todo: git push + gh pr create (exact title), report PR number/URL/HEAD SHA
