#!/usr/bin/env bash
# Run from the repo root on a Linux C/C++ host after build.py and model staging.
set -euo pipefail
if (( $# == 0 )); then
    echo "Usage: bash scripts/speech/alternatives/tstt-abi/test.sh MODEL.tstt [...]" >&2
    exit 2
fi
src=build/alternatives/tstt/src/src
cpp=common-jni/src/main/cpp
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
flags=(-O2 -pthread -DTSTT_COHERE -I"$src")
ldflags=()
if [[ "${SANITIZE:-0}" == 1 ]]; then
    flags+=(-fsanitize=address,undefined -fno-sanitize-recover=all -fno-omit-frame-pointer -fno-pie)
    ldflags+=(-no-pie)
fi
for unit in frontend model dispatch threads kernels wav; do
    "${CC:-cc}" -std=c99 "${flags[@]}" -c "$src/$unit.c" -o "$work/$unit.o"
done
"${CXX:-c++}" -std=c++17 "${flags[@]}" -I"$cpp" "$cpp/speech/tstt/tstt_backend.cpp" \
    scripts/speech/alternatives/tstt-abi/smoke.cpp "$work"/*.o "${ldflags[@]}" -lm -o "$work/smoke"
for model; do
    "$work/smoke" "$model" app/src/main/assets/benchmark/audio/en/1994.wav
done
