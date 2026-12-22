#!/usr/bin/env bash
# Create or reuse a host Python venv with the repository's pinned RNS/LXMF forks.
# Usage: scripts/diagnostics/python-profiling/setup_env.sh [venv_dir]
set -euo pipefail

script_dir=$(cd "$(dirname "$0")" && pwd)
repo_root=$(cd "$script_dir/../../.." && pwd)
venv=${1:-${COLUMBA_PROFILING_VENV:-$HOME/.cache/columba-profiling-venv}}
python="$venv/bin/python"
gradle="$repo_root/rns-backend-py/build.gradle.kts"

read -r rns_sha lxmf_sha expected_rns expected_lxmf <<EOF_PINS
$(python3 - "$gradle" <<'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8").read()
get_sha = lambda repo: re.search(
    rf'git\+https://github\.com/[^\"]*?/{re.escape(repo)}(?:\.git)?@([0-9a-f]{{40}})',
    text,
)
get_cfg = lambda name: re.search(
    rf'buildConfigField\("String", "{name}", "\\"([^\\"]+)\\"', text
)
rns_sha = get_sha("Reticulum")
lxmf_sha = get_sha("LXMF")
rns_ver = get_cfg("PY_RNS_VERSION")
lxmf_ver = get_cfg("PY_LXMF_VERSION")
if not (rns_sha and lxmf_sha and rns_ver and lxmf_ver):
    raise SystemExit("could not read RNS/LXMF pins from build.gradle.kts")
print(
    rns_sha.group(1),
    lxmf_sha.group(1),
    rns_ver.group(1).split()[0],
    lxmf_ver.group(1).split()[0],
)
PY
)
EOF_PINS

verify() {
    "$python" -I - "$expected_rns" "$expected_lxmf" "$rns_sha" "$lxmf_sha" <<'PY'
import sys
import RNS
import LXMF
import json
from importlib.metadata import distribution
expected_rns, expected_lxmf, rns_sha, lxmf_sha = sys.argv[1:]
for name, sha in (("rns", rns_sha), ("lxmf", lxmf_sha)):
    source = json.loads(distribution(name).read_text("direct_url.json") or "{}")
    if source.get("vcs_info", {}).get("commit_id") != sha:
        raise SystemExit(f"Wrong {name} revision, use a new profiling environment")
actual_rns = RNS.__version__
actual_lxmf = getattr(LXMF, "__version__", "")
if actual_rns != expected_rns:
    raise SystemExit(f"RNS version mismatch: expected {expected_rns}, got {actual_rns}")
if actual_lxmf != expected_lxmf:
    raise SystemExit(f"LXMF version mismatch: expected {expected_lxmf}, got {actual_lxmf}")
PY
}

if [[ -x $python ]] && verify >/dev/null 2>&1; then
    echo "Reusing $venv with pinned RNS $expected_rns and LXMF $expected_lxmf"
    exit 0
fi

if [[ -e $venv ]]; then
    echo "Existing environment does not match pins. Supply a new directory." >&2
    exit 1
fi
python3 -m venv "$venv"
"$python" -m pip install --quiet --upgrade pip
"$python" -m pip install --quiet \
    "git+https://github.com/torlando-tech/Reticulum@${rns_sha}" \
    "git+https://github.com/torlando-tech/LXMF@${lxmf_sha}" \
    "cryptography>=42.0.0"
verify
echo "Created $venv with pinned RNS $expected_rns and LXMF $expected_lxmf"
