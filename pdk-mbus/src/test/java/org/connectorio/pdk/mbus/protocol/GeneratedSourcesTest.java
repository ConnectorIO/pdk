// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.protocol;

import org.connectorio.pdk.codegen.JavaGenerator;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Fails if mspec or the generator was changed without running regenerate.sh.
 */
class GeneratedSourcesTest {

    @Test
    void sourcesAreUpToDate() throws Exception {
        Path mspec = Path.of("src/main/mspec");
        String name = getClass().getPackageName();
        Map<String, String> expected = new TreeMap<>(new JavaGenerator(name, name + ".MBusFunctions").generate(
            List.of(mspec.resolve("mbus-common.mspec"), mspec.resolve("mbus.mspec"), mspec.resolve("wmbus.mspec"))));
        Map<String, String> actual = new TreeMap<>();
        List<Path> files;
        try (Stream<Path> stream = Files.list(Path.of("src/main/generated", name.split("\\.")))) {
            files = stream.collect(Collectors.toList());
        }
        for (Path file : files) {
            actual.put(file.getFileName().toString().replace(".java", ""), Files.readString(file));
        }
        assertEquals(expected.keySet(), actual.keySet());
        expected.forEach((type, source) -> assertEquals(source, actual.get(type), type));
    }

}
