#!/usr/bin/env bash
set -euo pipefail
revision=bcdacf96c1e29d2c720bd58a9d5d07a34fcb7823
source_dir="$RUNNER_TEMP/multibot-reader-source"
mkdir -p "$source_dir" "$EVIDENCE"
curl -fsSL --retry 3 --retry-all-errors "https://codeload.github.com/valentinyeo/multibot/tar.gz/$revision" | tar xz --strip-components=1 -C "$source_dir"
python3 - "$source_dir/Cargo.toml" <<'PY'
from pathlib import Path
import re, sys
path = Path(sys.argv[1])
source = path.read_text()
source = re.sub(r'members = \[.*?\]', 'members = ["crates/multibot-proto", "crates/multibotd"]', source, count=1, flags=re.S)
path.write_text(source)
PY
cargo build --release --manifest-path "$source_dir/Cargo.toml" -p multibotd
sudo install -d -o verifyssh -g verifyssh /home/verifyssh/.multibot
sudo install -o verifyssh -g verifyssh "$source_dir/target/release/multibotd" /home/verifyssh/.multibot/multibotd.real
sudo install -o verifyssh -g verifyssh tools/multibot-reader/observe.py /home/verifyssh/.multibot/multibotd
sudo install -m 644 -o verifyssh -g verifyssh tools/multibot-reader/fixture.py /home/verifyssh/.multibot/fixture.py
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py seed
printf '%s\n' "$revision" > "$EVIDENCE/multibot-source-sha.txt"
sha256sum /home/verifyssh/.multibot/multibotd.real > "$EVIDENCE/multibot-binary-sha256.txt"
