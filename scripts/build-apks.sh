#!/usr/bin/env bash
set -euo pipefail

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

framework="${DUMB_APPS_FRAMEWORK_JAR:-${ARGON_FRAMEWORK_JAR:-}}"
output="${DUMB_APPS_OUT_DIR:-$root/out/apks}"
modules_csv="launcher,settings,phone,contacts,messages,calendar,clock,calculator,files,camera,browser,installer,ime,push,systemui"
gradle_args=()

while [[ $# -gt 0 ]]; do
    case "$1" in
        --framework) framework="$2"; shift 2 ;;
        --out) output="$2"; shift 2 ;;
        --modules) modules_csv="$2"; shift 2 ;;
        --offline) gradle_args+=("--offline"); shift ;;
        *) gradle_args+=("$1"); shift ;;
    esac
done

IFS=',' read -r -a modules <<< "$modules_csv"
needs_systemui=0
tasks=()
for module in "${modules[@]}"; do
    tasks+=(":$module:assembleRelease")
    if [[ "$module" == "systemui" ]]; then
        needs_systemui=1
    fi
done

if [[ "$needs_systemui" -eq 1 ]]; then
    if [[ -z "$framework" || ! -r "$framework" ]]; then
        printf 'Missing readable framework classes.jar for :systemui: %s\n' "$framework" >&2
        printf 'Pass --framework <path> or omit systemui via --modules.\n' >&2
        exit 1
    fi
    gradle_args+=("-PargonFrameworkJar=$framework")
fi

"$root/gradlew" -p "$root" "${tasks[@]}" "${gradle_args[@]}"

mkdir -p -- "$output"
for module in "${modules[@]}"; do
    install -m 0644 \
        "$root/$module/build/outputs/apk/release/$module-release-unsigned.apk" \
        "$output/$module.apk"
done
