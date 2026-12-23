#!/bin/sh
# Generates sources of the M-Bus module from mspec.
set -e
cd "$(dirname "$0")"
mvn -q -pl pdk-codegen -am install -DskipTests
MSPEC=pdk-mbus/src/main/mspec
mvn -q -pl pdk-codegen exec:java -Dexec.mainClass=org.connectorio.pdk.codegen.Main \
  -Dexec.args="pdk-mbus/src/main/generated org.connectorio.pdk.mbus.protocol org.connectorio.pdk.mbus.protocol.MBusFunctions $MSPEC/mbus-common.mspec $MSPEC/mbus.mspec $MSPEC/wmbus.mspec"
