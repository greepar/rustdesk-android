#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
serial=${1:?Pass the Pixel 3 serial}
lib=${2:?Pass the absolute path of the ARM64 FFmpeg build directory}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
aarch64-linux-android29-clang -I"$lib" Nv12Probe.c \
    "$lib/libavcodec/libavcodec.a" "$lib/libavutil/libavutil.a" \
    -lmediandk -landroid -llog -lm -ldl -o "$tmp/probe"
device=(adb -s "$serial")
remote=/data/local/tmp/rd-nv12-${tmp##*.}
"${device[@]}" shell mkdir "$remote"
trap '"${device[@]}" shell rm -r "$remote"; rm -rf "$tmp"' EXIT
"${device[@]}" push "$tmp/probe" "$remote/"
"${device[@]}" shell chmod 700 "$remote/probe"
for name in h264 hevc; do
    encoder=avc
    if [ "$name" = hevc ]; then encoder=hevc; fi
    "${device[@]}" shell "timeout 12 $remote/probe ${name}_mediacodec c2.qti.$encoder.encoder > $remote/video.$name"
    "${device[@]}" pull "$remote/video.$name" "$tmp/"
    ffmpeg -v error -i "$tmp/video.$name" -frames:v 1 -pix_fmt gray -f rawvideo "$tmp/$name.y"
    python3 - "$tmp/$name.y" <<'PY'
import sys
from pathlib import Path
pixels = Path(sys.argv[1]).read_bytes()
assert len(pixels) == 1080 * 2160
wrong = sum((v < 128) != (i % 1080 < 544) for i, v in enumerate(pixels))
print(wrong, "incorrect of", len(pixels))
assert wrong == 0
PY
done
