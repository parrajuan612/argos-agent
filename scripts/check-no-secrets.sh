#!/usr/bin/env bash
# Falla si el repo versiona llaves o secretos (SDD §0.5 y §11).
set -euo pipefail
cd "$(dirname "$0")/.."
status=0
if git ls-files | grep -Ei '\.(jks|keystore|p12|pk8|pem|key)$|(^|/)(keystore|signing)\.properties$'; then
  echo "✘ Hay archivos de llaves versionados (arriba)." >&2
  status=1
fi
if git grep -nIE -e '-----BEGIN ([A-Z]+ )?PRIVATE KEY-----' -- . ':!scripts/check-no-secrets.sh'; then
  echo "✘ Hay llaves privadas en el código (arriba)." >&2
  status=1
fi
[[ $status -eq 0 ]] && echo "✔ Sin llaves ni secretos versionados."
exit $status
