# Performance measurement notes (iter/seven-items)

These notes record a **measurement-only** pass. They are not a timing gate and
do not change production sources.

## Policy

* Capture host load / memory with the harness environment block.
* Prefer alternating baseline A/B on an otherwise idle machine before any engine
  change.
* If A/B fork medians disagree materially, or load is high, **make no engine
  change**. Allocation byte/iteration stability alone is not enough to ship a
  speculative optimization.
* Never encode wall-time thresholds in CI. The existing
  `Performance harness correctness` job remains smoke/plumbing only.

## Shared-box observation (Asia/Shanghai)

On 2026-12-08 around 21:33–21:34 Asia/Shanghai, two alternating non-smoke
baselines (`--forks 2 --warmup 5 --warmup-ms 500 --samples 5 --n 5000 --batch 2`)
were recorded under loadavg ≈ 1.8–2.2 (5-minute ≈ 3.6) with ≈4.5 GiB MemAvailable.
Fork-median spreads between the two runs were large enough on `strings` (and
non-trivial on several other cases) that a hotspot change would not be
attributable. Prior same-day load spikes above 10 made earlier timings even less
usable.

Conclusion for this iteration: **keep the existing harness; do not guess an
engine optimization**. Re-run on a quiet dedicated host before proposing code
changes. Raw JSON evidence stays local under `/tmp` (or `target/`) and is not
committed.
