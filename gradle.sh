#!/bin/bash
# Gradle with the shared toolchain on the Mac, or with your own: set GRADLE, and JAVA_HOME if java isn't Java 17.
# The Android build needs Gradle 8.11.1 or later.
T="$HOME/Projects/.toolchain"
[ -d "$T/amazon-corretto-17.jdk" ] && export JAVA_HOME="${JAVA_HOME:-$T/amazon-corretto-17.jdk/Contents/Home}"
G="${GRADLE:-$(ls -d "$T"/gradle-*/bin/gradle 2>/dev/null | sort -V | tail -1)}"
exec "${G:-gradle}" -p "$(dirname "$0")" "$@"
