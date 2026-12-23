// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.wireless.WMBusFrameFormat;
import org.connectorio.pdk.mbus.wireless.WMBusReceiver;
import org.connectorio.pdk.transport.Transport;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Behaviour of the receiver is simulated according to the manual of Metis-I, version 3.6.
 */
@Timeout(20)
class AmberTransportTest {

    private static final String FRAME = "10" + "44" + "2D2C" + "78563412" + "1B" + "07" + "78" + "041339300000";

    /** Simulated receiver */
    private static final class Stick implements Transport {
        private final boolean commandOutput;
        private final boolean signalStrength;
        private final List<String> requests = new ArrayList<>();
        private TransportListener listener;
        private boolean silent;
        private boolean modeRejected;

        private Stick(boolean commandOutput, boolean signalStrength) {
            this.commandOutput = commandOutput;
            this.signalStrength = signalStrength;
        }

        @Override
        public void open(TransportListener listener) {
            this.listener = listener;
        }

        @Override
        public void write(byte[] data, int offset, int length) {
            String request = new ByteSlice().set(data, offset, length).toHexString();
            requests.add(request);
            if (silent) {
                return;
            }
            // A frame arrives while the receiver is being configured
            send(output(FRAME, 0x30));
            if (request.startsWith("FF0A0205")) {
                send(message("8A", "0501" + (commandOutput ? "01" : "00")));
            } else if (request.startsWith("FF0A0245")) {
                send(message("8A", "4501" + (signalStrength ? "01" : "00")));
            } else if (request.startsWith("FF04")) {
                send(message("84", modeRejected ? "01" : "00"));
            }
        }

        private void send(String data) {
            byte[] bytes = hex(data);
            listener.received(bytes, 0, bytes.length);
        }

        private String output(String frame, int signal) {
            // The signal strength is included in the length, as seen on an actual receiver
            String content = frame.substring(2) + (signalStrength ? String.format("%02X", signal) : "");
            return commandOutput ? message("03", content) : String.format("%02X", content.length() / 2) + content;
        }

        @Override
        public boolean isOpen() {
            return listener != null;
        }

        @Override
        public void close() {
            listener = null;
        }
    }

    private static String message(String command, String data) {
        String text = "FF" + command + String.format("%02X", data.length() / 2) + data;
        int checksum = 0;
        for (byte value : hex(text)) {
            checksum ^= value;
        }
        return text + String.format("%02X", checksum & 0xFF);
    }

    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void everyWayOfOutput(boolean commandOutput, boolean signalStrength) throws Exception {
        Stick stick = new Stick(commandOutput, signalStrength);
        List<MBusTelegram> telegrams = new ArrayList<>();
        try (WMBusReceiver receiver = new WMBusReceiver(new AmberTransport(stick, AmberTransport.Mode.C_AND_T), WMBusFrameFormat.NO_CRC,
            AmberTransport.TRAILING_BYTES, new MBusKeyStore(), telegram -> telegrams.add(telegram.copy()))) {
            receiver.open();
            // The last one is the example of the manual
            assertEquals(List.of("FF0A020501F3", "FF0A024501B3", "FF040109F3"), stick.requests);
            // A byte looking like a length field must not confuse anything
            stick.send(stick.output(FRAME, 0x44));
            String second = stick.output(FRAME, 0xC8);
            stick.send(second.substring(0, 10));
            stick.send(second.substring(10));
            assertEquals(MBusResult.OK, receiver.poll(1000));
            assertEquals(MBusResult.OK, receiver.poll(1000));
            assertEquals(MBusResult.TIMEOUT, receiver.poll(1));
        }
        assertEquals(2, telegrams.size());
        assertEquals("VOLUME=12.345 m³", telegrams.get(1).getRecords().get(0).toString());
        assertEquals(signalStrength ? 0x44 : AmberTransport.UNKNOWN_SIGNAL_STRENGTH, telegrams.get(0).getTrailer().getUnsigned(0));
        assertEquals(signalStrength ? 0xC8 : AmberTransport.UNKNOWN_SIGNAL_STRENGTH, telegrams.get(1).getTrailer().getUnsigned(0));
        assertFalse(stick.isOpen());
    }

