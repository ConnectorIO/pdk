// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.mbus.*;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class WMBusReceiverTest {

    private final List<String> events = new ArrayList<>();
    private final MemoryTransport transport = new MemoryTransport(request -> null);
    private MBusTelegram last;
    private final MBusHandler handler = new MBusHandler() {
        @Override
        public void onTelegram(MBusTelegram telegram) {
            last = telegram.copy();
            events.add(telegram.getAddress().toString());
        }

        @Override
        public void onRejected(MBusResult result, MBusAddress sender) {
            events.add(result + " " + sender);
        }
    };

    private WMBusReceiver receiver(WMBusFrameFormat format, int trailingBytes) throws IOException {
        MBusKeyStore keys = new MBusKeyStore().setDefault(OMS_MASTER_KEY).add("63714545", MULTICAL_21_KEY);
        WMBusReceiver receiver = new WMBusReceiver(transport, format, trailingBytes, keys, handler);
        receiver.learnFormat(hex(MULTICAL_21_FORMAT));
        receiver.open();
        return receiver;
    }

    @Test
    void formatA() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.A, 0);
        transport.receive(hex("0011FF" + OMS_PROFILE_B + OMS_PROFILE_D));
        assertEquals(MBusResult.OK, receiver.poll(1000));
        assertEquals(MBusResult.OK, receiver.poll(1000));
        assertEquals(MBusResult.TIMEOUT, receiver.poll(1));
        assertEquals(List.of("12345678.ELS.33.03", "12345678.ELS.33.03"), events);
    }

    @Test
    void fragments() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.A, 0);
        transport.receive(hex(String.join("", OMS_PROFILE_B_FRAGMENTS)));
        assertEquals(MBusResult.INCOMPLETE, receiver.poll(1000));
        assertEquals(MBusResult.INCOMPLETE, receiver.poll(1000));
        assertEquals(MBusResult.OK, receiver.poll(1000));
        assertTrue(last.isAuthenticated());
    }

    @Test
    void formatBWithTrailingBytesInPieces() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.B, 2);
        byte[] data = hex(MULTICAL_21 + "A980");
        Thread thread = new Thread(() -> {
            for (byte value : data) {
                transport.receive(new byte[]{value});
                Thread.yield();
            }
        });
        thread.start();
        assertEquals(MBusResult.OK, receiver.poll(5000));
        thread.join();
        assertEquals("A980", last.getTrailer().toHexString());
        assertEquals(List.of("63714545.KAM.1B.16"), events);
    }

    @Test
    void withoutCrc() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.NO_CRC, 0);
        String content = "44" + "2D2C" + "78563412" + "1B" + "07" + "78" + "041339300000";
        transport.receive(hex(String.format("%02X", content.length() / 2) + content));
        assertEquals(MBusResult.OK, receiver.poll(1000));
        assertEquals("VOLUME=12.345 m³", last.getRecords().get(0).toString());
    }

    @Test
    void damagedFrameDoesNotHideTheNextOne() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.B, 0);
        byte[] damaged = hex(MULTICAL_21);
        damaged[20] ^= 0x10;
        transport.receive(damaged);
        transport.receive(hex(MULTICAL_21));
        assertEquals(MBusResult.OK, receiver.poll(5000));
        assertTrue(receiver.getChecksumErrors() > 0);
        assertEquals(1, events.size());
    }

    @Test
    void truncatedFrameDoesNotBlockLaterOnes() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.B, 0);
        // Announces 250 bytes which never arrive
        transport.receive(hex("FA44"));
        transport.receive(hex(MULTICAL_21));
        assertEquals(MBusResult.OK, receiver.poll(5000));
    }

    @Test
    void framesOfOthersAreReported() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.A, 0);
        transport.receive(hex(OMS_PROFILE_A));
        assertEquals(MBusResult.WRONG_KEY, receiver.poll(1000));
        assertEquals(List.of("WRONG_KEY 12345678.ELS.33.03"), events);
    }

    @Test
    void frameSentToMeterIsIgnored() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.NO_CRC, 0);
        transport.receive(hex("0A" + "5B" + "2D2C" + "78563412" + "1B" + "07" + "78"));
        assertEquals(MBusResult.TIMEOUT, receiver.poll(20));
        assertTrue(events.isEmpty());
    }

    @Test
    void closeEndsRun() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.A, 0);
        Thread thread = new Thread(() -> {
            try {
                receiver.run();
            } catch (IOException e) {
                events.add("failed");
            }
        });
        thread.start();
        Thread.sleep(50);
        receiver.close();
        thread.join(5000);
        assertFalse(thread.isAlive());
        assertTrue(events.isEmpty());
        assertEquals(MBusResult.DISCONNECTED, receiver.poll(10));
    }

    @Test
    void failureOfTransportIsReported() throws Exception {
        WMBusReceiver receiver = receiver(WMBusFrameFormat.A, 0);
        transport.fail(new IOException("unplugged"));
        assertThrows(IOException.class, () -> receiver.poll(1000));
    }

}
