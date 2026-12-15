#!/bin/bash
# Compiles the pure-Kotlin core together with the self-tests (src/selftest) using a standalone kotlinc and runs
# every `*SelfTest.kt` main(). Usage: KOTLINC=/path/to/kotlinc tools/run-selftests.sh
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KOTLINC="${KOTLINC:-kotlinc}"
OUT="$(mktemp -d)"
"$KOTLINC" -nowarn -jvm-target 17 -d "$OUT/st" "$ROOT/core/src/main/kotlin" "$ROOT/core/src/selftest/kotlin"
cp -r "$ROOT/core/src/main/resources/." "$OUT/st/" 2>/dev/null || true
STDLIB="$(dirname "$(readlink -f "$(which "$KOTLINC")")")/../lib/kotlin-stdlib.jar"
fail=0
for f in $(grep -rl "fun main" "$ROOT/core/src/selftest/kotlin"); do
  pkg=$(grep -m1 '^package ' "$f" | awk '{print $2}')
  cls=$(basename "$f" .kt)
  echo "== $pkg.${cls}Kt"
  java -cp "$OUT/st:$STDLIB" "$pkg.${cls}Kt" || fail=1
done
exit $fail
