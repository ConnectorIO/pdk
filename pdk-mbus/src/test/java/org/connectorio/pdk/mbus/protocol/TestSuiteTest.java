// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.protocol;

import org.connectorio.pdk.codegen.TestSuite;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Parses and builds the messages in src/test/resources/testsuite. Each type, case and field of the protocol has to be a
 * part of at least one of them.
 */
class TestSuiteTest {

    private static final Path RESOURCES = Path.of("src/test/resources");

    private static TestSuite suite;

    @BeforeAll
    static void loadSchema() throws Exception {
        suite = new TestSuite(TestSuiteTest.class.getPackageName(), TestSuiteTest.class.getClassLoader(), RESOURCES.resolve("mbus.xsd"));
    }

    @TestFactory
    List<DynamicContainer> messages() throws Exception {
        List<DynamicContainer> result = new ArrayList<>();
        for (String name : List.of("wired", "wireless", "userdata", "records")) {
            result.add(DynamicContainer.dynamicContainer(name, suite.load(RESOURCES.resolve("testsuite/" + name + ".xml")).stream()
                .map(test -> DynamicTest.dynamicTest(test.getName(), test::run))));
        }
        return result;
    }

    @AfterAll
    static void everythingIsTested() throws Exception {
        assertEquals(Set.of(), suite.getUntested());
    }

}
