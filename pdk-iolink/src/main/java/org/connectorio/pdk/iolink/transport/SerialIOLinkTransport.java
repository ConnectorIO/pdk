// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink.transport;

import org.connectorio.pdk.iolink.IOLinkSpeed;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * IO-Link on top of any serial transport, for a microcontroller or another circuit which shifts the levels. Nothing is
 * added to the messages. The circuit
 * <ul>
 *     <li>passes octets on in both directions, using the settings of the port: 8 data bits, even parity, one stop bit
 *     and the baud rate, which changes while the master looks for the device,</li>
 *     <li>drives the C/Q line only while it is transmitting, the device answers within 10 bit times,</li>
 *     <li>does not leave gaps between the octets of a message,</li>
 *     <li>sends the wake-up request when it is told to, see {@link WakeUpLine}.</li>
 * </ul>
 */
public final class SerialIOLinkTransport implements IOLinkTransport {

    private static final int WAKE_UP_MILLIS = 2;

    private final SerialTransport receiver;
    private final SerialTransport transmitter;
    private final WakeUpLine wakeUpLine;
    private volatile boolean echo;
    // Number of transmitted octets which did not come back yet
    private final AtomicInteger pendingEcho = new AtomicInteger();

    /**
     * Uses RTS for the wake-up request.
     */
    public SerialIOLinkTransport(SerialTransport port) {
        this(port, port, WakeUpLine.RTS);
    }

    public SerialIOLinkTransport(SerialTransport port, WakeUpLine wakeUpLine) {
        this(port, port, wakeUpLine);
    }

    /**
     * @param receiver port with the rx line
     * @param transmitter port with the tx line, everything received by it is ignored.
     */
    public SerialIOLinkTransport(SerialTransport receiver, SerialTransport transmitter, WakeUpLine wakeUpLine) {
        this.receiver = receiver;
        this.transmitter = transmitter;
        this.wakeUpLine = wakeUpLine;
    }

    /**
     * @param echo true if the circuit returns everything it transmits, because the receiver is always connected to the
     *     C/Q line. Default is false.
     */
    public SerialIOLinkTransport setEcho(boolean echo) {
        this.echo = echo;
        return this;
    }

    @Override
    public void open(TransportListener listener) throws IOException {
        SerialSettings settings = settings(IOLinkSpeed.COM3);
        receiver.configure(settings);
        receiver.open(new Receiver(listener));
        try {
            if (transmitter != receiver) {
                transmitter.configure(settings);
                transmitter.open(new Transmitter(listener));
            }
            // Drivers activate the control lines on their own
            wakeUpLine.set(transmitter, false);
        } catch (IOException | RuntimeException e) {
            try {
                close();
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    private static SerialSettings settings(IOLinkSpeed speed) {
        return new SerialSettings(speed.getBaudRate(), 8, SerialSettings.Parity.EVEN, SerialSettings.StopBits.ONE);
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        // What is still missing of an earlier message got lost
        pendingEcho.set(echo ? length : 0);
        transmitter.write(data, offset, length);
    }

    @Override
    public void wakeUp() throws IOException {
        // The pulse can look like an octet, but it is unknown whether it does. The master drops it in any case.
        pendingEcho.set(0);
        wakeUpLine.set(transmitter, true);
        try {
            Thread.sleep(WAKE_UP_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted during the wake-up request");
        } finally {
            wakeUpLine.set(transmitter, false);
        }
    }

    @Override
    public void setSpeed(IOLinkSpeed speed) throws IOException {
        SerialSettings settings = settings(speed);
        if (!settings.equals(receiver.getSettings())) {
            receiver.configure(settings);
        }
        if (transmitter != receiver && !settings.equals(transmitter.getSettings())) {
            transmitter.configure(settings);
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

    private final class Receiver implements TransportListener {
        private final TransportListener listener;

        private Receiver(TransportListener listener) {
            this.listener = listener;
        }

        @Override
        public void received(byte[] data, int offset, int length) {
            int pending = pendingEcho.get();
            while (pending > 0) {
                int dropped = Math.min(pending, length);
                if (pendingEcho.compareAndSet(pending, pending - dropped)) {
                    offset += dropped;
                    length -= dropped;
                    break;
                }
                pending = pendingEcho.get();
            }
            if (length > 0) {
                listener.received(data, offset, length);
            }
        }

        @Override
        public void failed(IOException cause) {
            listener.failed(cause);
        }
    }

    private static final class Transmitter implements TransportListener {
        private final TransportListener listener;

        private Transmitter(TransportListener listener) {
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
