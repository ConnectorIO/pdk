// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.reader;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.transport.TransportListener;
import org.connectorio.pdk.transport.purejavacomm.PureJavaCommTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.connectorio.pdk.mbus.TestFrames.hex;
import static org.connectorio.pdk.mbus.TestFrames.longFrame;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Timeout(30)
class MBusReaderTest {

    private static final String HEADER = "72" + "78563412" + "2D2C" + "1B" + "04" + "01" + "04" + "0000";
    // 1F: more records follow
    private static final String FIRST = longFrame("0805" + HEADER + "0314074000" + "1F");
    private static final String SECOND = longFrame("0805" + HEADER + "0A5A5602");
    private static final String SELECTION = longFrame("53FD52" + "78563412" + "FFFF" + "FF" + "FF");

    /** Meter 12345678 with the primary address 5 */
    private static final Map<String, String> METER = Map.of(
        "1040054516", "E5", "107B058016", FIRST, "105B056016", SECOND,
        SELECTION, "E5", longFrame("53FD52FFFFFFFFFFFFFFFF"), "E5", "107BFD7816", FIRST, "105BFD5816", SECOND);

    @TempDir
    Path directory;
    private Process socat;
    private PureJavaCommTransport meter;
    private String port;

    @BeforeEach
    void connect() throws Exception {
        Path a = directory.resolve("a");
        Path b = directory.resolve("b");
        try {
            socat = new ProcessBuilder("socat", "pty,raw,echo=0,link=" + a, "pty,raw,echo=0,link=" + b).inheritIO().start();
        } catch (IOException e) {
            assumeTrue(false, "socat is not installed");
        }
        port = awaitPort(a);
        meter = new PureJavaCommTransport(awaitPort(b));
        meter.open(new TransportListener() {
            private String request = "";

            @Override
            public void received(byte[] data, int offset, int length) {
                request += new ByteSlice().set(data, offset, length).toHexString();
                String response = METER.get(request);
                if (response != null) {
                    request = "";
                    byte[] bytes = hex(response);
                    try {
                        meter.write(bytes, 0, bytes.length);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            }

            @Override
            public void failed(IOException cause) {
            }
        });
    }

    @AfterEach
    void disconnect() throws Exception {
        if (meter != null) {
            meter.close();
        }
        if (socat != null) {
            socat.destroy();
            socat.waitFor();
        }
    }

    @Test
    void readsPrimaryAddress() throws Exception {
        String output = read(MBusResult.OK, "5");
        assertTrue(output.contains("12345678.KAM.1B.04 HEAT status 04"), output);
        assertTrue(output.contains("    VOLUME=163.91 m³" + System.lineSeparator()), output);
        assertTrue(output.contains("    FLOW_TEMPERATURE=25.6 °C" + System.lineSeparator()), output);
        assertFalse(output.contains("raw"), output);
    }

    @Test
    void readsIdentificationNumber() throws Exception {
        String output = read(MBusResult.OK, "12345678", "--raw");
        assertTrue(output.contains("sent " + SELECTION), output);
        assertTrue(output.contains("raw E5"), output);
        assertTrue(output.contains("    VOLUME=163.91 m³   [0314 074000]"), output);
        assertTrue(output.contains("    FLOW_TEMPERATURE=25.6 °C   [0A5A 5602]"), output);
    }

    @Test
    void reportsMissingMeter() throws Exception {
        assertEquals("", read(MBusResult.TIMEOUT, "6", "--timeout", "100", "--retries", "1"));
    }

    @Test
    void findsMeter() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (MBusReader reader = new MBusReader(Options.parse(port, "--scan", "--parity", "none"), new PrintStream(output, true, StandardCharsets.UTF_8), StandardCharsets.UTF_8)) {
            assertEquals(1, reader.scan());
        }
        assertTrue(output.toString(StandardCharsets.UTF_8).endsWith(" 12345678.KAM.1B.04 HEAT" + System.lineSeparator()));
    }

    private String read(MBusResult expected, String... arguments) throws Exception {
        // Virtual ports do not support parity
        String[] all = new String[arguments.length + 3];
        all[0] = port;
        System.arraycopy(arguments, 0, all, 1, arguments.length);
        all[all.length - 2] = "--parity";
        all[all.length - 1] = "none";
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (MBusReader reader = new MBusReader(Options.parse(all), new PrintStream(output, true, StandardCharsets.UTF_8), StandardCharsets.UTF_8)) {
            assertEquals(expected, reader.read());
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private static String awaitPort(Path link) throws Exception {
        for (int i = 0; i < 100 && !Files.exists(link); i++) {
            Thread.sleep(20);
        }
        return link.toRealPath().toString();
    }

}
