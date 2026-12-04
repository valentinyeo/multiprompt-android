# CLAUDE.md

- Hypertask board: 14063.
- Never run local Gradle, Android builds, or emulators on this VPS; all builds, tests, and lint run on GitHub Actions.
- Ship via pull requests (`fast-pr`); start commit and PR titles with `MBRU-N: ...` and add `tools/release-notes/titles/MBRU-N.txt`.
- Zero code comments. Before committing, run `node tools/strip-comments.mjs --check`, `python3 -B tools/kit-controls/check.py`, and `python3 -B tools/arch-invariants/check.py`.
