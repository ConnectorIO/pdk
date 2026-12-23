// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.transport;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SerialMBusTransportTest {

    private static final class Port implements SerialTransport {
        private final boolean broken;
        private SerialSettings settings;
        private TransportListener listener;
        private int written;

        private Port(boolean broken) {
            this.broken = broken;
        }

        @Override
        public void open(TransportListener listener) throws IOException {
            if (broken) {
                throw new IOException("broken");
            }
            this.listener = listener;
        }

        @Override
        public void write(byte[] data, int offset, int length) {
            written += length;
        }

        @Override
        public boolean isOpen() {
            return listener != null;
        }

        @Override
        public void close() {
            listener = null;
        }

        @Override
        public void configure(SerialSettings settings) {
            this.settings = settings;
        }

        @Override
        public SerialSettings getSettings() {
            return settings;
        }

        @Override
        public void setRts(boolean on) {
        }

        @Override
        public void setDtr(boolean on) {
        }
    }

    private final List<String> events = new ArrayList<>();
    private final TransportListener listener = new TransportListener() {
        @Override
        public void received(byte[] data, int offset, int length) {
            events.add("received " + length);
        }

        @Override
        public void failed(IOException cause) {
            events.add("failed");
        }
    };

    @Test
    void separatePorts() throws Exception {
        Port rx = new Port(false);
        Port tx = new Port(false);
        SerialMBusTransport transport = new SerialMBusTransport(rx, tx);
        transport.open(listener);
        assertEquals(new SerialSettings(2400, 8, SerialSettings.Parity.EVEN, SerialSettings.StopBits.ONE), rx.settings);
        assertEquals(rx.settings, tx.settings);
        transport.write(new byte[5], 0, 5);
        assertEquals(0, rx.written);
        assertEquals(5, tx.written);
        tx.listener.received(new byte[3], 0, 3);
        rx.listener.received(new byte[4], 0, 4);
        tx.listener.failed(new IOException());
        assertEquals(List.of("received 4", "failed"), events);
        transport.setBaudRate(9600);
        assertEquals(9600, rx.settings.getBaudRate());
        assertEquals(9600, tx.settings.getBaudRate());
        transport.close();
        assertFalse(rx.isOpen() || tx.isOpen());
    }

    @Test
    void receiverIsClosedIfTransmitterFails() {
        Port rx = new Port(false);
        SerialMBusTransport transport = new SerialMBusTransport(rx, new Port(true));
        assertThrows(IOException.class, () -> transport.open(listener));
        assertFalse(rx.isOpen());
    }

}
