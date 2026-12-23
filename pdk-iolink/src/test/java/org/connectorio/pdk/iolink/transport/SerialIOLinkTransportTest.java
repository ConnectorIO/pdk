// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink.transport;

import org.connectorio.pdk.iolink.IOLinkMaster;
import org.connectorio.pdk.iolink.IOLinkResult;
import org.connectorio.pdk.iolink.IOLinkSpeed;
import org.connectorio.pdk.iolink.SimulatedDevice;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.connectorio.pdk.iolink.SimulatedDevice.hex;
import static org.junit.jupiter.api.Assertions.*;

class SerialIOLinkTransportTest {

    /** Circuit between a serial port and a device. */
    private static class Circuit implements SerialTransport {
        private final SimulatedDevice device;
        private final boolean echo;
        private SerialSettings settings;
        TransportListener listener;
        // Drivers activate it when the port is opened
        private boolean rts = true;
        boolean open;

        private Circuit(SimulatedDevice device, boolean echo) {
            this.device = device;
            this.echo = echo;
        }

        @Override
        public void configure(SerialSettings settings) {
            this.settings = settings;
            for (IOLinkSpeed speed : IOLinkSpeed.values()) {
                if (speed.getBaudRate() == settings.getBaudRate()) {
                    device.setSpeed(speed);
                }
            }
        }

        @Override
        public SerialSettings getSettings() {
            return settings;
        }

        @Override
        public void setRts(boolean on) {
            if (on && !rts) {
                device.wakeUp();
            }
            rts = on;
        }

        @Override
        public void setDtr(boolean on) {
            fail("not connected");
        }

        @Override
        public void open(TransportListener listener) {
            this.listener = listener;
            device.open(listener);
            open = true;
        }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            if (echo) {
                listener.received(data, offset, 1);
                listener.received(data, offset + 1, length - 1);
            }
            device.write(data, offset, length);
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void device(boolean echo) throws IOException {
        SimulatedDevice device = new SimulatedDevice(IOLinkSpeed.COM2, 0x11, 0x21, 0x08, 0x00);
        Circuit circuit = new Circuit(device, echo);
        try (IOLinkMaster master = new IOLinkMaster(new SerialIOLinkTransport(circuit).setEcho(echo))) {
            master.open();
            assertEquals(0, device.wakeUps);
            assertEquals(IOLinkResult.OK, master.connect());
            assertEquals(1, device.wakeUps);
            assertEquals(new SerialSettings(38400, 8, SerialSettings.Parity.EVEN, SerialSettings.StopBits.ONE), circuit.settings);
            assertEquals(IOLinkResult.OK, master.operate());
            device.input = hex("5A");
            assertEquals(IOLinkResult.OK, master.exchange());
            assertEquals("5A", master.getInput().toHexString());
        }
        assertFalse(circuit.open);
    }

    @Test
    void separateLines() throws IOException {
        SimulatedDevice device = new SimulatedDevice(IOLinkSpeed.COM3, 0x11, 0x21, 0x08, 0x00);
        Circuit receiver = new Circuit(device, false);
        // Transmits to the same device, which answers through the other port
        Circuit transmitter = new Circuit(device, false) {
            @Override
            public void open(TransportListener listener) {
                super.listener = listener;
                super.open = true;
            }
        };
        try (IOLinkMaster master = new IOLinkMaster(new SerialIOLinkTransport(receiver, transmitter, WakeUpLine.RTS))) {
            master.open();
            // Ignored
            transmitter.listener.received(new byte[] {1, 2, 3}, 0, 3);
            assertEquals(IOLinkResult.OK, master.connect());
            assertTrue(receiver.rts);
            assertFalse(transmitter.rts);
            assertTrue(transmitter.open);
        }
        assertFalse(receiver.open);
        assertFalse(transmitter.open);
    }

}
