#!/bin/bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
export PATH=$JAVA_HOME/bin:/opt/homebrew/bin:$PATH
exec /opt/homebrew/bin/mvn "$@"
