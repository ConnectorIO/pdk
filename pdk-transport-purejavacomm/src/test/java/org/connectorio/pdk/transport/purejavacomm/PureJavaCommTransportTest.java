// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.transport.purejavacomm;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Uses a pair of virtual ports made by socat. They do not have modem lines, parity nor an actual speed. Skipped if there
 * is no socat.
 */
@Timeout(30)
class PureJavaCommTransportTest {

    @TempDir
    Path directory;

    private Process socat;
    private Path a;
    private Path b;

    @BeforeEach
    void createPorts() throws Exception {
        assumeTrue(isAvailable(), "socat is not installed");
        a = directory.resolve("a");
        b = directory.resolve("b");
        socat = new ProcessBuilder("socat", "pty,raw,echo=0,link=" + a, "pty,raw,echo=0,link=" + b).inheritIO().start();
        for (int i = 0; i < 100 && !(Files.exists(a) && Files.exists(b)); i++) {
            Thread.sleep(20);
        }
    }

    private static boolean isAvailable() {
        try {
            return new ProcessBuilder("socat", "-V").redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    @AfterEach
    void removePorts() throws Exception {
        if (socat != null) {
            socat.destroy();
            socat.waitFor();
        }
    }

    private static final class Collector implements TransportListener {
        private final ByteArrayOutputStream data = new ByteArrayOutputStream();
        private final CountDownLatch failure = new CountDownLatch(1);

        @Override
        public synchronized void received(byte[] bytes, int offset, int length) {
            data.write(bytes, offset, length);
            notifyAll();
        }

        @Override
        public void failed(IOException cause) {
            failure.countDown();
        }

        private synchronized byte[] await(int count) throws InterruptedException {
            long deadline = System.currentTimeMillis() + 10_000;
            while (data.size() < count && System.currentTimeMillis() < deadline) {
                wait(100);
            }
            return data.toByteArray();
        }
    }

    private static PureJavaCommTransport port(Path path) throws IOException {
        return new PureJavaCommTransport(path.toRealPath().toString());
    }

    @Test
    void transfersAllBytesInBothDirections() throws Exception {
        Collector collectorA = new Collector();
        Collector collectorB = new Collector();
        try (PureJavaCommTransport portA = port(a); PureJavaCommTransport portB = port(b)) {
            portA.configure(new SerialSettings(38400, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE));
            portA.open(collectorA);
            portB.open(collectorB);
            byte[] data = new byte[1024];
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) i;
            }
            portA.write(data, 0, data.length);
            assertArrayEquals(data, collectorB.await(data.length));
            portA.configure(portA.getSettings().withBaudRate(2400));
            assertEquals(2400, portA.getSettings().getBaudRate());
            portB.write(data, 10, 20);
            assertEquals(20, collectorA.await(20).length);
        }
        assertEquals(1, collectorA.failure.getCount());
        assertEquals(1, collectorB.failure.getCount());
    }

    @Test
    void canBeOpenedAgain() throws Exception {
        try (PureJavaCommTransport port = port(a)) {
            for (int i = 0; i < 3; i++) {
                port.open(new Collector());
                assertTrue(port.isOpen());
                assertThrows(IOException.class, () -> port.open(new Collector()));
                port.close();
                assertFalse(port.isOpen());
                assertThrows(IOException.class, () -> port.write(new byte[1], 0, 1));
            }
        }
    }

    @Test
    void removedPortIsReported() throws Exception {
        Collector collector = new Collector();
        try (PureJavaCommTransport port = port(a)) {
            port.open(collector);
            socat.destroy();
            assertTrue(collector.failure.await(10, TimeUnit.SECONDS));
            assertFalse(port.isOpen());
        }
    }

    @Test
    void missingPortIsReported() {
        PureJavaCommTransport port = new PureJavaCommTransport("/dev/does-not-exist");
        assertThrows(IOException.class, () -> port.open(new Collector()));
        assertFalse(port.isOpen());
        port.close();
    }

}
