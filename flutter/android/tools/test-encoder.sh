#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_JAR:?Set ANDROID_JAR to the Android SDK platform jar (API 29+)}"
: "${D8_JAR:?Set D8_JAR to build-tools lib/d8.jar}"
serial=${1:?Pass the device serial}
hz=${2:?Pass the active refresh rate}
[[ $hz =~ ^[0-9]+([.][0-9]+)?$ ]] || exit 2
tmp=$(mktemp -d)
device=(adb -s "$serial")
remote=/data/local/tmp/rd-encoder-${tmp##*.}
trap 'rm -rf "$tmp"' EXIT
kotlinc -classpath "$ANDROID_JAR:${KOTLIN_STDLIB:?Set KOTLIN_STDLIB to kotlin-stdlib 2.1 jar}" -jvm-target 1.8 -language-version 2.2 -no-stdlib -d "$tmp/probe.jar" \
    ../app/src/main/kotlin/com/carriez/flutter_hbb/SurfaceEncoder.kt EncoderProbe.kt
java -cp "$D8_JAR" com.android.tools.r8.D8 --min-api 29 --lib "$ANDROID_JAR" --output "$tmp/test.jar" "$tmp/probe.jar" "$KOTLIN_STDLIB"
"${device[@]}" shell mkdir "$remote"
trap '"${device[@]}" shell rm -r "$remote"; rm -rf "$tmp"' EXIT
"${device[@]}" push "$tmp/test.jar" "$remote/"
"${device[@]}" shell "CLASSPATH=$remote/test.jar app_process / com.carriez.flutter_hbb.EncoderProbeKt $remote ${hz}"
for codec in avc hevc; do
    for edge in 1280 1920; do
        file=$edge.$codec
        "${device[@]}" pull "$remote/$file" "$tmp/"
        ffmpeg -v error -xerror -i "$tmp/$file" -f null -
        ffprobe -v error -count_frames -show_entries stream=codec_name,width,height,nb_read_frames -of csv "$tmp/$file"
    done
done
