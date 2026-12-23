// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * What receivers controlled by commands have in common. The setup is done by the thread which opens the transport,
 * everything received is processed by the thread of the port.
 *
 * <p>The listener gets frames without CRC fields, each followed by one byte for the signal strength.</p>
 */
abstract class CommandTransport implements WMBusTransport {

    /** Time to wait for an answer */
    static final long TIMEOUT_MILLIS = 1000;

    private static final int ATTEMPTS = 3;
    // Messages are written at once, the rest of an incomplete one does not come anymore
    private static final long STALE_NANOS = TimeUnit.MILLISECONDS.toNanos(200);
    private static final int NOTHING = -1;

    final WMBusMode mode;
    private final String name;
    private final SerialTransport port;
    private final SerialSettings settings;
    private final int unknownSignalStrength;

    // Used by the thread of the port only
    private final byte[] input = new byte[1024];
    private int inputLength;
    private long lastInput;
    private final byte[] frame = new byte[1 + 255 + 1];

    // Guarded by this
    private final byte[] answer = new byte[1024];
    private int answerLength;
    private boolean answered;
    private long lastAnswer;
    private int expected = NOTHING;
    private IOException failure;
    private boolean closed;

    private volatile TransportListener listener;
    private volatile boolean ready;

    /**
     * @param name used by messages
     * @param unknownSignalStrength value which is never reported by the receiver
     */
    CommandTransport(String name, SerialTransport port, SerialSettings settings, WMBusMode mode, int unknownSignalStrength) {
        this.name = name;
        this.port = Objects.requireNonNull(port, "port");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.mode = Objects.requireNonNull(mode, "mode");
        this.unknownSignalStrength = unknownSignalStrength;
    }

    /**
     * Sets up the receiver. The port is open.
     */
    abstract void initialize() throws IOException;

    /**
     * Processes what was received, called by the thread of the port.
     *
     * @param end end of the data
     * @return number of bytes consumed, 0 if there are not enough of them. No message may be longer than a third of the
     * array.
     */
    abstract int process(byte[] input, int position, int end);

    /**
     * @param value signal strength as reported by the receiver
     */
    abstract double toDbm(int value);

    @Override
    public final void open(TransportListener listener) throws IOException {
        if (port.isOpen()) {
            throw new IOException("The port is already open");
        }
        ready = false;
        this.listener = listener;
        inputLength = 0;
        synchronized (this) {
            failure = null;
            closed = false;
        }
        port.configure(settings);
        port.open(new TransportListener() {
            @Override
            public void received(byte[] data, int offset, int length) {
                CommandTransport.this.received(data, offset, length);
            }

            @Override
            public void failed(IOException cause) {
                synchronized (CommandTransport.this) {
                    failure = cause;
                    CommandTransport.this.notifyAll();
                }
                // Otherwise open() reports it
                if (ready) {
                    listener.failed(cause);
                }
            }
        });
        try {
            initialize();
            synchronized (this) {
                checkState();
                ready = true;
            }
        } catch (IOException | RuntimeException e) {
            port.close();
            throw e;
        }
    }

    private void checkState() throws IOException {
        if (failure != null) {
            throw new IOException(failure.getMessage(), failure);
        }
        if (closed) {
            throw new IOException("The transport was closed during the setup of the receiver");
        }
    }

    final boolean isReady() {
        return ready;
    }

