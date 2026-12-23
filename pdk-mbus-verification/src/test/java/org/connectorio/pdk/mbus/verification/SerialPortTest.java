// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.verification;

import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.decoder.MBusQuantity;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.transport.SerialMBusTransport;
import org.connectorio.pdk.mbus.wired.MBusMaster;
import org.connectorio.pdk.mbus.wireless.WMBusFrameFormat;
import org.connectorio.pdk.mbus.wireless.WMBusReceiver;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.TransportListener;
import org.connectorio.pdk.transport.purejavacomm.PureJavaCommTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Everything together: serial port, transport and protocol. Meters are simulated at the other end of virtual ports.
 */
@Timeout(30)
class SerialPortTest {

    private static final String RESPONSE = longFrame("0805" + "72785634122D2C1B0401000000" + "041339300000");

    // Virtual ports do not support parity
    private static final SerialSettings SETTINGS = new SerialSettings(2400, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);

    @TempDir
    Path directory;
    private final List<Process> processes = new ArrayList<>();
    private final List<PureJavaCommTransport> ports = new ArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (PureJavaCommTransport port : ports) {
            port.close();
        }
        for (Process process : processes) {
            process.destroy();
            process.waitFor();
        }
    }

    /** @return both ends */
    private PureJavaCommTransport[] line(String name) throws Exception {
        Path a = directory.resolve(name + "-a");
        Path b = directory.resolve(name + "-b");
        try {
            processes.add(new ProcessBuilder("socat", "pty,raw,echo=0,link=" + a, "pty,raw,echo=0,link=" + b).inheritIO().start());
        } catch (IOException e) {
            assumeTrue(false, "socat is not installed");
        }
        for (int i = 0; i < 100 && !(Files.exists(a) && Files.exists(b)); i++) {
            Thread.sleep(20);
        }
        PureJavaCommTransport[] result = {new PureJavaCommTransport(a.toRealPath().toString()), new PureJavaCommTransport(b.toRealPath().toString())};
        ports.addAll(List.of(result));
        return result;
    }

    /** Listens on one port and answers on the other */
    private static final class Meter implements TransportListener {
        private final PureJavaCommTransport output;
        private final ByteArrayOutputStream request = new ByteArrayOutputStream();
        private int requests;

        private Meter(PureJavaCommTransport output) {
            this.output = output;
        }

        @Override
        public synchronized void received(byte[] data, int offset, int length) {
            request.write(data, offset, length);
            if (request.size() < 5) {
                return;
            }
            byte[] response = hex(request.toByteArray()[1] == 0x40 ? "E5" : RESPONSE);
            request.reset();
            requests++;
            try {
                output.write(response, 0, response.length);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void failed(IOException cause) {
        }
    }

    private static void read(MBusMaster master) throws IOException {
        List<MBusTelegram> telegrams = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            assertEquals(MBusResult.OK, master.read(5, telegram -> telegrams.add(telegram.copy())));
        }
        assertEquals(5, telegrams.size());
        assertEquals(12.345, telegrams.get(4).find(MBusQuantity.VOLUME).doubleValue());
    }

    @Test
    void wiredReadout() throws Exception {
        PureJavaCommTransport[] line = line("bus");
        line[1].open(new Meter(line[1]));
        try (MBusMaster master = new MBusMaster(new SerialMBusTransport(line[0], line[0], SETTINGS), new MBusKeyStore())) {
            master.open();
            read(master);
        }
        assertFalse(line[0].isOpen());
    }

    @Test
    void separateLinesForReceivingAndTransmitting() throws Exception {
        PureJavaCommTransport[] rx = line("rx");
        PureJavaCommTransport[] tx = line("tx");
        Meter meter = new Meter(rx[1]);
        rx[1].open(new Meter(rx[1]));
        tx[1].open(meter);
        try (MBusMaster master = new MBusMaster(new SerialMBusTransport(rx[0], tx[0], SETTINGS), new MBusKeyStore())) {
            master.open();
            read(master);
        }
        assertEquals(6, meter.requests);
        assertFalse(rx[0].isOpen());
        assertFalse(tx[0].isOpen());
    }

    @Test
    void wirelessReceiver() throws Exception {
        PureJavaCommTransport[] line = line("radio");
        List<MBusTelegram> telegrams = new ArrayList<>();
        MBusKeyStore keys = new MBusKeyStore().add("63714545", MULTICAL_21_KEY);
        try (WMBusReceiver receiver = new WMBusReceiver(line[0], WMBusFrameFormat.B, 0, keys, telegram -> telegrams.add(telegram.copy()))) {
            receiver.learnFormat(hex(MULTICAL_21_FORMAT));
            receiver.open();
            line[1].open(new Meter(line[1]));
            byte[] frame = hex(MULTICAL_21);
            line[1].write(frame, 0, frame.length);
            assertEquals(MBusResult.OK, receiver.poll(5000));
        }
        assertEquals("63714545.KAM.1B.16", telegrams.get(0).getAddress().toString());
        assertNotNull(telegrams.get(0).find(MBusQuantity.VOLUME));
    }

}
