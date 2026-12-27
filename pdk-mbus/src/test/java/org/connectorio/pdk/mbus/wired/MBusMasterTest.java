// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wired;

import org.connectorio.pdk.mbus.*;
import org.connectorio.pdk.mbus.decoder.MBusQuantity;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.connectorio.pdk.mbus.TestFrames.longFrame;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class MBusMasterTest {

    private static final String HEADER = "72" + "78563412" + "2D2C" + "1B" + "04" + "01" + "00" + "0000";
    // 1F: more records follow
    private static final String FIRST = longFrame("0805" + HEADER + "041339300000" + "1F");
    private static final String SECOND = longFrame("0805" + HEADER + "0A5A5602");

    private final List<MBusTelegram> telegrams = new ArrayList<>();
    private final MBusHandler handler = telegram -> telegrams.add(telegram.copy());
    private final MBusKeyStore keys = new MBusKeyStore();

    private MemoryTransport transport;

    private MBusMaster master(Function<String, String> meter) throws IOException {
        transport = new MemoryTransport(meter);
        MBusMaster master = new MBusMaster(transport, keys).setResponseTimeout(50);
        master.open();
        return master;
    }

    @Test
    void readsAllTelegramsOfPrimaryAddress() throws Exception {
        MBusMaster master = master(request -> {
            switch (request) {
                case "1040054516": return "E5";
                case "107B058016": return FIRST;
                case "105B056016": return SECOND;
                default: return null;
            }
        });
        assertEquals(MBusResult.OK, master.read(5, handler));
        assertEquals(2, telegrams.size());
        assertEquals("12345678.KAM.1B.04", telegrams.get(0).getAddress().toString());
        assertEquals(12.345, telegrams.get(0).find(MBusQuantity.VOLUME).doubleValue());
        assertEquals(25.6, telegrams.get(1).find(MBusQuantity.FLOW_TEMPERATURE).doubleValue());
        assertEquals(List.of("1040054516", "107B058016", "105B056016"), transport.written);

        // Known meter, no need for another reset
        assertEquals(MBusResult.OK, master.read(5, handler));
        assertEquals(5, transport.written.size());
    }

    @Test
    void selectsSecondaryAddress() throws Exception {
        MBusMaster master = master(request -> {
            if (request.startsWith("680B0B6853FD52")) {
                return "E5";
            }
            return request.equals("107BFD7816") ? SECOND : null;
        });
        assertEquals(MBusResult.OK, master.read(MBusAddress.parse("12345678.KAM"), handler));
        assertEquals(1, telegrams.size());
        assertEquals(longFrame("53FD52" + "78563412" + "2D2C" + "FF" + "FF"), transport.written.get(0));
    }

    @Test
    void findsAllMeters() throws Exception {
        // The last two have the same number, one is encrypted
        String encrypted = "78563412" + "93153303";
        List<String> meters = List.of("01000010" + "2D2C1B16", "02000010" + "2D2C1B16", "55555555" + "2D2C3004", encrypted,
            "99999999" + "2D2C1B16", "99999999" + "2D2C1B06");
        List<String> selected = new ArrayList<>();
        MBusMaster master = master(request -> {
            if (request.startsWith("680B0B6853FD52")) {
                selected.clear();
                meters.stream().filter(meter -> MBusMasterTest.matches(request.substring(14, 30), meter)).forEach(selected::add);
                // Responses of two meters are identical, but might not arrive at the same time
                return selected.isEmpty() ? null : selected.size() == 2 ? "E1" : "E5";
            }
            if (!request.equals("107BFD7816") || selected.isEmpty()) {
                return null;
            }
            if (selected.size() > 1) {
                return "68FFFF4068";
            }
            return selected.get(0).equals(encrypted) ? TestFrames.OMS_PROFILE_B_WIRED : longFrame("0805" + "72" + selected.get(0) + "01000000" + "0A5A5602");
        }).setResponseTimeout(5).setRetries(0);
        List<String> found = new ArrayList<>();
        master.search(new MBusHandler() {
            @Override
            public void onTelegram(MBusTelegram telegram) {
                found.add(telegram.getAddress().toString());
            }

            @Override
            public void onRejected(MBusResult result, MBusAddress address) {
                found.add(result + " " + address);
            }
        });
        assertEquals(List.of("10000001.KAM.1B.16", "10000002.KAM.1B.16", "KEY_MISSING 12345678.ELS.33.03", "55555555.KAM.30.04",
            "TIMEOUT " + new MBusAddress().set(0x99999999L, 0xFFFF, 0xFF, 0xFF)), found);
        assertEquals("1040FD3D16", transport.written.get(transport.written.size() - 1));
    }

    @Test
    void searchOfSilentBusEndsImmediately() throws Exception {
        MBusMaster master = master(request -> null).setRetries(0);
        master.search(handler);
        assertEquals(2, transport.written.size());
        assertEquals(0, telegrams.size());
    }

    private static boolean matches(String selection, String meter) {
        for (int i = 0; i < meter.length(); i++) {
            if (selection.charAt(i) != 'F' && selection.charAt(i) != meter.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    @Test
    void decryptsResponse() throws Exception {
        MBusMaster master = master(request -> request.startsWith("1040") ? "E5" : TestFrames.OMS_PROFILE_B_WIRED);
        assertEquals(MBusResult.KEY_MISSING, master.read(3, handler));
        keys.add("12345678", TestFrames.OMS_MASTER_KEY);
        assertEquals(MBusResult.OK, master.read(3, handler));
        assertEquals(28504.27, telegrams.get(0).find(MBusQuantity.VOLUME).doubleValue());
    }

    @Test
    void repeatsRequestAndSurvivesNoise() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        MBusMaster master = master(request -> {
            if (request.startsWith("1040")) {
                return "E5";
            }
            // No response, then one preceded by garbage
            return requests.incrementAndGet() == 1 ? null : "FF6800" + SECOND;
        });
        assertEquals(MBusResult.OK, master.read(5, handler));
        assertEquals(1, telegrams.size());
        // The frame count bit has to remain the same
        assertEquals(List.of("1040054516", "107B058016", "107B058016"), transport.written);
    }

    @Test
    void echoIsIgnored() throws Exception {
        MBusMaster master = master(request -> request + (request.startsWith("107B") || request.startsWith("105B") ? SECOND : "E5"));
        assertEquals(MBusResult.OK, master.read(5, handler));
        assertEquals(MBusResult.OK, master.read(MBusAddress.parse("E5E5E5E5"), handler));
        assertEquals(2, telegrams.size());
        assertEquals(4, transport.written.size());
    }

    @Test
    void echoWithoutMeterIsNoResponse() throws Exception {
        MBusMaster master = master(request -> request);
        assertEquals(MBusResult.TIMEOUT, master.read(5, handler));
        assertEquals(MBusResult.TIMEOUT, master.read(MBusAddress.parse("E5E5E5E5"), handler));
    }

    @Test
    void falseStartDoesNotHideResponse() throws Exception {
        // The noise looks like the beginning of a long frame
        MBusMaster master = master(request -> request.startsWith("1040") ? "E5" : "68FFFF68" + SECOND);
        assertEquals(MBusResult.OK, master.read(5, handler));
        assertEquals(1, telegrams.size());
    }

    @Test
    void damagedResponseIsRequestedAgain() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        String damaged = SECOND.replace("5A5602", "5A5702");
        MBusMaster master = master(request -> request.startsWith("1040") ? "E5" : requests.incrementAndGet() == 1 ? damaged : SECOND);
        assertEquals(MBusResult.OK, master.read(5, handler));
        assertEquals(3, transport.written.size());
        assertEquals(25.6, telegrams.get(0).find(MBusQuantity.FLOW_TEMPERATURE).doubleValue());
    }

    @Test
    void responseWhichLooksLikeADamagedFormatIsRequestedAgain() throws Exception {
        List<String> responses = new ArrayList<>(List.of("E5", SECOND.replace("68080572", "68080569"), SECOND));
        assertFalse(responses.get(1).equals(SECOND));
        MBusMaster master = master(request -> responses.remove(0));
        assertEquals(MBusResult.OK, master.read(5, handler));
        assertEquals(1, telegrams.size());
        assertEquals(List.of("1040054516", "107B058016", "107B058016"), transport.written);
    }

    @Test
    void missingMeterDoesNotAffectOthers() throws Exception {
        MBusMaster master = master(request -> request.equals("1040054516") ? "E5" : request.equals("107B058016") ? SECOND : null);
        assertEquals(MBusResult.TIMEOUT, master.read(4, handler));
        assertEquals(3, transport.written.size());
        assertEquals(MBusResult.OK, master.read(5, handler));
    }

    @Test
    void endlessReadoutIsStopped() throws Exception {
        MBusMaster master = master(request -> request.startsWith("1040") ? "E5" : FIRST);
        assertEquals(MBusResult.MALFORMED, master.read(5, handler));
        assertEquals(64, telegrams.size());
    }

    @Test
    void changesBaudRateAfterAcknowledge() throws Exception {
        MBusMaster master = master(request -> request.equals(longFrame("5305BD")) ? "E5" : null);
        assertEquals(MBusResult.OK, master.changeBaudRate(5, 9600));
        assertEquals(MBusResult.TIMEOUT, master.changeBaudRate(6, 9600));
        assertEquals(List.of(9600), transport.baudRates);
        assertThrows(IllegalArgumentException.class, () -> master.changeBaudRate(5, 9601));
    }

    @Test
    void failureOfTransportIsReported() throws Exception {
        MBusMaster master = master(request -> null).setResponseTimeout(10_000);
        new Thread(() -> transport.fail(new IOException("unplugged"))).start();
        assertTrue(assertThrows(IOException.class, () -> master.reset(5)).getMessage().contains("unplugged"));
    }

    @Test
    void closeEndsWaiting() throws Exception {
        MBusMaster master = master(request -> null).setResponseTimeout(10_000);
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(100);
                master.close();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        thread.start();
        assertThrows(IOException.class, () -> master.reset(5));
        thread.join();
    }

    @Test
    void addressesOfNoMeterAreRejected() throws Exception {
        MBusMaster master = master(request -> null);
        assertThrows(IllegalArgumentException.class, () -> master.read(255, handler));
        assertThrows(IllegalArgumentException.class, () -> master.reset(-1));
    }

}
