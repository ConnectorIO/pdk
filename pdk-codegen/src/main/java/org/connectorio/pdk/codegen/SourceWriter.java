// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

/**
 * Collects lines of Java code and takes care of their indentation.
 */
final class SourceWriter {

    private final StringBuilder text = new StringBuilder();
    private int level;

    /**
     * Adds a line. The braces at its ends define the indentation.
     */
    SourceWriter line(String line) {
        if (line.startsWith("}")) {
            level--;
        }
        if (!line.isEmpty()) {
            text.append("    ".repeat(level)).append(line);
        }
        text.append('\n');
        if (line.endsWith("{")) {
            level++;
        }
        return this;
    }

    SourceWriter blank() {
        return line("");
    }

    @Override
    public String toString() {
        return text.toString();
    }

}
