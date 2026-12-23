// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

import com.sun.management.ThreadMXBean;
import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.iolink.protocol.IOLinkEvent;
import org.connectorio.pdk.iolink.transport.IOLinkTransport;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.connectorio.pdk.iolink.SimulatedDevice.hex;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Nothing may be allocated per message once everything is warmed up.
 */
class AllocationTest {

    private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final int ROUNDS = 5_000;

    private long sum;

    private interface Action {
        void run() throws Exception;
    }

    private static void assertNoAllocation(Action action) throws Exception {
        long thread = Thread.currentThread().getId();
        // The JVM allocates a bit on its own now and then. Anything allocated per message shows up in each of the
        // measurements, therefore a single one without any allocation is the proof.
        long minimum = Long.MAX_VALUE;
        for (int measurement = 0; measurement < 6; measurement++) {
            long before = THREADS.getThreadAllocatedBytes(thread);
            for (int i = 0; i < ROUNDS; i++) {
                action.run();
            }
            minimum = Math.min(minimum, THREADS.getThreadAllocatedBytes(thread) - before);
        }
        assertEquals(0, minimum, "bytes in " + ROUNDS + " rounds");
    }

    /**
     * Answers of a device without a minimum cycle time, prepared in advance. One octet of on-request data and two of
     * process data while it operates.
     */
    private static final class Loopback implements IOLinkTransport {
        private static final int[] PAGE = {0, 0, 0, 0x01, 0x11, 0x10, 0x10, 1, 0x36, 0, 0, 1, 0, 0, 0, 0};
        private static final byte[] PARAMETER = hex("D4" + "4142" + "D7");
        private static final byte[] EVENT = hex("81" + "F45111");

        private final byte[] answer = new byte[4];
        private boolean operates;
        private boolean event;
        private TransportListener listener;

        @Override
        public void wakeUp() {
        }

        @Override
        public void setSpeed(IOLinkSpeed speed) {
        }

        @Override
        public void open(TransportListener listener) {
            this.listener = listener;
        }

        @Override
        public void write(byte[] data, int offset, int length) {
            int control = data[offset] & 0xFF;
            int address = control & 0x1F;
            boolean processData = operates;
            int size = 0;
            if (control == 0x20 && data[offset + length - 1] == (byte) 0x99) {
                operates = true;
            } else if (control == 0x40) {
                event = false;
            }
            if ((control & 0x80) != 0) {
                int channel = control >> 5 & 3;
                answer[size++] = (byte) (channel == 1 ? PAGE[address & 0x0F] : channel == 2 ? EVENT[address]
                    : address == 0x10 ? PARAMETER[0] : address < 4 ? PARAMETER[address] : 0);
            }
            if (processData) {
                answer[size++] = 0x12;
                answer[size++] = 0x34;
            }
            int value = 0x52 ^ (event ? 0x80 : 0);
            for (int i = 0; i < size; i++) {
                value ^= answer[i] & 0xFF;
            }
            int check = (value >> 7 ^ value >> 5 ^ value >> 3 ^ value >> 1) & 1;
            check = check << 1 | (value >> 6 ^ value >> 4 ^ value >> 2 ^ value) & 1;
            for (int shift = 6; shift >= 0; shift -= 2) {
                check = check << 1 | (value >> shift + 1 ^ value >> shift) & 1;
            }
            answer[size++] = (byte) ((event ? 0x80 : 0) | check);
            listener.received(answer, 0, size);
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {
        }
    }

    @Test
    void operatingDevice() throws Exception {
        Loopback device = new Loopback();
        IOLinkMaster master = new IOLinkMaster(device);
        master.open();
        assertEquals(IOLinkResult.OK, master.connect());
        assertEquals(IOLinkResult.OK, master.operate());
        byte[] output = new byte[2];
        ByteSlice value = new ByteSlice();
        IOLinkEventHandler handler = event -> sum += event.getCode();
        // Waiting for the next cycle would take most of the time, so everything is measured at once
        int rounds = 0;
        long thread = Thread.currentThread().getId();
        long minimum = Long.MAX_VALUE;
        for (int measurement = 0; measurement < 8; measurement++) {
            long before = THREADS.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 100; i++) {
                output[0] = (byte) i;
                master.setOutput(output, 0, 2);
                boolean valid = master.exchange() == IOLinkResult.OK && master.isInputValid();
                valid &= master.readParameter(16, 0, value) == IOLinkResult.OK && value.length() == 2;
                device.event = true;
                valid &= master.exchange() == IOLinkResult.OK && master.isEventPending();
                valid &= master.readEvents(handler) == IOLinkResult.OK && !master.isEventPending();
                rounds += valid ? 1 : 0;
            }
            minimum = Math.min(minimum, THREADS.getThreadAllocatedBytes(thread) - before);
        }
        assertEquals(800, rounds);
        assertEquals(800 * 0x5111L, sum);
        assertEquals(0, minimum);
    }

    @Test
    void generatedClasses() throws Exception {
        byte[] data = hex("F45111");
        ReadBuffer input = new ReadBuffer();
        IOLinkEvent event = new IOLinkEvent();
        assertNoAllocation(() -> {
            event.parse(input.wrap(data, 0, data.length));
            sum += event.getCode();
        });
    }

}
