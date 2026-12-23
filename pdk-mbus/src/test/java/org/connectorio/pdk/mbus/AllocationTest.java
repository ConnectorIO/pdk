// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus;

import com.sun.management.ThreadMXBean;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.WriteBuffer;
import org.connectorio.pdk.mbus.decoder.MBusRecord;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.decoder.MBusTelegramDecoder;
import org.connectorio.pdk.mbus.protocol.MBusFrame;
import org.connectorio.pdk.mbus.protocol.WMBusFrameFormatA;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.transport.MBusTransport;
import org.connectorio.pdk.mbus.wired.MBusMaster;
import org.connectorio.pdk.mbus.wireless.WMBusFrameFormat;
import org.connectorio.pdk.mbus.wireless.WMBusReceiver;
import org.connectorio.pdk.mbus.wireless.WirelessStick;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.management.ManagementFactory;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Nothing may be allocated per frame once everything is warmed up. Cryptography is excluded.
 */
class AllocationTest {

    private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final int ROUNDS = 20_000;

    // Numbers, a scaled duration, dates, text, an own unit, tariffs and an error
    private static final String RECORDS = "0413" + "39300000" + "0223" + "0200" + "046D" + "32371F15" + "0DFD0C05" + "312E322E33"
        + "027C03485225" + "D411" + "0A5A" + "5602" + "841001" + "01000000" + "0513" + "0000C03F" + "0493" + "1500000000" + "0C13" + "EEEEEEEE";

    private long sum;

    private interface Action {
        void run() throws Exception;
    }

    private final MBusHandler consumer = telegram -> {
        for (int i = 0; i < telegram.getRecords().size(); i++) {
            MBusRecord record = telegram.getRecords().get(i);
            sum += record.isNumber() ? (long) record.doubleValue() : record.getYear();
            sum += record.getStorageNumber() + record.getQuantity().ordinal() + record.getQualifierCount();
        }
        sum += telegram.getAddress() == null ? 0 : telegram.getAddress().toLong();
    };

