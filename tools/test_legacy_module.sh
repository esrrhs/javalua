#!/bin/sh
# Differential gate for luaL_register / luaL_openlib / luaL_pushmodule.
set -eu
cd "$(dirname "$0")/.."
export LC_ALL=C
if [ ! -x target/lua53/src/lua ]; then
  sh tools/prepare_reference.sh
fi
sh native/build.sh
sh tools/prepare_legacy_module.sh
REPORT=reports/legacy-module/latest
XML=TEST-com.github.esrrhs.javalua.LegacyModuleCompatibilityIT.xml
mkdir -p "$REPORT"
rm -f "target/surefire-reports/$XML" "$REPORT/$XML" "$REPORT/tests.log"
status=0
LUA53_BIN="$PWD/target/lua53-compat/src/lua" \
  python3 tools/run_bounded.py --seconds "${LEGACY_MODULE_SECONDS:-180}" -- \
  ./mvnw -B -Dtest=LegacyModuleCompatibilityIT -Djacoco.skip=true test \
  > "$REPORT/tests.log" 2>&1 || status=$?
if [ -f "target/surefire-reports/$XML" ]; then
  mv "target/surefire-reports/$XML" "$REPORT/$XML"
fi
if [ "$status" -ne 0 ]; then
  printf 'Legacy module tests failed (exit=%s); see %s\n' "$status" "$REPORT" >&2
  exit "$status"
fi
python3 tools/check_legacy_gate.py "$REPORT/$XML"
printf 'Legacy module logs/reports: %s\n' "$REPORT"
