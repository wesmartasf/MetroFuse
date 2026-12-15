#!/usr/bin/env bash
# Build only the unsigned IPA (no tests, no simulator), keep the Mac awake,
# fast (unoptimized) by default; RELEASE=1 builds the optimized release version.
# and save the full output to logs/. On failure, print the important lines.
set -uo pipefail

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root_dir"

if ! command -v xcodebuild &>/dev/null; then
  echo "Error: xcodebuild is not available (requires macOS with Xcode)." >&2
  exit 1
fi

mkdir -p logs
log="$root_dir/logs/ipa-$(date +%Y%m%d-%H%M%S).log"
ln -sf "$(basename "$log")" logs/ipa-latest.log
started=$(date +%s)

# caffeinate keeps the Mac from sleeping while the build runs.
awake=()
command -v caffeinate &>/dev/null && awake=(caffeinate -i)

run_step() {
  local title="$1"
  shift
  echo "==> $title" | tee -a "$log"
  ${awake[@]+"${awake[@]}"} "$@" 2>&1 | tee -a "$log"
  return "${PIPESTATUS[0]}"
}

summary() {
  echo
  echo "---------------- errors ----------------"
  grep -n -E "^e: |error:|What went wrong|FAILURE|BUILD FAILED|ARCHIVE FAILED|OutOfMemoryError|Java heap space|Exception:" -A 6 "$log" \
    | grep -v '^\s*at ' | head -80
  echo "----------------------------------------"
}

# The release link (whole-program optimization) needs more than the 4 GB that
# gradle.properties allows. Use about 70% of this Mac's RAM, at least 4 GB,
# unless HEAP is set (e.g. make ipa HEAP=6g).
ram_gb=$(( $(sysctl -n hw.memsize 2>/dev/null || echo 8589934592) / 1073741824 ))
heap="${HEAP:-$(( ram_gb * 7 / 10 > 4 ? ram_gb * 7 / 10 : 4 ))g}"
echo "Mac RAM: ${ram_gb} GB, build memory: ${heap}" | tee -a "$log"
jvm_args="-Xmx${heap} -XX:MaxMetaspaceSize=1g -XX:+UseParallelGC -Dfile.encoding=UTF-8"

if [[ "${RELEASE:-}" == 1 ]]; then
  kind="release (optimized, slow)"
  link_task=":shared:linkReleaseFrameworkIosArm64"
  ipa_args=(--ipa)
else
  kind="debug (unoptimized, fast)"
  link_task=":shared:linkDebugFrameworkIosArm64"
  ipa_args=(--ipa --fast)
  export METROFUSE_DEBUG=false
fi
echo "Build type: ${kind}" | tee -a "$log"

status=0
run_step "Step 1/2: Kotlin framework (iosArm64)" \
  ./gradlew "$link_task" --stacktrace "-Dorg.gradle.jvmargs=${jvm_args}" || status=$?

if [[ $status -eq 0 ]]; then
  run_step "Step 2/2: Xcode archive and unsigned IPA" ./scripts/build_ios.sh "${ipa_args[@]}" || status=$?
fi

elapsed=$(( $(date +%s) - started ))
printf '\nTook %dm %ds. Full log: %s\n' $((elapsed / 60)) $((elapsed % 60)) "$log"

if [[ $status -ne 0 ]]; then
  summary
  if grep -q -E "OutOfMemoryError|Java heap space" "$log"; then
    echo "Out of memory. Close other apps, or give the Mac more RAM, then retry (e.g. make ipa HEAP=$(( ram_gb * 8 / 10 ))g)."
  fi
  echo "Build failed. Send logs/ipa-latest.log (open -R logs/ipa-latest.log shows it in Finder)."
  exit "$status"
fi

echo "IPA ready: $root_dir/dist/MetroFuse.ipa"
