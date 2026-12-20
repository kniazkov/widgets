#!/usr/bin/env bash
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
# Git Bash installations on Windows commonly expose Python as "python".
if command -v python3 >/dev/null 2>&1 && python3 -c 'import sys; sys.exit(sys.version_info < (3, 9))'; then
    exec python3 scripts/release-local.py "$@"
fi
if command -v python >/dev/null 2>&1 && python -c 'import sys; sys.exit(sys.version_info < (3, 9))'; then
    exec python scripts/release-local.py "$@"
fi
echo "Python 3.9 or later is required." >&2
exit 1
