#!/bin/sh
# Generates sources of the M-Bus module and the schema of its test cases from mspec.
set -e
cd "$(dirname "$0")"
mvn -q -pl pdk-codegen -am install -DskipTests
MSPEC=pdk-mbus/src/main/mspec
FILES="$MSPEC/mbus-common.mspec $MSPEC/mbus.mspec $MSPEC/wmbus.mspec"
mvn -q -pl pdk-codegen exec:java -Dexec.mainClass=org.connectorio.pdk.codegen.Main \
  -Dexec.args="pdk-mbus/src/main/generated org.connectorio.pdk.mbus.protocol org.connectorio.pdk.mbus.protocol.MBusFunctions $FILES"
mvn -q -pl pdk-codegen exec:java -Dexec.mainClass=org.connectorio.pdk.codegen.Main \
  -Dexec.args="--schema pdk-mbus/src/test/resources/mbus.xsd https://connectorio.org/pdk/mbus $FILES"
