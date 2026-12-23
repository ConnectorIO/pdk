// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.mbus.wireless.WMBusFrameFormat;
import org.connectorio.pdk.mbus.wireless.WMBusTransport;
import org.connectorio.pdk.transport.TransportListener;
import org.connectorio.pdk.transport.purejavacomm.PureJavaCommTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Timeout(30)
class WMBusListenerTest {

    private static final TransportListener NOTHING = new TransportListener() {
        @Override
        public void received(byte[] data, int offset, int length) {
        }

        @Override
        public void failed(IOException cause) {
        }
    };

    @TempDir
    Path directory;

    @Test
    void options() throws Exception {
        Path keys = Files.writeString(directory.resolve("keys"), "# water\n63714545 = " + MULTICAL_21_KEY + "\n");
        Options options = Options.parse("/dev/ttyUSB0", "--baud", "57600", "--receiver", "plain", "--format", "b", "--trailing", "2", "--keys", keys.toString(),
            "--init", "FF09", "--learn", MULTICAL_21_FORMAT, "--raw");
        assertEquals("/dev/ttyUSB0", options.port);
        WMBusTransport transport = options.createTransport(new PureJavaCommTransport(options.port));
        assertEquals(WMBusFrameFormat.B, transport.getFrameFormat());
        assertEquals(2, transport.getTrailingBytes());
        assertEquals("plain receiver, frame format B, 57600 8 NONE ONE", transport.toString());
        assertTrue(options.raw);
        assertTrue(Options.parse("--list").list);

        for (String[] invalid : new String[][]{{}, {"a", "b"}, {"a", "--baud"}, {"a", "--baud", "x"}, {"a", "--format", "a"}, {"a", "--receiver", "plain", "--format", "c"}, {"a", "--mode", "x"}, {"a", "--receiver", "x"}, {"a", "--receiver", "plain", "--mode", "c"}, {"a", "--receiver", "imst", "--init", "00"}, {"a", "--baud", "0"}, {"a", "--init", "123"}, {"a", "--other", "1"}}) {
            assertThrows(IllegalArgumentException.class, () -> Options.parse(invalid), String.join(" ", invalid));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "'', 'Amber receiver, mode C_AND_T, 9600 8 NONE ONE'",
        "--mode s, 'Amber receiver, mode S, 9600 8 NONE ONE'",
        "--receiver imst, 'IMST receiver, mode C_AND_T, 57600 8 NONE ONE'",
        "--receiver radiocrafts --mode t, 'Radiocrafts receiver, mode T, 19200 8 NONE ONE'",
        "--baud 4800 --receiver radiocrafts --mode c, 'Radiocrafts receiver, mode C, 4800 8 NONE ONE'",
        "--receiver plain, 'plain receiver, frame format NO_CRC, 9600 8 NONE ONE'"
    })
    void receivers(String arguments, String expected) throws Exception {
        Options options = Options.parse(("a " + arguments).trim().split(" "));
        assertEquals(expected, options.createTransport(new PureJavaCommTransport("a")).toString());
    }

    @Test
    void keysAreNotDisclosed() throws Exception {
        Path keys = Files.writeString(directory.resolve("keys"), "63714545 = 0123456789ABCDEF\n");
        String message = assertThrows(IllegalArgumentException.class, () -> Options.parse("a", "--keys", keys.toString())).getMessage();
        assertTrue(message.contains("63714545"));
        assertFalse(message.contains("0123456789ABCDEF"));
    }

    @Test
    void printsTelegrams() throws Exception {
        Path a = directory.resolve("a");
        Path b = directory.resolve("b");
        Process socat = null;
        try {
            socat = new ProcessBuilder("socat", "pty,raw,echo=0,link=" + a, "pty,raw,echo=0,link=" + b).inheritIO().start();
        } catch (IOException e) {
            assumeTrue(false, "socat is not installed");
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Path keys = Files.writeString(directory.resolve("keys"), "63714545=" + MULTICAL_21_KEY);
        try (PureJavaCommTransport radio = new PureJavaCommTransport(awaitPort(b))) {
            radio.open(NOTHING);
            WMBusListener listener = new WMBusListener(Options.parse(awaitPort(a), "--receiver", "plain", "--format", "b", "--trailing", "1", "--raw", "--init", "0102",
                "--keys", keys.toString(), "--learn", MULTICAL_21_FORMAT), new PrintStream(output, true, StandardCharsets.UTF_8), StandardCharsets.UTF_8);
            CompletableFuture<Void> running = CompletableFuture.runAsync(() -> {
                try {
                    listener.run();
                } catch (IOException e) {
                    throw new IllegalStateException(e.getMessage());
                }
            });
            awaitText(output, "listening on");
            awaitText(output, "sent 0102");
            byte[] frame = hex(MULTICAL_21 + "5A");
            radio.write(frame, 0, frame.length);
            awaitText(output, "63714545.KAM.1B.16 COLD_WATER trailer 5A");
            awaitText(output, "    VOLUME=0 m³   [0416 00000000]");
            awaitText(output, "raw 23");

            // The adapter is unplugged
            socat.destroy();
            ExecutionException error = assertThrows(ExecutionException.class, () -> running.get(10, TimeUnit.SECONDS));
            assertTrue(error.getMessage().contains("disconnected"), error.getMessage());
            listener.close();
        } finally {
            socat.destroy();
            socat.waitFor();
        }
    }

    private static String awaitPort(Path link) throws Exception {
        for (int i = 0; i < 100 && !Files.exists(link); i++) {
            Thread.sleep(20);
        }
        return link.toRealPath().toString();
    }

    private static void awaitText(ByteArrayOutputStream output, String expected) throws Exception {
        for (int i = 0; i < 500; i++) {
            if (output.toString(StandardCharsets.UTF_8).contains(expected)) {
                return;
            }
            Thread.sleep(10);
        }
        fail(expected + " is missing in: " + output.toString(StandardCharsets.UTF_8));
    }

}
