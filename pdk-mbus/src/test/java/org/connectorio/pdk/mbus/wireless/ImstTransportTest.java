// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.buffer.ByteSlice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.connectorio.pdk.mbus.wireless.SimulatedStick.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Behaviour of the receiver is simulated according to the Wireless M-Bus HCI Specification of IMST.
 */
@Timeout(20)
class ImstTransportTest {

    private static final int TIMESTAMP = 2;
    private static final int SIGNAL_STRENGTH = 4;
    private static final int CRC = 8;

    static final class Stick extends SimulatedStick {
        private final int attachments;
        private int highestMode = 10;
        private String mode = "02";

        Stick(int attachments) {
            this.attachments = attachments;
        }

        @Override
        void answer(String request) {
            // A frame arrives while the receiver is being configured
            send(output(FRAME, 0x60));
            if (request.startsWith("A50103")) {
                String requested = request.substring(14, 16);
                if (Integer.parseInt(requested, 16) <= highestMode) {
                    mode = requested;
                }
                send(message(1, "04", "01", 0));
            } else if (request.equals("A5010500")) {
                // Device and link mode, C field, manufacturer, identification number, version, type and channel, and all other fields
                send(message(1, "06", "FF" + "00" + mode + "00" + "2D2C" + "78563412" + "01" + "02" + "01" + "FF" + "0700320001000101", 0));
            }
        }

        @Override
        String output(String frame, int signal) {
            return message(2, "03", frame.substring(2), signal);
        }

        private String message(int endpoint, String message, String payload, int signal) {
            String text = String.format("%X%X%s%02X", attachments, endpoint, message, payload.length() / 2) + payload
                + ((attachments & TIMESTAMP) != 0 ? "A5020304" : "")
                + ((attachments & SIGNAL_STRENGTH) != 0 ? String.format("%02X", signal) : "");
            if ((attachments & CRC) != 0) {
                int crc = crc(hex(text));
                text += String.format("%02X%02X", crc & 0xFF, crc >> 8);
            }
            return "A5" + text;
        }
    }

    // CRC-16/X-25, written differently than the one of the transport
    private static int crc(byte[] data) {
        int crc = 0xFFFF;
        for (byte value : data) {
            crc ^= (Integer.reverse(value) >>> 24) << 8;
            for (int i = 0; i < 8; i++) {
                crc = (crc << 1 ^ ((crc & 0x8000) != 0 ? 0x1021 : 0)) & 0xFFFF;
            }
        }
        return Integer.reverse(crc) >>> 16 ^ 0xFFFF;
    }

    @Test
    void checksumOfTheTest() {
        // Published check value of CRC-16/X-25
        assertEquals(0x906E, crc("123456789".getBytes()));
    }

    @ParameterizedTest
    @CsvSource({"0", "2", "4", "6", "8", "10", "12", "14"})
    void everyCombinationOfAttachments(int attachments) throws Exception {
        Stick stick = new Stick(attachments);
        boolean signalStrength = (attachments & SIGNAL_STRENGTH) != 0;
        verifyReception(stick, new ImstTransport(stick, WMBusMode.C_AND_T), new int[]{45, 0xA5},
            signalStrength ? -100 : Double.NaN, signalStrength ? -40 : Double.NaN);
        assertEquals(List.of("A5010307" + "0003000A300100", "A5010500"), stick.requests);
        assertEquals("57600 8 NONE ONE", stick.settings.toString());
    }

    @ParameterizedTest
    @CsvSource({"C, 07", "T, 03", "S, 00"})
    void modes(WMBusMode mode, String code) throws Exception {
        Stick stick = new Stick(0);
        new ImstTransport(stick, mode).open(null);
        assertEquals("A5010307000300" + code + "300100", stick.requests.get(0));
        assertEquals(code, stick.mode);
    }

    @Test
    void olderFirmwareIsReported() throws Exception {
        Stick stick = new Stick(0);
        stick.highestMode = 9;
        String message = failure(stick, new ImstTransport(stick, WMBusMode.C_AND_T));
        assertTrue(message.contains("C_AND_T") && message.contains("firmware"), message);
        new ImstTransport(stick, WMBusMode.C).open(null);
    }

    @Test
    void damagedMessageIsDropped() throws Exception {
        Stick stick = new Stick(SIGNAL_STRENGTH | CRC);
        int[] frames = {0};
        ImstTransport transport = new ImstTransport(stick, WMBusMode.C);
        transport.open(new org.connectorio.pdk.transport.TransportListener() {
            @Override
            public void received(byte[] data, int offset, int length) {
                frames[0]++;
            }

            @Override
            public void failed(java.io.IOException cause) {
            }
        });
        String valid = stick.output(FRAME, 0x60);
        String damaged = valid.substring(0, 30) + (valid.charAt(30) == '0' ? '1' : '0') + valid.substring(31);
        stick.send(damaged + valid);
        assertEquals(1, frames[0]);
    }

    @Test
    void noise() throws Exception {
        Stick stick = new Stick(0);
        verifyNoise(stick, new ImstTransport(stick, WMBusMode.C), 0xA5);
    }

    @Test
    void otherDeviceIsReported() {
        Stick stick = new Stick(0);
        stick.silent = true;
        String message = failure(stick, new ImstTransport(stick, WMBusMode.C));
        assertTrue(message.contains("No answer") && message.contains("IMST"), message);
    }

    @Test
    void signalStrength() {
        ImstTransport transport = new ImstTransport(new Stick(0), WMBusMode.C);
        assertEquals(-20, transport.getSignalStrength(new ByteSlice((byte) 205)));
        assertEquals(Double.NaN, transport.getSignalStrength(new ByteSlice((byte) 0)));
    }

}