    /**
     * Sends a command and waits for its answer. Tries again if there is none.
     *
     * @param key identifies the answer, see {@link #answer}
     */
    final byte[] execute(byte[] request, int key) throws IOException {
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            clearAnswer(key);
            port.write(request, 0, request.length);
            byte[] result = awaitAnswer(0, 0, TIMEOUT_MILLIS);
            if (result != null) {
                return result;
            }
        }
        throw noAnswer();
    }

    final IOException noAnswer() {
        return new IOException("No answer of a receiver of type " + name + ", check the port and its baud rate");
    }

    /**
     * Drops what was collected before.
     */
    final synchronized void clearAnswer(int key) {
        expected = key;
        answered = false;
        answerLength = 0;
    }

    /**
     * Passes an answer to the waiting thread. Only the first one with the expected key counts.
     */
    final synchronized void answer(int key, byte[] data, int offset, int length) {
        if (key == expected) {
            expected = NOTHING;
            collect(data, offset, length);
        }
    }

    /**
     * Passes any data to the waiting thread, for receivers which do not mark their answers.
     */
    final synchronized void collect(byte[] data, int offset, int length) {
        if (length > answer.length - answerLength) {
            answerLength = 0;
        }
        System.arraycopy(data, offset, answer, answerLength, length);
        answerLength += length;
        answered = true;
        lastAnswer = System.nanoTime();
        notifyAll();
    }

    /**
     * @param minimum number of bytes needed
     * @param quietMillis time without further data
     * @return everything collected, null after the timeout.
     */
    final synchronized byte[] awaitAnswer(int minimum, long quietMillis, long timeoutMillis) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (true) {
            checkState();
            long now = System.nanoTime();
            long remaining = deadline - now;
            if (answered && answerLength >= minimum) {
                long quiet = lastAnswer + TimeUnit.MILLISECONDS.toNanos(quietMillis) - now;
                if (quiet <= 0) {
                    return Arrays.copyOf(answer, answerLength);
                }
                remaining = Math.min(remaining, quiet);
            }
            if (remaining <= 0) {
                return null;
            }
            waitFor(remaining);
        }
    }

    /**
     * Waits even if there are data. Ends early if the port fails or is closed.
     */
    final synchronized void pause(long millis) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        for (long remaining = deadline - System.nanoTime(); remaining > 0; remaining = deadline - System.nanoTime()) {
            checkState();
            waitFor(remaining);
        }
    }

    private void waitFor(long nanos) throws IOException {
        try {
            TimeUnit.NANOSECONDS.timedWait(this, nanos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for the receiver", e);
        }
    }

    private void received(byte[] data, int offset, int length) {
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
            // Messages are much shorter than the array, so there is always something to be consumed if it is full
            int position = 0;
            while (position < inputLength) {
                int size = process(input, position, inputLength);
                if (size == 0) {
                    break;
                }
                position += size;
            }
            inputLength -= position;
            System.arraycopy(input, position, input, 0, inputLength);
        }
    }

    /**
     * Processes output without any framing: length field, content and optionally the signal strength, which is included in
     * the length.
     *
     * @return number of bytes consumed, 0 if the frame is not complete.
     */
    final int processFrame(byte[] input, int position, int end, boolean signalStrength) {
        int length = input[position] & 0xFF;
        int size = 1 + length;
        if (size > end - position) {
            return 0;
        }
        deliver(input, position + 1, length, signalStrength);
        return size;
    }

    /**
     * @param length number of bytes including the signal strength
     * @param signalStrength whether the last byte is the signal strength
     */
    final void deliver(byte[] data, int offset, int length, boolean signalStrength) {
        int contentLength = signalStrength ? length - 1 : length;
        deliver(data, offset, contentLength, signalStrength && length > 0 ? data[offset + contentLength] & 0xFF : unknownSignalStrength);
    }

    /**
     * Passes a frame to the listener, unless the setup is still going on.
     *
     * @param length number of bytes of the frame without its length field
     */
    final void deliver(byte[] data, int offset, int length, int signalStrength) {
        if (!ready || length <= 0) {
            return;
        }
        frame[0] = (byte) length;
        System.arraycopy(data, offset, frame, 1, length);
        frame[1 + length] = (byte) signalStrength;
        listener.received(frame, 0, length + 2);
    }

    @Override
    public final void write(byte[] data, int offset, int length) throws IOException {
        port.write(data, offset, length);
    }

    @Override
    public final WMBusFrameFormat getFrameFormat() {
        return WMBusFrameFormat.NO_CRC;
    }

    @Override
    public final int getTrailingBytes() {
        return 1;
    }

    @Override
    public final double getSignalStrength(ByteSlice trailer) {
        int value = trailer.getUnsigned(0);
        return value == unknownSignalStrength ? Double.NaN : toDbm(value);
    }

    @Override
    public final boolean isOpen() {
        return ready && port.isOpen();
    }

    @Override
    public final void close() throws IOException {
        ready = false;
        synchronized (this) {
            closed = true;
            notifyAll();
        }
        port.close();
    }

    @Override
    public final String toString() {
        return name + " receiver, mode " + mode + ", " + settings;
    }

}
