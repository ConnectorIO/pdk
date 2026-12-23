// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.transport;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;

/**
 * M-Bus on top of any serial transport. Receiving and transmitting can be done by different ports.
 */
public final class SerialMBusTransport implements MBusTransport {

    /** 2400 baud, 8 data bits, even parity and one stop bit */
    public static final SerialSettings DEFAULT_SETTINGS =
        new SerialSettings(2400, 8, SerialSettings.Parity.EVEN, SerialSettings.StopBits.ONE);

    private final SerialTransport receiver;
    private final SerialTransport transmitter;
    private final SerialSettings settings;

    public SerialMBusTransport(SerialTransport port) {
        this(port, port);
    }

    /**
     * @param receiver port with the rx line
     * @param transmitter port with the tx line, everything received by it is ignored.
     */
    public SerialMBusTransport(SerialTransport receiver, SerialTransport transmitter) {
        this(receiver, transmitter, DEFAULT_SETTINGS);
    }

    /**
     * @param settings initial settings, for example if another baud rate is assigned to all meters.
     */
    public SerialMBusTransport(SerialTransport receiver, SerialTransport transmitter, SerialSettings settings) {
        this.receiver = receiver;
        this.transmitter = transmitter;
        this.settings = settings;
    }

    @Override
    public void open(TransportListener listener) throws IOException {
        receiver.configure(settings);
        receiver.open(listener);
        if (transmitter == receiver) {
            return;
        }
        try {
            transmitter.configure(settings);
            transmitter.open(new FailureListener(listener));
        } catch (IOException | RuntimeException e) {
            receiver.close();
            throw e;
        }
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        transmitter.write(data, offset, length);
    }

    @Override
    public void setBaudRate(int baudRate) throws IOException {
        receiver.configure(receiver.getSettings().withBaudRate(baudRate));
        if (transmitter != receiver) {
            transmitter.configure(transmitter.getSettings().withBaudRate(baudRate));
        }
    }

    @Override
    public boolean isOpen() {
        return receiver.isOpen() && transmitter.isOpen();
    }

    @Override
    public void close() throws IOException {
        try {
            receiver.close();
        } finally {
            if (transmitter != receiver) {
                transmitter.close();
            }
        }
    }

    private static final class FailureListener implements TransportListener {
        private final TransportListener listener;

        private FailureListener(TransportListener listener) {
            this.listener = listener;
        }

        @Override
        public void received(byte[] data, int offset, int length) {
            // This side is not connected or it is an echo
        }

        @Override
        public void failed(IOException cause) {
            listener.failed(cause);
        }
    }

}
