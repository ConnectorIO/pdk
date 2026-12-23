// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Random;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class RingBufferTest {

    private static long in(long millis) {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
    }

    @Test
    void wrapsAround() {
        RingBuffer buffer = new RingBuffer(5);
        assertEquals(8, buffer.capacity());
        byte[] target = new byte[6];
        for (int i = 0; i < 100; i++) {
            byte value = (byte) i;
            assertTrue(buffer.write(new byte[]{value, 1, 2, 3, 4, value}, 0, 6));
            assertEquals(6, buffer.available());
            assertEquals(i, buffer.peek(5));
            buffer.copyTo(target, 0, 6);
            assertArrayEquals(new byte[]{value, 1, 2, 3, 4, value}, target);
            buffer.skip(6);
        }
        assertThrows(IndexOutOfBoundsException.class, () -> buffer.skip(1));
    }

    @Test
    void noByteIsLostBetweenThreads() throws Exception {
        RingBuffer buffer = new RingBuffer(64);
        int total = 5_000_000;
        Thread writer = new Thread(() -> {
            Random random = new Random(1);
            byte[] data = new byte[200];
            int sent = 0;
            while (sent < total) {
                int length = Math.min(1 + random.nextInt(data.length), total - sent);
                for (int i = 0; i < length; i++) {
                    data[i] = (byte) ((sent + i) * 31);
                }
                buffer.write(data, 0, length);
                sent += length;
            }
        });
        writer.start();
        Random random = new Random(2);
        byte[] data = new byte[64];
        int received = 0;
        while (received < total) {
            int length = Math.min(1 + random.nextInt(64), total - received);
            assertTrue(buffer.await(length, in(10_000)));
            buffer.copyTo(data, 0, length);
            buffer.skip(length);
            for (int i = 0; i < length; i++) {
                if (data[i] != (byte) ((received + i) * 31)) {
                    fail("Unexpected value at " + (received + i));
                }
            }
            received += length;
        }
        writer.join();
        assertEquals(0, buffer.available());
        assertTrue(buffer.stalls() > 0);
    }

    @Test
    void waitingEnds() {
        RingBuffer buffer = new RingBuffer(8);
        assertFalse(buffer.await(1, in(20)));
        Thread.currentThread().interrupt();
        assertFalse(buffer.await(1, in(10_000)));
        assertTrue(Thread.interrupted());
        new Thread(buffer::close).start();
        assertFalse(buffer.await(1, in(10_000)));
        assertFalse(buffer.write(new byte[1], 0, 1));
    }

    @Test
    void closeReleasesWriter() throws Exception {
        RingBuffer buffer = new RingBuffer(8);
        boolean[] result = {true};
        Thread writer = new Thread(() -> result[0] = buffer.write(new byte[20], 0, 20));
        writer.start();
        while (buffer.stalls() == 0) {
            Thread.sleep(1);
        }
        buffer.close();
        writer.join(5000);
        assertFalse(writer.isAlive());
        assertFalse(result[0]);
    }

}
