#!/bin/bash
# Gradle with the shared toolchain on this Mac.
T="$HOME/Projects/.toolchain"
export JAVA_HOME="$T/amazon-corretto-17.jdk/Contents/Home"
exec "$T/gradle-8.7/bin/gradle" -p "$(dirname "$0")" "$@"
