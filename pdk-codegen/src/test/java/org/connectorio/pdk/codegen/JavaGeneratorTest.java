// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.WriteBuffer;
import org.connectorio.pdk.buffer.Message;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.SAXException;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compiles sources generated for a protocol other than M-Bus and uses them.
 */
class JavaGeneratorTest {

    @TempDir
    static Path directory;
    private static ClassLoader loader;

    @BeforeAll
    static void compile() throws Exception {
        Map<String, String> sources = new JavaGenerator("sample", "sample.Functions").generate(List.of(Path.of("src/test/mspec/sample.mspec")));
        List<String> arguments = new ArrayList<>(List.of("-cp", Path.of(Message.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString(),
            "-d", directory.toString(), "-Xlint:all,-cast", "-Werror", "--release", "11"));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = directory.resolve(source.getKey() + ".java");
            Files.writeString(file, source.getValue());
            arguments.add(file.toString());
        }
        Path functions = Files.writeString(directory.resolve("Functions.java"), "package sample; final class Functions { private Functions() { } "
            + "static int sum(byte[] data, int offset, int length) { int sum = 0; for (int i = offset; i < offset + length; i++) { sum += data[i]; } return sum & 0xFF; } }");
        arguments.add(functions.toString());
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertEquals(0, compiler.run(null, null, null, arguments.toArray(new String[0])));
        loader = new URLClassLoader(new URL[]{directory.toUri().toURL()}, Message.class.getClassLoader());
    }

    private static Message create() throws Exception {
        return create("SampleMessage");
    }

    private static Message create(String type) throws Exception {
        return (Message) loader.loadClass("sample." + type).getConstructor().newInstance();
    }

    private static Object call(Object target, String method, Object... arguments) throws Exception {
        for (java.lang.reflect.Method candidate : target.getClass().getMethods()) {
            if (candidate.getName().equals(method) && candidate.getParameterCount() == arguments.length) {
                return candidate.invoke(target, arguments);
            }
        }
        throw new AssertionError("There is no " + method + " of " + target.getClass());
    }

