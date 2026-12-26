#!/usr/bin/env bash
# Execute only the version gate, with a local substitute for the runs API.
# Canned API answers: this shows what the gate does with them, not how GitHub
# orders or counts runs.
set -euo pipefail
cd "$(dirname "$0")/.."
workflow=.github/workflows/release.yml
gate=$(sed -n '/^      - name: Check release order and set the version$/,/^      - uses:/s/^          //p' "$workflow" |
    sed -n '/^set -euo pipefail/,$p')
[[ -n "$gate" ]]
# The gate is the build job's first step, so any rerun of that job repeats it.
build=$(sed -n '/^  build:$/,/^  [a-z]/p' "$workflow")
[[ $(grep -m1 -E '^      - (name|uses|run):' <<<"$build") == "      - name: Check release order and set the version" ]]
grep -Fxq "    if: github.run_attempt == '1'" <(sed -n '/^  sign:/,$p' "$workflow")
tmp=$(mktemp -d .version-test.XXXXXX)
trap 'rm -rf "$tmp"' EXIT
export GITHUB_ENV="$tmp/env" GITHUB_REPOSITORY=example/app

gh() {
    [[ "$*" == "api repos/example/app/actions/workflows/release.yml/runs?per_page=1" ]] || return 1
    printf '%s\n' "$history"
    # The body would be accepted: only the exit code says the call failed.
    [[ -z "${gh_fails:-}" ]]
}
export -f gh

# check <run number> <attempt> <first listed run> <expected> [total count] [run ID]
# A raw API answer in $raw replaces the one built from the arguments.
check() {
    local run=$1 attempt=$2 latest=$3 expected=$4
    export history=${raw:-"{\"total_count\":${5:-$latest},\"workflow_runs\":[{\"id\":$latest,\"run_number\":$latest}]}"}
    : > "$GITHUB_ENV"
    if GITHUB_RUN_NUMBER=$run GITHUB_RUN_ID=${6:-$run} GITHUB_RUN_ATTEMPT=$attempt bash -c "$gate"; then
        [[ "$expected" != reject && $(cat "$GITHUB_ENV") == "ENCLOS_VERSION_CODE=$expected" ]]
    else
        [[ "$expected" == reject && ! -s "$GITHUB_ENV" ]]
    fi
}

check 41 1 41 1041
check 41 2 41 reject
check 42 1 42 1042
check 41 1 42 reject   # queued out of order
check 41 3 42 reject
check 42 1 42 reject 41  # missing history
check 42 1 42 reject 43  # listed first, but a newer run exists
check 42 1 42 reject 42 99  # wrong run ID
check 42 1 null reject
check 2099999000 1 2099999000 2100000000
check 2099999001 1 2099999001 reject
# Run numbers and attempts that are not plain positive integers
check 0 1 0 reject
check 042 1 42 reject
check 12345678901 1 12345678901 reject
check '' 1 42 reject
check 42 '' 42 reject
check 42 01 42 reject
check '42 ' 1 42 reject
# Unusable API answers
gh_fails=1 check 42 1 42 reject
raw='{"total_count":42,"workflow_runs":[]}' check 42 1 42 reject
raw='{"workflow_runs":[{"id":42,"run_number":42}]}' check 42 1 42 reject
raw='not json' check 42 1 42 reject
raw='{"total_count":"42","workflow_runs":[{"id":42,"run_number":"42"}]}' check 42 1 42 reject
echo "Release version checks passed"
