// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.WriteBuffer;
import org.connectorio.pdk.buffer.Message;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertEquals(0, compiler.run(null, null, null, arguments.toArray(new String[0])));
        loader = new URLClassLoader(new URL[]{directory.toUri().toURL()}, Message.class.getClassLoader());
    }

    private static Message create() throws Exception {
        return (Message) loader.loadClass("sample.SampleMessage").getConstructor().newInstance();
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

    private static ParseException.Reason reason(int... data) throws Exception {
        Message message = create();
        return assertThrows(ParseException.class, () -> parse(message, data)).getReason();
    }

}
