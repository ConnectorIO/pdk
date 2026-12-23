// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.connectorio.pdk.mbus.wireless.SimulatedStick.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class PlainTransportTest {

    private static final class Stick extends SimulatedStick {
        private boolean broken;

        @Override
        void answer(String request) {
            // Looks like the beginning of a frame
            send("FF44");
        }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            if (broken) {
                throw new IOException("broken");
            }
            super.write(data, offset, length);
        }

        @Override
        String output(String frame, int signal) {
            return frame + String.format("%02X", signal);
        }
    }

    @Test
    void answerToInitializationIsSkipped() throws Exception {
        Stick stick = new Stick();
        List<MBusTelegram> telegrams = new ArrayList<>();
        PlainTransport transport = new PlainTransport(stick, PlainTransport.DEFAULT_SETTINGS.withBaudRate(38400), WMBusFrameFormat.NO_CRC, 1, hex("0102"));
        try (WMBusReceiver receiver = new WMBusReceiver(transport, new MBusKeyStore(), telegram -> telegrams.add(telegram.copy()))) {
            receiver.open();
            assertEquals(List.of("0102"), stick.requests);
            assertEquals(38400, stick.settings.getBaudRate());
            stick.send(stick.output(FRAME, 0x5A));
            assertEquals(MBusResult.OK, receiver.poll(2000));
        }
        assertEquals("5A", telegrams.get(0).getTrailer().toHexString());
        assertEquals(Double.NaN, transport.getSignalStrength(telegrams.get(0).getTrailer()));
        assertFalse(stick.isOpen());
    }

    @Test
    void nothingIsSentByDefault() throws Exception {
        Stick stick = new Stick();
        PlainTransport transport = new PlainTransport(stick, WMBusFrameFormat.A);
        transport.open(null);
        assertEquals(List.of(), stick.requests);
        assertEquals("9600 8 NONE ONE", stick.settings.toString());
        assertEquals(WMBusFrameFormat.A, transport.getFrameFormat());
        assertEquals(0, transport.getTrailingBytes());
    }

    @Test
    void portIsClosedIfInitializationFails() {
        Stick stick = new Stick();
        stick.broken = true;
        assertEquals("broken", failure(stick, new PlainTransport(stick, PlainTransport.DEFAULT_SETTINGS, WMBusFrameFormat.A, 0, (byte) 1)));
    }

}
