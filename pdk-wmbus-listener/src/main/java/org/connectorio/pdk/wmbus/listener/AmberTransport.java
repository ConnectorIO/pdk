// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.Transport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Receivers of Amber Wireless, now Würth Elektronik: AMB8465-M (USB stick), AMB8426-M (Metis-I) and others with the
 * same commands, see the manual of Metis-I.
 *
 * <p>The mode is set when the transport is opened. This lasts until the receiver is restarted, nothing is written to its
 * flash memory. Both ways of output are supported, whatever the receiver is configured to: plain frames (as delivered)
 * and command output, with or without signal strength.</p>
 *
 * <p>The listener gets frames without CRC fields, each followed by {@link #TRAILING_BYTES} for the signal strength.</p>
 */
public final class AmberTransport implements Transport {

    public enum Mode {
        /** Meters using C1 and T1. A bit less sensitive than the other modes. */
        C_AND_T(0x09),
        /** C1, for example Kamstrup */
        C(0x0E),
        T(0x08),
        S(0x03);

        private final int code;

        Mode(int code) {
            this.code = code;
        }
    }

    /** Settings of the receiver as delivered */
    public static final SerialSettings SETTINGS = new SerialSettings(9600, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);

    /** The receiver adds the signal strength to each frame, see {@link #toDbm(int)}. */
    public static final int TRAILING_BYTES = 1;

    /** Signal strength if the receiver is not configured to report it. Actual values never get that low. */
    public static final int UNKNOWN_SIGNAL_STRENGTH = 0x80;

    private static final int START = 0xFF;
    private static final int CONFIRMATION = 0x80;
    private static final int DATA_INDICATION = 0x03;
    private static final int SET_MODE = 0x04;
    private static final int GET_SETTING = 0x0A;
    private static final int SETTING_COMMAND_OUTPUT = 5;
    private static final int SETTING_SIGNAL_STRENGTH = 69;

    // Start, command, length and checksum
    private static final int OVERHEAD = 4;
    private static final int ATTEMPTS = 3;
    private static final long TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(1);
    // Frames are written at once, the rest of an incomplete one does not come anymore
    private static final long STALE_NANOS = TimeUnit.MILLISECONDS.toNanos(200);

    private final Transport port;
    private final Mode mode;

    // Used by the thread of the port only
    private final byte[] input = new byte[1024];
    private int inputLength;
    private long lastInput;
    private final byte[] frame = new byte[256 + TRAILING_BYTES];

    // Guarded by this
    private int expected = -1;
    private byte[] confirmation;
    private IOException failure;

    private volatile boolean ready;
    private volatile boolean commandOutput;
    private volatile boolean signalStrength;

    /**
     * @param port has to be configured already, usually with {@link #SETTINGS}.
     */
    public AmberTransport(Transport port, Mode mode) {
        this.port = Objects.requireNonNull(port, "port");
        this.mode = Objects.requireNonNull(mode, "mode");
    }

    /**
     * @param value signal strength as reported by the receiver
     */
    public static double toDbm(int value) {
        return (value >= 128 ? value - 256 : value) / 2.0 - 74;
    }

    @Override
    public void open(TransportListener listener) throws IOException {
        ready = false;
        synchronized (this) {
            failure = null;
        }
        port.open(new TransportListener() {
            @Override
            public void received(byte[] data, int offset, int length) {
                AmberTransport.this.received(data, offset, length, listener);
            }

            @Override
            public void failed(IOException cause) {
                synchronized (AmberTransport.this) {
                    failure = cause;
                    AmberTransport.this.notifyAll();
                }
                // Otherwise open() reports it
                if (ready) {
                    listener.failed(cause);
                }
            }
        });
        try {
            commandOutput = readSetting(SETTING_COMMAND_OUTPUT) == 1;
            signalStrength = readSetting(SETTING_SIGNAL_STRENGTH) == 1;
            byte[] result = execute(SET_MODE, mode.code);
            if (result.length != 1 || result[0] != 0) {
                throw new IOException("The receiver does not support mode " + mode);
            }
            synchronized (this) {
                if (failure != null) {
                    throw new IOException(failure.getMessage(), failure);
                }
                ready = true;
            }
        } catch (IOException | RuntimeException e) {
            port.close();
            throw e;
        }
    }

    private int readSetting(int position) throws IOException {
        byte[] result = execute(GET_SETTING, position, 1);
        if (result.length != 3 || result[0] != position || result[1] != 1) {
            throw new IOException("Unexpected answer of the receiver to a request for setting " + position);
        }
        return result[2];
    }

    /**
     * @return data of the confirmation
     */
    private byte[] execute(int command, int... parameters) throws IOException {
        byte[] request = new byte[parameters.length + OVERHEAD];
        request[0] = (byte) START;
        request[1] = (byte) command;
        request[2] = (byte) parameters.length;
        for (int i = 0; i < parameters.length; i++) {
            request[3 + i] = (byte) parameters[i];
        }
        request[request.length - 1] = checksum(request, 0, request.length - 1);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            synchronized (this) {
                confirmation = null;
                expected = command | CONFIRMATION;
            }
            port.write(request, 0, request.length);
            byte[] result = awaitConfirmation();
            if (result != null) {
                return result;
            }
        }
        throw new IOException("No answer of an Amber receiver, check the port and its baud rate");
    }

    private synchronized byte[] awaitConfirmation() throws IOException {
        long deadline = System.nanoTime() + TIMEOUT_NANOS;
        try {
            while (confirmation == null) {
                if (failure != null) {
                    throw new IOException(failure.getMessage(), failure);
                }
                long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remaining <= 0) {
                    return null;
                }
                wait(remaining);
            }
            return confirmation;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for the receiver", e);
        } finally {
            expected = -1;
        }
    }

    private void received(byte[] data, int offset, int length, TransportListener listener) {
        long now = System.nanoTime();
        if (now - lastInput > STALE_NANOS) {
            inputLength = 0;
        }
        lastInput = now;
        while (length > 0) {
            int count = Math.min(length, input.length - inputLength);
            System.arraycopy(data, offset, input, inputLength, count);
            inputLength += count;
            offset += count;
            length -= count;
            // No message is longer than a third of the array, so there is always something to be consumed if it is full
            int consumed = process(listener);
            inputLength -= consumed;
            System.arraycopy(input, consumed, input, 0, inputLength);
        }
    }

    private int process(TransportListener listener) {
        int position = 0;
        while (position < inputLength) {
            int size = ready && !commandOutput ? processFrame(position, listener) : processMessage(position, listener);
            if (size == 0) {
                break;
            }
            position += size;
        }
        return position;
    }

    /**
     * Plain output: length field, content and optionally the signal strength, which is included in the length.
     *
     * @return number of bytes consumed, 0 if the frame is not complete.
     */
    private int processFrame(int position, TransportListener listener) {
        int length = input[position] & 0xFF;
        int size = 1 + length;
        if (size > inputLength - position) {
            return 0;
        }
        if (length > 0) {
            deliver(position + 1, length, listener);
        }
        return size;
    }

    /**
     * Command output and confirmations: start, command, length, data and checksum.
     */
    private int processMessage(int position, TransportListener listener) {
        if ((input[position] & 0xFF) != START) {
            return 1;
        }
        if (inputLength - position < 3) {
            return 0;
        }
        int command = input[position + 1] & 0xFF;
        // Frames received during the setup do not start a message
        if (command != DATA_INDICATION && (command & CONFIRMATION) == 0) {
            return 1;
        }
        int length = input[position + 2] & 0xFF;
        int size = length + OVERHEAD;
        if (size > inputLength - position) {
            return 0;
        }
        if (checksum(input, position, size - 1) != input[position + size - 1]) {
            return 1;
        }
        if (command != DATA_INDICATION) {
            confirm(command, position + 3, length);
        } else if (ready && length > 0) {
            deliver(position + 3, length, listener);
        }
        return size;
    }

    private synchronized void confirm(int command, int offset, int length) {
        if (command == expected) {
            confirmation = new byte[length];
            System.arraycopy(input, offset, confirmation, 0, length);
            notifyAll();
        }
    }

    /**
     * @param size number of bytes including the signal strength, which is the last one in both ways of output.
     */
    private void deliver(int offset, int size, TransportListener listener) {
        int length = signalStrength ? size - 1 : size;
        frame[0] = (byte) length;
        System.arraycopy(input, offset, frame, 1, length);
        frame[1 + length] = signalStrength ? input[offset + length] : (byte) UNKNOWN_SIGNAL_STRENGTH;
        listener.received(frame, 0, length + 1 + TRAILING_BYTES);
    }

    private static byte checksum(byte[] data, int offset, int length) {
        byte result = 0;
        for (int i = 0; i < length; i++) {
            result ^= data[offset + i];
        }
        return result;
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        port.write(data, offset, length);
    }

    @Override
    public boolean isOpen() {
        return ready && port.isOpen();
    }

    @Override
    public void close() throws IOException {
        ready = false;
        port.close();
    }

}
