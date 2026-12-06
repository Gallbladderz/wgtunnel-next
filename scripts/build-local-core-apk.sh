#!/usr/bin/env bash
set -euo pipefail

flavor=standalone
build_type=debug
aar_type=debug
app_task=StandaloneDebug
runtime_classpath=standaloneDebugRuntimeClasspath
native_task=Debug
if [[ ${1:-} == --next-release ]]; then
    flavor=next
    build_type=release
    aar_type=release
    app_task=NextRelease
    runtime_classpath=nextReleaseRuntimeClasspath
    native_task=Release
    shift
elif [[ ${1:-} == --geo-candidate ]]; then
    flavor=fdroid
    build_type=geoCandidate
    aar_type=release
    app_task=FdroidGeoCandidate
    runtime_classpath=fdroidGeoCandidateRuntimeClasspath
    native_task=Release
    shift
fi

if [[ $# -lt 1 || $# -gt 2 ]]; then
    printf 'Usage: bash %s [--geo-candidate|--next-release] <linux-workspace> [apk-export-directory]\n' "$0" >&2
    exit 2
fi

workspace=$(cd -- "$1" && pwd -P)
script_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
case "$(findmnt -n -o FSTYPE --target "$workspace")" in
    ext4|xfs|btrfs) ;;
    *) printf 'Use a workspace on a Linux filesystem: %s\n' "$workspace" >&2; exit 1 ;;
esac
export JAVA_HOME="${JAVA_HOME:-$HOME/.local/opt/wgtunnel-temurin-21}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
gradle_options=()
if [[ ${WG_GRADLE_OFFLINE:-0} == 1 ]]; then
    gradle_options+=(--offline)
fi
if [[ $flavor == next ]]; then
    read -r expected_core < "$workspace/android/core-revision.txt"
    if [[ $(git -C "$workspace/core" rev-parse HEAD) != "$expected_core" ]]; then
        printf 'Core HEAD must match android/core-revision.txt (%s).\n' "$expected_core" >&2
        exit 1
    fi
fi
log_dir="${WG_BUILD_LOG_DIR:-$workspace/build-logs}"
mkdir -p -- "$log_dir"
log_dir=$(cd -- "$log_dir" && pwd -P)

(
    cd -- "$workspace/core"
    git rev-parse HEAD
    ./gradlew :parser:build :backend:bundleAndroidMainAar \
        :backend-android-jni:"assemble$native_task" :hevtunnel:"assemble$native_task" \
        --console=plain "${gradle_options[@]}"
) 2>&1 | tee "$log_dir/core-android.log"

(
    cd -- "$workspace/android"
    git rev-parse HEAD
    ./gradlew --include-build ../core :app:dependencyInsight \
        --configuration "$runtime_classpath" \
        --dependency com.wgtunnel --console=plain "${gradle_options[@]}"
) 2>&1 | tee "$log_dir/local-core-dependencies.log"

for module in backend backend-android-jni hevtunnel parser; do
    grep -Eq "^com\.wgtunnel:$module:[^ ]+ -> project ':core:$module'$" \
        "$log_dir/local-core-dependencies.log" || {
        printf 'Gradle did not prove local substitution for %s.\n' "$module" >&2
        exit 1
    }
done

android_tasks=(":app:assemble$app_task")
if [[ $build_type == debug ]]; then
    android_tasks+=(:app:testStandaloneDebugUnitTest :logcatter:testDebugUnitTest :networkmonitor:testDebugUnitTest)
fi
(
    cd -- "$workspace/android"
    ./gradlew --include-build ../core "${android_tasks[@]}" --continue --console=plain "${gradle_options[@]}"
) 2>&1 | tee "$log_dir/android-local-core.log"

apk_dir="$workspace/android/app/build/outputs/apk/$flavor/$build_type"
python3 "$script_dir/verify-local-core-apk.py" "$workspace" \
    "$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-objcopy" \
    "$apk_dir" "$aar_type" \
    | tee "$log_dir/apk-native-verification.log"

if [[ $# == 2 ]]; then
    mkdir -p -- "$2"
    apks=("$apk_dir/"*.apk)
    for apk in "${apks[@]}"; do
        if [[ -e "$2/${apk##*/}" ]]; then
            printf 'Output already exists: %s\n' "$2/${apk##*/}" >&2
            exit 1
        fi
    done
    cp -- "${apks[@]}" "$2/"
    (cd -- "$2" && sha256sum -- "${apks[@]##*/}")
fi
