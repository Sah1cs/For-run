#!/usr/bin/env bash
# Runs the pure-Java gameplay tests on the JVM (no Android device needed).
set -euo pipefail
cd "$(dirname "$0")/.."

OUT="${TMPDIR:-/tmp}/forrun-tests"
mkdir -p "$OUT/classes"
rm -rf "$OUT/classes"/*
mkdir -p "$OUT/classes"

JSON_JAR="${JSON_JAR:-/root/tools/json.jar}"
if [ ! -f "$JSON_JAR" ]; then
    echo "org.json jar not found at $JSON_JAR (set JSON_JAR=...)" >&2
    exit 1
fi

# Pure classes: everything except Android UI/GL renderer sources.
find app/src tests/src -name '*.java' \
    | grep -v -E '/(render/(CharacterRenderer|FallbackCharacter|LootRenderer|MapRenderer|SceneRenderer|ShaderUtil|Shaders|ThirdPersonCamera|ShadowMap|SkyRenderer)|GameView|HudView|MainActivity)\.java$' \
    | sort > "$OUT/sources.txt"

echo "Compiling $(wc -l < "$OUT/sources.txt" | tr -d ' ') files..."
javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$JSON_JAR" -d "$OUT/classes" @"$OUT/sources.txt"

echo "Running LogicTests..."
java -cp "$JSON_JAR:$OUT/classes" com.forrun.game.LogicTests
