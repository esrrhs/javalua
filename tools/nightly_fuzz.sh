#!/bin/sh
# Longer differential campaign. Failures keep their Lua programs; success does not
# weaken the pull-request seed counts. Not a proof of equivalence.
set -eu
cd "$(dirname "$0")/.."
export LC_ALL=C
OUT=reports/fuzz-nightly
mkdir -p "$OUT"
if [ ! -x target/lua53/src/lua ]; then
  sh tools/prepare_reference.sh
fi
rev=$(git rev-parse --short HEAD 2>/dev/null || echo unknown)
{
  echo "commit=$rev"
  echo "started=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "fuzz.seed=1500 fuzz.seeds=${FUZZ_SEEDS:-2500} fuzz.coSeeds=${FUZZ_CO_SEEDS:-800} fuzz.chunkSeeds=${FUZZ_CHUNK_SEEDS:-600}"
  echo "diff.seed=534064 diff.cases=${DIFF_CASES:-2000}"
  echo "backend=java (nonative). The pull-request matrix still runs the shorter corpus on both backends."
} > "$OUT/manifest.txt"

common="./mvnw -B test -Djavalua.requireReference=true -Djavalua.nonative=true -Djavalua.test.mode=java -Djacoco.check.skip=true -Djunit.jupiter.execution.timeout.default=3600s"

fuzz_status=0
python3 tools/run_bounded.py --seconds "${FUZZ_SECONDS:-1500}" -- \
  $common -Dtest=FuzzTest -Dfuzz.seed=1500 \
  -Dfuzz.seeds="${FUZZ_SEEDS:-2500}" \
  -Dfuzz.coSeeds="${FUZZ_CO_SEEDS:-800}" \
  -Dfuzz.chunkSeeds="${FUZZ_CHUNK_SEEDS:-600}" \
  > "$OUT/fuzz.log" 2>&1 || fuzz_status=$?
echo "fuzz=$fuzz_status" >> "$OUT/manifest.txt"

diff_status=0
python3 tools/run_bounded.py --seconds "${DIFF_SECONDS:-1500}" -- \
  $common -Dtest=GeneratedDiffTest -Ddiff.seed=534064 \
  -Ddiff.cases="${DIFF_CASES:-2000}" \
  > "$OUT/generated.log" 2>&1 || diff_status=$?
echo "generated=$diff_status" >> "$OUT/manifest.txt"

mkdir -p "$OUT/fuzz" "$OUT/generated-diff"
if [ -d target/fuzz ]; then
  cp -R target/fuzz/. "$OUT/fuzz/"
fi
if [ -d target/generated-diff ]; then
  cp -R target/generated-diff/. "$OUT/generated-diff/"
fi
find "$OUT/fuzz" "$OUT/generated-diff" -type f \
  \( -name '*.lua' -o -name '*.diff' -o -name '*.out' \) | sort > "$OUT/retained-seeds.txt" || true
echo "finished=$(date -u +%Y-%m-%dT%H:%M:%SZ)" >> "$OUT/manifest.txt"
if [ "$fuzz_status" -ne 0 ] || [ "$diff_status" -ne 0 ]; then
  echo "nightly fuzz failed: fuzz=$fuzz_status generated=$diff_status" >&2
  exit 1
fi
echo "nightly fuzz completed; retained files: $(wc -l < "$OUT/retained-seeds.txt" | tr -d ' ')"
