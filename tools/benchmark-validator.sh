#!/bin/sh
set -eu

cd "$(dirname "$0")/.."
root=${VALIDATOR_BENCHMARK_ROOT:-"$PWD/build/validator-benchmark"}
prepared="$root/continue-inputs"
inputs=${VALIDATOR_BENCHMARK_INPUTS:-"$prepared"}
area_inputs=${VALIDATOR_BENCHMARK_AREA_INPUTS:-"$root/area-inputs"}
reference_input=${VALIDATOR_BENCHMARK_REFERENCE_INPUTS:-"$inputs/reference-integrity-2.4"}
export LC_ALL=C TZ=UTC
export JAVA_OPTS="-Xms256m -Xmx2g -XX:+UseG1GC"
unset JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS INTERLIS_VALIDATOR_OPTS
# Keep timeouts outside the validator and use the same limit for every lane.
timeout_seconds=300

write_manifest() (
    cd "$1"
    find . -type f | sort | while IFS= read -r file; do
        shasum -a 256 "$file"
    done
)

prepare() {
    source_dir=${1:-"$root/inputs"}
    [ ! -e "$prepared" ] || { printf 'Inputs already frozen in %s\n' "$prepared" >&2; exit 2; }
    mkdir -p "$root"
    temporary=$(mktemp -d "$root/continue-inputs.XXXXXX")
    trap 'rm -rf "$temporary"' EXIT
    for workload in so-buildings so-geology; do
        mkdir "$temporary/$workload"
        cp -pR "$source_dir/$workload/data.xtf" "$source_dir/$workload/models" "$temporary/$workload/"
    done
    mkdir -p "$temporary/geometry/models"
    cp -pR "$source_dir/fff-ag/models/." "$temporary/geometry/models/"
    # Keep the first 1000 areas, all their reference targets and the metadata basket.
    fff="$source_dir/fff-ag/data.xtf"
    awk '
        /^<Fruchtfolgeflaechen_LV95_V1.Geobasisdaten.Fruchtfolgeflaeche TID=/ && ++areas <= 1000 {
            if (!match($0, /<Qualitaet_FFF REF="[^"]+"/)) exit 1
            print substr($0, RSTART + 20, RLENGTH - 21)
        }
        END { if (areas < 1000) exit 1 }
    ' "$fff" > "$temporary/quality-ids"
    awk '
        NR == FNR { targets[$0] = 1; next }
        /^<Fruchtfolgeflaechen_LV95_V1.Geobasisdaten.Qualitaet_kantonal TID=/ {
            match($0, / TID="[^"]+"/)
            if (!targets[substr($0, RSTART + 6, RLENGTH - 7)]) next
        }
        /^<Fruchtfolgeflaechen_LV95_V1.Geobasisdaten.Fruchtfolgeflaeche TID=/ && ++areas > 1000 { next }
        { print }
    ' "$temporary/quality-ids" "$fff" > "$temporary/geometry/fff-ag.xtf"
    rm "$temporary/quality-ids"
    fixture=interlis-validator-cli/src/test/resources/geometry/area-radius-23
    cp "$fixture/AreaBoundaryRadius.ili" "$temporary/geometry/models/"
    cp "$fixture/opposite-signed-radii.xtf" "$temporary/geometry/area.xtf"
    cat > "$temporary/geometry/models/INTERLIS_ext.ili" <<'MODEL'
INTERLIS 2.3;
CONTRACTED TYPE MODEL INTERLIS_ext (en) AT "http://www.interlis.ch/models" VERSION "2016-05-30" =
  FUNCTION areAreas3(Objects: OBJECTS OF ANYCLASS; SurfaceBag: TEXT; SurfaceAttr: TEXT): BOOLEAN;
END INTERLIS_ext.
MODEL
    sed -e 's/AreaBoundaryRadius/SurfaceArcBoundary/g' -e 's/^MODEL /CONTRACTED MODEL /' \
        -e 's/^  DOMAIN/  IMPORTS INTERLIS_ext;\
  DOMAIN/' \
        -e 's/shape : AREA/shape : SURFACE/' \
        -e 's/^    END Object;/      SET CONSTRAINT INTERLIS_ext.areAreas3(ALL, UNDEFINED, "shape");\
    END Object;/' \
        "$fixture/AreaBoundaryRadius.ili" > "$temporary/geometry/models/SurfaceArcBoundary.ili"
    sed 's/AreaBoundaryRadius/SurfaceArcBoundary/g' "$fixture/opposite-signed-radii.xtf" \
        > "$temporary/geometry/surface.xtf"
    for version in 23 24; do
        model=Scalar$version
        directory="$temporary/scalar-$version"
        mkdir -p "$directory/models"
        cat > "$directory/models/$model.ili" <<MODEL
INTERLIS 2.${version#2};
MODEL $model (en) AT "https://example.org/validator-benchmark" VERSION "1" =
  TOPIC Data =
    STRUCTURE Detail =
      delta : MANDATORY -1000.00 .. 1000.00;
      label : MANDATORY TEXT*40;
    END Detail;
    CLASS Target =
      label : MANDATORY TEXT*40;
    END Target;
    CLASS Item =
      sample : MANDATORY 1.00 .. 1000000.00;
      enabled : MANDATORY BOOLEAN;
      choice : MANDATORY (light, dark(red, blue));
      label : MANDATORY TEXT*40;
      details : LIST {2} OF Detail;
      UNIQUE sample;
    END Item;
    ASSOCIATION Link =
      target -- {1} Target;
      items -- {0..*} Item;
    END Link;
  END Data;
END $model.
MODEL
        awk -v model="$model" -v version="$version" '
                BEGIN {
                    print "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    tag = version == 23 ? model ".Data." : ""
                    basket = version == 23 ? model ".Data" : "Data"
                    namespace = "http://www.interlis.ch/"
                    if (version == 23) {
                        print "<TRANSFER xmlns=\"" namespace "INTERLIS2.3\">"
                        print "<HEADERSECTION VERSION=\"2.3\" SENDER=\"benchmark\"><MODELS><MODEL NAME=\"" model "\" VERSION=\"1\" URI=\"https://example.org/validator-benchmark\"/></MODELS></HEADERSECTION>"
                        print "<DATASECTION>"
                    } else {
                        print "<i:transfer xmlns:i=\"" namespace "xtf/2.4/INTERLIS\" xmlns=\"" namespace "xtf/2.4/" model "\">"
                        print "<i:headersection><i:models><i:model>" model "</i:model></i:models><i:sender>benchmark</i:sender></i:headersection>"
                        print "<i:datasection>"
                    }
                    bid = version == 23 ? "BID" : "i:bid"
                    tid = version == 23 ? "TID" : "i:tid"
                    ref = version == 23 ? "REF" : "i:ref"
                    for (b = 1; b <= 3; b++) {
                        print "<" basket " " bid "=\"basket-" b "\">"
                        for (t = 1; t <= 12; t++)
                            print "<" tag "Target " tid "=\"target-" b "-" t "\"><label>Target " t "</label></" tag "Target>"
                        for (i = 1; i <= 20000; i++) {
                            n = (b - 1) * 20000 + i
                            number = n ".00"
                            enabled = i % 2 ? "true" : "false"
                            choice = i % 3 ? "dark.red" : "light"
                            printf "<%sItem %s=\"item-%d\"><sample>%s</sample><enabled>%s</enabled><choice>%s</choice><label>Measurement &amp; notes %d</label><details>", tag, tid, n, number, enabled, choice, n
                            for (d = 1; d <= 2; d++) {
                                if (d == 2 && version == 24) printf "</details><details>"
                                printf "<%sDetail><delta>%d.25</delta><label>Detail %d</label></%sDetail>", tag, i % 1000, d, tag
                            }
                            printf "</details><target %s=\"target-%d-%d\"/></%sItem>\n", ref, b, i % 12 + 1, tag
                        }
                        print "</" basket ">"
                    }
                    print (version == 23 ? "</DATASECTION></TRANSFER>" : "</i:datasection></i:transfer>")
                }
        ' > "$directory/valid.xtf"
    done
    sh tools/verification/prepare-validator-dataset.sh "$temporary"
    write_manifest "$temporary" > "$prepared.sha256"
    mv "$temporary" "$prepared"
    trap - EXIT
}

measure() {
    lane=$1
    executable=$2
    revision=$3
    sample="$output/$workload-$backend/$pair-$lane"
    mkdir -p "$sample/temp" || exit 1
    directory="$inputs/$workload"
    case $workload in
        reference-integrity-2.4) directory="$reference_input" ;;
        area-23|area-24|without-gaps-24|fff-ag-complete) directory="$area_inputs/$workload" ;;
    esac
    set -- --offline --repository "$directory/models" --storage "$backend" --json --max-diagnostics 16
    if [ "$backend" != memory ]; then set -- "$@" --temp-dir "$sample/temp"; fi
    case $workload in
        scalar-*) set -- "$@" "$directory/valid.xtf" ;;
        geometry)
            set -- "$@" --model Fruchtfolgeflaechen_LV95_V1 --model Fruchtfolgeflaechen_LV03_V1 \
                --model AreaBoundaryRadius --model SurfaceArcBoundary \
                "$directory/fff-ag.xtf" "$directory/area.xtf" "$directory/surface.xtf" ;;
        reference-integrity-2.4) set -- "$@" "$directory/sector-east.xtf" "$directory/sector-west.xtf" ;;
        *) set -- "$@" "$directory/data.xtf" ;;
    esac
    printf '%s\n' "$executable" "$@" > "$sample/command.txt"
    exit_code=0
    if [ -n "${VALIDATOR_BENCHMARK_PROCESS:-}" ]; then
        "$VALIDATOR_BENCHMARK_PROCESS" "$sample" "$timeout_seconds" "$executable" "$@" \
            > "$sample/report.json" 2> "$sample/stderr.log" || exit_code=$?
    else
        # The launcher execs Java. Keep the alarm and RSS measurement on that process.
        set -- perl -e 'alarm shift; exec @ARGV or die $!' "$timeout_seconds" "$executable" "$@"
        if [ "$os" = Darwin ]; then
            /usr/bin/time -lp -o "$sample/time.txt" "$@" \
                > "$sample/report.json" 2> "$sample/stderr.log" || exit_code=$?
        else
            /usr/bin/time -f 'real %e\nrss_kib %M' -o "$sample/time.txt" "$@" \
                > "$sample/report.json" 2> "$sample/stderr.log" || exit_code=$?
        fi
    fi
    if [ "$os" = Darwin ] && [ -z "${VALIDATOR_BENCHMARK_PROCESS:-}" ]; then
        rss=$(awk '/maximum resident set size$/ { print $1 }' "$sample/time.txt")
    else
        rss=$(awk '/^rss_kib / { printf "%.0f\n", $2 * 1024 }' "$sample/time.txt")
    fi
    elapsed=$(awk '/^real / { print $2 }' "$sample/time.txt")
    cleaned=true
    if ! rmdir "$sample/temp"; then cleaned=false; fi
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
        "$workload" "$backend" "$pair" "$lane" "$revision" "$elapsed" "$rss" "$exit_code" "$cleaned" \
        "$expected_exit" "$expected_objects" 0 "$input_variant" >> "$output/timing.tsv"
}