    private static void parse(Object message, int... bytes) throws Exception {
        byte[] data = new byte[bytes.length];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) bytes[i];
        }
        try {
            call(message, "parse", new ReadBuffer(data));
        } catch (InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }

    private static int[] serialize(Message message) {
        WriteBuffer buffer = new WriteBuffer(message.lengthInBytes());
        message.serialize(buffer);
        byte[] data = buffer.toByteArray();
        assertEquals(data.length, message.lengthInBytes());
        int[] result = new int[data.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = data[i] & 0xFF;
        }
        return result;
    }

    @Test
    void bitFieldsAndNumbers() throws Exception {
        int[] data = {0xCA, 0xFE, 0x51, 0x00, 0x0E, 0x02, 0xFF, 0xE7, 0x3F, 0xC0, 0x00, 0x00, 0x12, 0x34};
        Message message = create();
        parse(message, data);
        assertEquals(5, call(message, "getVersion"));
        assertEquals(true, call(message, "isUrgent"));
        assertEquals(0x1234, call(message, "getSequence"));
        Object measurement = call(call(message, "getBody"), "getMeasurement");
        assertEquals(-2, call(measurement, "getOffset"));
        assertEquals(7, call(measurement, "getChannel"));
        assertEquals(1.5f, call(measurement, "getValue"));
        assertEquals(true, call(measurement, "isNegative"));
        assertEquals(4, call(call(message, "getKind"), "getWidth"));
        assertArrayEquals(data, serialize(message));
        assertArrayEquals(data, serialize((Message) call(message, "copy")));
    }

    @Test
    void instanceIsReusedForAnotherCase() throws Exception {
        Message message = create();
        parse(message, 0xCA, 0xFE, 0x10, 0x00, 0x09, 0x01, 0x02, 0x41, 0x42);
        Object body = call(message, "getBody");
        assertEquals("AB", new String((byte[]) call(call(call(body, "getText"), "getContent"), "toByteArray")));

        int[] group = {0xCA, 0xFE, 0x10, 0x00, 0x0F, 0x03, 0x02, 0x00, 0x01, 0xFE, 0xFF, 0x80, 0x00, 0x01, 0x00};
        parse(message, group);
        assertSame(body, call(message, "getBody"));
        assertNull(call(body, "getText"));
        Object points = call(call(body, "getGroup"), "getPoints");
        assertEquals(2, call(points, "size"));
        assertEquals(1, call(call(points, "get", 0), "getX"));
        assertEquals(-2, call(call(points, "get", 0), "getY"));
        assertEquals(-32768, call(call(points, "get", 1), "getX"));
        assertArrayEquals(group, serialize(message));
    }

    @Test
    void invalidMessagesAreRejected() throws Exception {
        assertEquals(ParseException.Reason.CONSTANT_MISMATCH, reason(0xCA, 0xFF, 0x10, 0x00, 0x07, 0x01, 0x00));
        assertEquals(ParseException.Reason.UNKNOWN_VALUE, reason(0xCA, 0xFE, 0x10, 0x00, 0x07, 0x04, 0x00));
        assertEquals(ParseException.Reason.TRUNCATED, reason(0xCA, 0xFE, 0x10, 0x00, 0x07, 0x01, 0x02, 0x41));
    }

    @Test
    void validationsAreAppliedWhileReading() throws Exception {
        assertDoesNotThrow(() -> parseBlock(0x26, 0x22, 0x01, 0x03, 0xFE));
        assertEquals(ParseException.Reason.VALIDATION_FAILED, assertThrows(ParseException.class, () -> parseBlock(0x27, 0x22, 0x01, 0x03, 0xFE)).getReason());
        assertEquals(ParseException.Reason.VALIDATION_FAILED, assertThrows(ParseException.class, () -> parseBlock(0x26, 0x22, 0x01, 0x03, 0x00)).getReason());
        assertEquals(ParseException.Reason.TRUNCATED, assertThrows(ParseException.class, () -> parseBlock(0x26, 0x22, 0x01, 0x03)).getReason());
    }

    private static void parseBlock(int... bytes) throws Exception {
        byte[] data = new byte[bytes.length + 1];
        for (int i = 0; i < bytes.length; i++) {
            data[i + 1] = (byte) bytes[i];
        }
        ReadBuffer buffer = new ReadBuffer(data);
        // The position is relative to the start of the type
        buffer.skip(8);
        try {
            call(create("SampleBlock"), "parse", buffer, bytes.length);
        } catch (InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }

    @Test
    void contradictingFieldsAreNotWritten() throws Exception {
        Message block = create("SampleBlock");
        call(block, "setCode", 1);
        assertArrayEquals(new int[]{0x01, 0x01}, serialize(block));
        call(block, "setSize", 2);
        assertRejected("SampleBlock.content: has the wrong size, expected size", block);
        call(call(block, "getContent"), "set", new byte[2], 0, 2);
        call(block, "setFactor", 1);
        assertRejected("SampleBlock.factor: has to be present if, and only if, unit == SampleUnit.SCALED", block);
        call(block, "setCode", 2);
        assertArrayEquals(new int[]{0x22, 0x22, 0, 0, 1}, serialize(block));
        call(call(block, "getRemainder"), "set", new byte[2], 0, 2);
        assertRejected("SampleBlock.remainder: has the wrong size, expected factor != null ? 0 : numBytes - curPos", block);
        call(block, "setFactor", 0);
        assertRejected("SampleBlock: factor of zero, expected factor == null || factor != 0", block);
        call(block, "setFactor", -129);
        assertRejected("SampleBlock.factor: does not fit into 8 bits", block);
        call(block, "setCode", 16);
        assertRejected("SampleBlock.code: does not fit into 4 bits", block);

        Message message = create();
        assertRejected("SampleBody: no case is selected", message);
        assertThrows(IllegalStateException.class, message::lengthInBytes);
        Object content = call(call(call(message, "getBody"), "selectText"), "getContent");
        assertRejected("SampleMessage.kind: is not set", message);
        call(message, "setKind", loader.loadClass("sample.SampleKind").getEnumConstants()[0]);
        // One byte more than the length field can express
        call(content, "set", new byte[256], 0, 256);
        assertRejected("SampleBodyText.size: does not fit into 8 bits", message);
        call(content, "set", new byte[255], 0, 255);
        assertEquals(262, serialize(message).length);
    }

    private static void assertRejected(String expected, Message message) {
        assertEquals(expected, assertThrows(IllegalStateException.class, () -> message.serialize(new WriteBuffer(512))).getMessage());
    }

    @Test
    void unsupportedExpressionsAreReported() {
        assertUnsupported("have to follow each other", "[simple uint 8 a] [simple uint 8 b] [simple uint 8 c] [checksum uint 8 d 'STATIC_CALL(\"sum\", a, c)']");
        assertUnsupported("needs a STATIC_CALL with fields", "[simple uint 8 a] [checksum uint 8 b 'a + 1']");
        assertUnsupported("curPos is available while reading only", "[simple uint 8 a] [virtual uint 8 b 'curPos']");
        assertUnsupported("enumerations only", "[simple uint 8 a] [virtual uint 8 b 'CAST(a, \"Broken\")']");
        assertUnsupported("do not fail", "[simple uint 8 a] [validation 'a == 1' \"one\" shouldFail=false]");
        assertUnsupported("calculated from itself", "[implicit uint 8 a 'STATIC_CALL(\"sum\", a)']");
    }

    private static void assertUnsupported(String expected, String fields) {
        GeneratorException error = assertThrows(GeneratorException.class, () -> new JavaGenerator("sample", "sample.Functions")
            .generate(List.of(Files.writeString(directory.resolve("broken.mspec"), "[type Broken " + fields + "]"))));
        assertTrue(error.getMessage().contains(expected), error.getMessage());
    }

    private static ParseException.Reason reason(int... data) throws Exception {
        Message message = create();
        return assertThrows(ParseException.class, () -> parse(message, data)).getReason();
    }

    @Test
    void messagesMatchTheirXml() throws Exception {
        TestSuite suite = suite();
        for (TestSuite.TestCase test : suite.load(Path.of("src/test/resources/sample.xml"))) {
            test.run();
        }
        assertEquals(Set.of(), suite.getUntested());
    }

    @Test
    void differencesAreReported() throws Exception {
        String text = Files.readString(Path.of("src/test/resources/sample.xml"));
        // Value and byte of the first message
        assertFailure("sequence: expected 4661, got 4660", text.replace("<sequence>4660<", "<sequence>4661<"));
        assertFailure("offset: expected -2, got -1", text.replace("FFE7", "FFF7"));
        // Values which are not a part of the XML
        assertFailure("CONSTANT_MISMATCH", text.replace("CAFE 51", "CAFF 51"));
        assertFailure("message built from XML differ", text.replace("51 000E", "51 000F"));
        // Only one of both forms has it
        assertFailure("expected nothing, got sequence", text.replace("<sequence>4660</sequence>", ""));
        assertFailure("8 bits remain", text.replace("0000 1234", "0000 1234 00"));
        assertFailure("no field with the bytes of its content", text.replace("<x>1</x>\n        <y>-2</y>\n      </SamplePoint>", "<x>1</x>\n        <y>-3</y>\n      </SamplePoint>"));
    }

    private static void assertFailure(String expected, String text) throws Exception {
        Path file = Files.writeString(directory.resolve("changed.xml"), text);
        AssertionError error = assertThrows(AssertionError.class, () -> {
            for (TestSuite.TestCase test : suite().load(file)) {
                test.run();
            }
        });
        assertTrue(error.getMessage().contains(expected), error.getMessage());
    }

    @Test
    void invalidXmlIsRejected() throws Exception {
        String text = Files.readString(Path.of("src/test/resources/sample.xml"));
        assertInvalid(text.replace("<version>5<", "<version>16<"));
        assertInvalid(text.replace("<kind>TEXT<", "<kind>PICTURE<"));
        assertInvalid(text.replace("<channel>7</channel>", "<channel>7</channel><negative>true</negative>"));
        assertInvalid(text.replace("CAFE", "CAF"));
        assertInvalid(text.replace("<testsuite ", "<!DOCTYPE testsuite><testsuite "));
    }

    private static void assertInvalid(String text) throws Exception {
        Path file = Files.writeString(directory.resolve("invalid.xml"), text);
        SAXException error = assertThrows(SAXException.class, () -> suite().load(file));
        assertTrue(error.getMessage().contains("invalid.xml, line "), error.getMessage());
    }

    private static TestSuite suite() throws Exception {
        Path schema = Files.writeString(directory.resolve("sample.xsd"), SchemaGenerator.generate("https://connectorio.org/pdk/sample",
            List.of(Path.of("src/test/mspec/sample.mspec"))));
        return new TestSuite("sample", loader, schema);
    }

}
