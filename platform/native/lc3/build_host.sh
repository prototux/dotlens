#!/bin/sh
# Builds the LC3 JNI library for the host JVM (desktop app and JVM tests) with the system C compiler.
# Ported from evenapp v1 android/app/src/main/cpp/build_host.sh (MIT, same author).
# Usage: build_host.sh <out.so>   (JAVA_HOME must point at a JDK: jni.h is in $JAVA_HOME/include)
set -e
DIR=$(cd "$(dirname "$0")" && pwd)
JH=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}
if [ ! -f "$JH/include/jni.h" ]; then
    echo "build_host.sh: no jni.h under $JH/include (set JAVA_HOME to a JDK)" >&2
    exit 1
fi
mkdir -p "$(dirname "$1")"
${CC:-cc} -shared -fPIC -O2 -std=c11 -ffast-math -Wno-unused-parameter -o "$1" \
    "$DIR/lc3_jni.c" "$DIR"/liblc3/src/*.c \
    -I"$DIR/liblc3/include" -I"$DIR/liblc3/src" -I"$JH/include" -I"$JH/include/linux" -lm
