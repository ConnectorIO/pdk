// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

import java.util.concurrent.locks.LockSupport;

/**
 * Hands bytes over from one writing thread to one reading thread. Unread data is never overwritten: the writer waits
 * for free space. Nothing is allocated after construction.
 */
public final class RingBuffer {

    // The waiting side is woken up explicitly, this only limits the damage if its thread is interrupted or replaced.
    private static final long MAXIMUM_PARK_NANOS = 100_000_000;

    private final byte[] data;
    private final int mask;
    private volatile long written;
    private volatile long read;
    private volatile long stalls;
    private volatile boolean closed;
    private volatile Thread waitingReader;
    private volatile Thread waitingWriter;

    /**
     * @param capacity number of bytes, rounded up to a power of two.
     */
    public RingBuffer(int capacity) {
        if (capacity < 1 || capacity > 1 << 30) {
            throw new IllegalArgumentException("Invalid capacity " + capacity);
        }
        int size = capacity == 1 ? 1 : Integer.highestOneBit(capacity - 1) << 1;
        data = new byte[size];
        mask = size - 1;
    }

    public int capacity() {
        return data.length;
    }

    /**
     * Called by the writer. Waits until everything is stored.
     *
     * @return false if the buffer was closed, the data is incomplete then.
     */
    public boolean write(byte[] source, int offset, int length) {
        long position = written;
        boolean stalled = false;
        while (length > 0) {
            if (closed) {
                return false;
            }
            int free = data.length - (int) (position - read);
            if (free == 0) {
                if (!stalled) {
                    stalled = true;
                    stalls = stalls + 1;
                }
                waitingWriter = Thread.currentThread();
                if (position - read == data.length && !closed) {
                    LockSupport.parkNanos(this, MAXIMUM_PARK_NANOS);
                }
                waitingWriter = null;
                continue;
            }
            int index = (int) position & mask;
            int count = Math.min(Math.min(length, free), data.length - index);
            System.arraycopy(source, offset, data, index, count);
            position += count;
            offset += count;
            length -= count;
            written = position;
            wakeUp(waitingReader);
        }
        return !closed;
    }

    /**
     * @return how many times the writer had to wait because the reader was too slow
     */
    public long stalls() {
        return stalls;
    }

    /**
     * Called by the reader.
     *
     * @return number of bytes which can be read
     */
    public int available() {
        return (int) (written - read);
    }

    /**
     * Waits for data. Interrupting the thread ends the wait, the interrupted status is preserved.
     *
     * @param count number of bytes needed
     * @param deadline {@link System#nanoTime()} at which to give up
     * @return true if there are at least that many bytes
     */
    public boolean await(int count, long deadline) {
        while (available() < count) {
            long remaining = deadline - System.nanoTime();
            if (closed || remaining <= 0 || Thread.currentThread().isInterrupted()) {
                return false;
            }
            waitingReader = Thread.currentThread();
            if (available() < count && !closed) {
                LockSupport.parkNanos(this, Math.min(remaining, MAXIMUM_PARK_NANOS));
            }
            waitingReader = null;
        }
        return true;
    }

    /**
     * @param index index relative to the first unread byte, has to be less than {@link #available()}.
     */
    public int peek(int index) {
        return data[(int) (read + index) & mask] & 0xFF;
    }

    /**
     * Copies unread data without consuming it.
     */
    public void copyTo(byte[] target, int offset, int length) {
        if (length > available()) {
            throw new IndexOutOfBoundsException("length " + length + " of " + available());
        }
        int index = (int) read & mask;
        int count = Math.min(length, data.length - index);
        System.arraycopy(data, index, target, offset, count);
        System.arraycopy(data, 0, target, offset + count, length - count);
    }

    public void skip(int length) {
        if (length < 0 || length > available()) {
            throw new IndexOutOfBoundsException("length " + length + " of " + available());
        }
        read = read + length;
        wakeUp(waitingWriter);
    }

    /**
     * Drops all unread data.
     */
    public void clear() {
        skip(available());
    }

    /**
     * Releases both sides. Data which was already written can still be read.
     */
    public void close() {
        closed = true;
        wakeUp(waitingReader);
        wakeUp(waitingWriter);
    }

    public boolean isClosed() {
        return closed;
    }

    private static void wakeUp(Thread thread) {
        if (thread != null) {
            LockSupport.unpark(thread);
        }
    }

}