    private static void assertNoAllocation(Action action) throws Exception {
        long thread = Thread.currentThread().getId();
        // The JVM allocates a bit on its own now and then, for example while it is compiling. Anything allocated per frame
        // shows up in each of the measurements, therefore a single one without any allocation is the proof.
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

    @Test
    void allocationsAreDetected() {
        AssertionError error = assertThrows(AssertionError.class, () -> assertNoAllocation(() -> sum += new byte[16 + (int) (sum & 1)].hashCode()));
        assertTrue(error.getMessage().contains("rounds"));
    }

    /** Answers in the calling thread without allocating anything on its own. */
    private static final class Loopback implements MBusTransport {
        private static final byte[] ACKNOWLEDGE = {(byte) 0xE5};
        private final byte[] response;
        private TransportListener listener;

        private Loopback(byte[] response) {
            this.response = response;
        }

        @Override
        public void open(TransportListener listener) {
            this.listener = listener;
        }

        @Override
        public void write(byte[] data, int offset, int length) {
            byte[] answer = length != 5 || data[1] == 0x40 ? ACKNOWLEDGE : response;
            listener.received(answer, 0, answer.length);
        }

        @Override
        public void setBaudRate(int baudRate) {
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() throws IOException {
        }
    }

    @Test
    void wirelessFrames() throws Exception {
        String content = "44" + "2D2C" + "78563412" + "1B" + "07" + "7A01000000" + RECORDS;
        byte[] frame = hex(String.format("%02X", content.length() / 2) + content);
        Loopback transport = new Loopback(frame);
        WMBusReceiver receiver = new WMBusReceiver(transport, WMBusFrameFormat.NO_CRC, 0, new MBusKeyStore(), consumer);
        receiver.open();
        assertNoAllocation(() -> {
            transport.listener.received(frame, 0, frame.length);
            assertEquals(MBusResult.OK, receiver.poll(1000));
        });
    }

    @Test
    void framesOfSticks() throws Exception {
        String content = "44" + "2D2C" + "78563412" + "1B" + "07" + "7A01000000" + RECORDS;
        String length = String.format("%02X", content.length() / 2);
        for (WirelessStick stick : WirelessStick.all(length, content)) {
            WMBusReceiver receiver = new WMBusReceiver(stick.transport, new MBusKeyStore(), telegram -> {
                consumer.onTelegram(telegram);
                sum += (long) stick.transport.getSignalStrength(telegram.getTrailer());
            });
            receiver.open();
            // Frames which arrived during the setup
            while (receiver.poll(1) == MBusResult.OK) {
                sum++;
            }
            assertNoAllocation(() -> {
                stick.receive();
                assertEquals(MBusResult.OK, receiver.poll(1000));
            });
        }
    }

    @Test
    void damagedWirelessFrames() throws Exception {
        byte[] damaged = hex(OMS_PROFILE_A);
        damaged[15] ^= 1;
        Loopback transport = new Loopback(damaged);
        WMBusReceiver receiver = new WMBusReceiver(transport, WMBusFrameFormat.A, 0, new MBusKeyStore(), consumer);
        receiver.open();
        // Followed by zeros, otherwise the receiver would wait for the rest of what looks like a longer frame
        byte[] valid = hex(OMS_PROFILE_A + "00".repeat(300));
        assertNoAllocation(() -> {
            transport.listener.received(damaged, 0, damaged.length);
            transport.listener.received(valid, 0, valid.length);
            // There is no key, so it ends before cryptography
            assertEquals(MBusResult.KEY_MISSING, receiver.poll(1000));
        });
    }

    @Test
    void wiredReadout() throws Exception {
        byte[] response = hex(longFrame("0805" + "72785634122D2C1B0401000000" + RECORDS));
        MBusMaster master = new MBusMaster(new Loopback(response), new MBusKeyStore());
        master.open();
        assertNoAllocation(() -> assertEquals(MBusResult.OK, master.read(5, consumer)));
        MBusAddress address = MBusAddress.parse("12345678");
        assertNoAllocation(() -> assertEquals(MBusResult.OK, master.read(address, consumer)));
    }

    @Test
    void compactFramesAndFragments() throws Exception {
        MBusTelegramDecoder decoder = new MBusTelegramDecoder(new MBusKeyStore());
        MBusTelegram telegram = new MBusTelegram();
        // Decrypted content of the MULTICAL 21 frame
        byte[] compact = hex("79" + "6821" + "7E8E" + "01000000000000000000");
        decoder.learnFormat(hex(MULTICAL_21_FORMAT));
        byte[] first = hex("90" + "02" + "0140" + "78" + "0413");
        byte[] second = hex("90" + "02" + "0200" + "39300000");
        assertNoAllocation(() -> {
            assertEquals(MBusResult.OK, decoder.decode(compact, 0, compact.length, null, 1, telegram));
            assertEquals(MBusResult.INCOMPLETE, decoder.decode(first, 0, first.length, null, 1, telegram));
            assertEquals(MBusResult.OK, decoder.decode(second, 0, second.length, null, 1, telegram));
            consumer.onTelegram(telegram);
        });
    }

    @Test
    void generatedClasses() throws Exception {
        byte[] wired = hex(OMS_PROFILE_B_WIRED);
        byte[] wireless = hex(OMS_PROFILE_B);
        ReadBuffer input = new ReadBuffer();
        WriteBuffer output = new WriteBuffer(256);
        MBusFrame frame = new MBusFrame();
        WMBusFrameFormatA formatA = new WMBusFrameFormatA();
        assertNoAllocation(() -> {
            frame.parse(input.wrap(wired, 0, wired.length));
            frame.serialize(output.clear());
            formatA.parse(input.wrap(wireless, 0, wireless.length));
            formatA.serialize(output.clear());
            try {
                frame.parse(input.wrap(wired, 0, 20));
            } catch (ParseException e) {
                sum++;
            }
        });
    }

}