    /**
     * The checksum of encrypted content includes all bytes, a single one too many looks like a wrong key.
     */
    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void encryptedFrame(boolean commandOutput, boolean signalStrength) throws Exception {
        Stick stick = new Stick(commandOutput, signalStrength);
        List<String> addresses = new ArrayList<>();
        MBusKeyStore keys = new MBusKeyStore().add("63714545", MULTICAL_21_KEY);
        try (WMBusReceiver receiver = new WMBusReceiver(new AmberTransport(stick, AmberTransport.Mode.C_AND_T), WMBusFrameFormat.NO_CRC,
            AmberTransport.TRAILING_BYTES, keys, telegram -> addresses.add(telegram.getAddress().toString()))) {
            receiver.learnFormat(hex(MULTICAL_21_FORMAT));
            receiver.open();
            // Frame format B without its CRC, delivered in pieces and without anything behind it
            String frame = stick.output("21" + MULTICAL_21.substring(2, MULTICAL_21.length() - 4), 0x20);
            stick.send(frame.substring(0, 8));
            stick.send(frame.substring(8, 38));
            stick.send(frame.substring(38));
            assertEquals(MBusResult.OK, receiver.poll(1000));
        }
        assertEquals(List.of("63714545.KAM.1B.16"), addresses);
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void lostBytesDoNotAffectLaterFrames(boolean commandOutput) throws Exception {
        Stick stick = new Stick(commandOutput, true);
        int[] count = {0};
        try (WMBusReceiver receiver = new WMBusReceiver(new AmberTransport(stick, AmberTransport.Mode.C), WMBusFrameFormat.NO_CRC,
            AmberTransport.TRAILING_BYTES, new MBusKeyStore(), telegram -> count[0]++)) {
            receiver.open();
            stick.send(stick.output(FRAME, 0x30).substring(0, 20));
            Thread.sleep(300);
            stick.send(stick.output(FRAME, 0x30));
            assertEquals(MBusResult.OK, receiver.poll(2000));
        }
        assertEquals(1, count[0]);
    }

    @Test
    void anyAmountOfNoiseIsHandled() throws Exception {
        for (boolean commandOutput : new boolean[]{false, true}) {
            Stick stick = new Stick(commandOutput, false);
            AmberTransport transport = new AmberTransport(stick, AmberTransport.Mode.C);
            transport.open(new TransportListener() {
                @Override
                public void received(byte[] data, int offset, int length) {
                    assertEquals((data[offset] & 0xFF) + 2, length);
                }

                @Override
                public void failed(IOException cause) {
                }
            });
            java.util.Random random = new java.util.Random(5);
            for (int i = 0; i < 20_000; i++) {
                byte[] noise = new byte[1 + random.nextInt(3000 >> random.nextInt(10))];
                random.nextBytes(noise);
                if (random.nextInt(4) == 0) {
                    noise[0] = (byte) 0xFF;
                }
                stick.listener.received(noise, 0, noise.length);
            }
        }
    }

    @Test
    void otherDeviceIsReported() {
        Stick stick = new Stick(false, false);
        stick.silent = true;
        AmberTransport transport = new AmberTransport(stick, AmberTransport.Mode.C_AND_T);
        IOException error = assertThrows(IOException.class, () -> transport.open(null));
        assertTrue(error.getMessage().contains("No answer"));
        assertEquals(3, stick.requests.size());
        assertFalse(stick.isOpen());
    }

    @Test
    void unsupportedModeIsReported() {
        Stick stick = new Stick(false, false);
        stick.modeRejected = true;
        AmberTransport transport = new AmberTransport(stick, AmberTransport.Mode.S);
        assertTrue(assertThrows(IOException.class, () -> transport.open(null)).getMessage().contains("mode S"));
        assertFalse(stick.isOpen());
    }

    @Test
    void signalStrength() {
        assertEquals(-74, AmberTransport.toDbm(0));
        assertEquals(-50, AmberTransport.toDbm(0x30));
        assertEquals(-102, AmberTransport.toDbm(0xC8));
    }

}