verify_manifest() (
    manifest="$1.sha256"
    cd "$1"
    [ -z "$(find . -type l -print)" ] || exit 1
    files=$(find . -type f -print | sort)
    expected=$(sed 's/^[^ ]*  //' "$manifest")
    if [ "$files" != "$expected" ]; then
        printf 'Input file set differs from the frozen manifest\n' >&2
        exit 1
    fi
    shasum -c "$manifest"
)

cell() {
    if [ "${list_cells:-}" = yes ]; then
        printf '%s/%s ' "$1" "$2"
        return
    fi
    case " $target_cells " in *" $1/$2 "*) ;; *) return ;; esac
    workload=$1 backend=$2 expected_objects=$3 expected_exit=${4:-0} input_variant=${5:-}
    printf '%s / %s\n' "$workload" "$backend" >&2
    for pair in $(seq "$pairs"); do
        if [ "$((pair % 2))" = 1 ]; then
            measure B "$baseline" "$baseline_sha"
            measure C "$candidate" "$candidate_sha"
        else
            measure C "$candidate" "$candidate_sha"
            measure B "$baseline" "$baseline_sha"
        fi
    done
}

targeted() {
    [ "$#" -ge 5 ] || usage_error 'targeted requires two worktrees, an output name, 4 or 20 pairs, and at least one cell'
    baseline_tree=$(cd "$1" && pwd -P)
    candidate_tree=$(cd "$2" && pwd -P)
    [ "$baseline_tree" != "$candidate_tree" ] || usage_error 'Specify two separate worktrees'
    case $3 in
        ''|.|..|*[!a-zA-Z0-9._-]*) usage_error 'Specify a fresh output directory name without a path' ;;
    esac
    output="$root/$3"
    case $4 in
        4) scored_pairs=4 pairs=5 ;;
        20) scored_pairs=20 pairs=22 ;;
        *) usage_error 'targeted requires 4 or 20 scored pairs' ;;
    esac
    shift 4
    target_cells=$(select_cells "$@")
    for tree in "$baseline_tree" "$candidate_tree"; do
        if [ -n "$(git -C "$tree" status --porcelain)" ]; then
            printf 'Paired measurements require a clean worktree: %s\n' "$tree" >&2
            exit 1
        fi
    done
    baseline_sha=$(git -C "$baseline_tree" rev-parse HEAD)
    candidate_sha=$(git -C "$candidate_tree" rev-parse HEAD)
    launcher=interlis-validator-cli/build/install/interlis-validator/bin/interlis-validator
    baseline="$baseline_tree/$launcher"
    candidate="$candidate_tree/$launcher"
    for install in "$baseline" "$candidate"; do
        [ -x "$install" ] || usage_error "Build the validator installation first: $install"
    done
    [ -x /usr/bin/time ]
    [ -x "${JAVA_HOME:?Set JAVA_HOME to Java 25}/bin/java" ]
    mkdir -p "$root"
    mkdir "$output"

    os=$(uname -s)
    {
        date -u +'%Y-%m-%dT%H:%M:%SZ'
        uname -a
        if [ "$os" = Darwin ]; then
            sw_vers
            sysctl hw.model machdep.cpu.brand_string hw.logicalcpu hw.memsize
            pmset -g batt
            vm_stat
        fi
        printf 'Baseline: %s (%s)\nCandidate: %s (%s)\nJAVA_OPTS=%s\nTimeout: %ss\nTemp roots: %s\n' \
            "$baseline_sha" "$baseline_tree" "$candidate_sha" "$candidate_tree" "$JAVA_OPTS" "$timeout_seconds" "$output"
        if [ -n "${VALIDATOR_BENCHMARK_PROCESS:-}" ]; then
            shasum -a 256 "$VALIDATOR_BENCHMARK_PROCESS"
        fi
        shasum -a 256 tools/benchmark-validator.sh tools/verification/ValidatorBenchmarkProbe.java
        "$JAVA_HOME/bin/java" -XshowSettings:properties -version 2>&1 \
            | awk '/java.home =|java.runtime.version =|java.vendor =|vm version/'
        printf 'Scored pairs: %s\nWarmup pairs: %s\n' "$scored_pairs" "$((pairs - scored_pairs))"
    } > "$output/environment.txt"
    for target in $target_cells; do
        printf '%s\n' "$target"
        case $target in
            reference-integrity-2.4/*)
                check_inputs=$(dirname "$reference_input") check_log=reference-inputs-check.txt ;;
            area-23/*|area-24/*|without-gaps-24/*|fff-ag-complete/*)
                check_inputs=$area_inputs check_log=area-inputs-check.txt ;;
            *) check_inputs=$inputs check_log=inputs-check.txt ;;
        esac
        [ -f "$output/$check_log" ] || verify_manifest "$check_inputs" > "$output/$check_log"
    done > "$output/cells.txt"
    for lane in B C; do
        install=$baseline
        if [ "$lane" = C ]; then install=$candidate; fi
        (cd "${install%/bin/interlis-validator}" && shasum -a 256 bin/interlis-validator lib/*.jar) \
            > "$output/artifacts-$lane.sha256"
    done
    printf 'workload\tbackend\tpair\tlane\tcommit\tseconds\trss_bytes\texit\tcleaned\texpected_exit\texpected_objects\texpected_violations\tinput_variant\n' \
        > "$output/timing.tsv"
    dataset_cells
    area_cells

    "$JAVA_HOME/bin/java" -cp "${candidate%/bin/interlis-validator}/lib/*" \
        tools/verification/ValidatorBenchmarkProbe.java reports "$output" > "$output/runs.tsv"
    "$JAVA_HOME/bin/java" -cp "${candidate%/bin/interlis-validator}/lib/*" \
        tools/verification/ValidatorBenchmarkProbe.java targeted-pairs "$output/runs.tsv" "$scored_pairs" "$output/cells.txt" \
        > "$output/results.md"
}

select_cells() (
    if [ "$#" -eq 0 ]; then
        printf '%s\n' 'Select at least one workload/backend ID' >&2
        exit 2
    fi
    available=$(list_cells=yes; dataset_cells; area_cells)
    chosen=
    for target do
        case $target in
            ''|*[!a-z0-9/.-]*) printf 'Invalid workload/backend: %s\n' "$target" >&2; exit 2 ;;
        esac
        case " $available " in
            *" $target "*) ;;
            *) printf 'Unknown workload/backend: %s\n' "$target" >&2; exit 2 ;;
        esac
        case " $chosen " in
            *" $target "*) printf 'Duplicate workload/backend: %s\n' "$target" >&2; exit 2 ;;
        esac
        chosen="$chosen $target"
    done
    printf '%s\n' "$chosen"
)

dataset_cells() {
    for backend in memory mvstore file-pool; do
        cell scalar-23 "$backend" 60036
        cell scalar-24 "$backend" 60036
        cell geometry "$backend" 2005
    done
    for backend in mvstore file-pool; do
        cell so-buildings "$backend" 112210
        cell so-geology "$backend" 15195
    done
    for backend in memory mvstore file-pool; do
        cell unique-four-23 "$backend" 50000
    done
    for backend in memory mvstore; do
        cell unique-text-23 "$backend" 50000
        cell unique-composite-24 "$backend" 50000
    done
    for backend in memory mvstore file-pool; do
        cell reference-integrity-2.4 "$backend" 13200
    done
}

area_cells() {
    for backend in memory mvstore; do
        cell area-23 "$backend" 1315
        cell area-24 "$backend" 1327
        cell without-gaps-24 "$backend" 1315
    done
    for backend in mvstore file-pool; do
        cell fff-ag-complete "$backend" 19123
    done
}

usage() {
    cat <<'HELP'
Usage:
  tools/benchmark-validator.sh prepare [REAL_INPUTS]
  tools/benchmark-validator.sh targeted BASELINE_TREE CANDIDATE_TREE OUTPUT_NAME 4|20 WORKLOAD/BACKEND...

Set VALIDATOR_BENCHMARK_ROOT to an absolute output directory (default: build/validator-benchmark).
prepare reads local downloads from REAL_INPUTS (default: ROOT/inputs) and writes new frozen
inputs and a SHA-256 manifest. Use tools/prepare-validator-benchmark.sh to download real data.
targeted requires Java 25 (JAVA_HOME), two clean worktrees with :interlis-validator-cli:installDist,
and Perl, time and shasum. It validates offline and writes timing, RSS, reports and statistics
under ROOT/OUTPUT_NAME. This directory must be new.

Set the absolute directories VALIDATOR_BENCHMARK_INPUTS (default: ROOT/continue-inputs),
VALIDATOR_BENCHMARK_AREA_INPUTS (default: ROOT/area-inputs) and
VALIDATOR_BENCHMARK_REFERENCE_INPUTS (default: INPUTS/reference-integrity-2.4) to reuse
prepared data. The reference option points to the case directory inside a manifest-pinned tree.
HELP
    printf '\nAvailable cells:\n'
    (list_cells=yes; dataset_cells; area_cells) | tr ' ' '\n' | sed '/^$/d'
}

usage_error() {
    printf '%s\n' "$1" >&2
    usage >&2
    exit 2
}

case ${1:-} in
    -h|--help) [ "$#" -eq 1 ] || usage_error 'Unexpected arguments after help'; usage ;;
    prepare)
        shift
        [ "$#" -le 1 ] || usage_error 'prepare accepts at most one input directory'
        prepare "$@" ;;
    targeted) shift; targeted "$@" ;;
    *) usage_error "Unknown operation: ${1:-<none>}" ;;
esac
