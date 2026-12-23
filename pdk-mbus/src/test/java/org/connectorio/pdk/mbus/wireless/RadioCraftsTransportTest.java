// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.connectorio.pdk.mbus.wireless.SimulatedStick.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Behaviour of the receiver is simulated according to the MBUS User Manual, version 2.06.
 */
@Timeout(20)
class RadioCraftsTransportTest {

    private static final String PROMPT = "3E";

    static final class Stick extends SimulatedStick {
        private final int signalStrength;
        private int dataInterface;
        private boolean configuration;
        private String command;
        private String mode;
        private String installMode;

        Stick(int signalStrength) {
            this.signalStrength = signalStrength;
        }

        @Override
        void answer(String request) {
            if (!configuration) {
                if (request.equals("00")) {
                    // Sent before the receiver notices the request
                    send(output(FRAME_WITH_PROMPT, 0x3E));
                    configuration = true;
                    send(PROMPT);
                }
            } else if (command == null) {
                if (request.equals("58")) {
                    configuration = false;
                    send(output(FRAME, 0x60));
                } else if (List.of("47", "49", "59").contains(request)) {
                    command = request;
                    send(PROMPT);
                }
            } else {
                String result = "";
                if (command.equals("47")) {
                    mode = request;
                } else if (command.equals("49")) {
                    installMode = request;
                } else {
                    result = String.format("%02X", request.equals("05") ? signalStrength : request.equals("36") ? dataInterface : 0xFF);
                }
                command = null;
                send(result + PROMPT);
            }
        }

        @Override
        String output(String frame, int signal) {
            String content = frame.substring(2) + (signalStrength == 1 ? String.format("%02X", signal) : "");
            return String.format("%02X", content.length() / 2) + content;
        }
    }

    @ParameterizedTest
    @CsvSource({"0", "1"})
    void withAndWithoutSignalStrength(int signalStrength) throws Exception {
        Stick stick = new Stick(signalStrength);
        RadioCraftsTransport transport = new RadioCraftsTransport(stick, WMBusMode.C_AND_T);
        verifyReception(stick, transport, new int[]{0x44, 0xC8}, signalStrength == 1 ? -34 : Double.NaN, signalStrength == 1 ? -100 : Double.NaN);
        assertEquals(List.of("00", "59", "05", "59", "36", "47", "0B", "49", "02", "58"), stick.requests);
        assertEquals("19200 8 NONE ONE", stick.settings.toString());
        assertFalse(stick.configuration);
    }

    @ParameterizedTest
    @CsvSource({"C, 09", "T, 01", "S, 00"})
    void modes(WMBusMode mode, String code) throws Exception {
        Stick stick = new Stick(0);
        new RadioCraftsTransport(stick, mode).open(null);
        assertEquals(code, stick.mode);
        assertEquals("02", stick.installMode);
        // Memory configuration writes to flash
        assertFalse(stick.requests.contains("4D"));
    }

    @Test
    void leftInConfigurationMode() throws Exception {
        Stick stick = new Stick(0);
        stick.configuration = true;
        new RadioCraftsTransport(stick, WMBusMode.T).open(null);
        assertEquals(List.of("00", "58", "00", "59"), stick.requests.subList(0, 4));
        assertEquals("01", stick.mode);
        assertFalse(stick.configuration);
    }

    @Test
    void unsupportedOutputIsReported() {
        Stick stick = new Stick(0);
        stick.dataInterface = 12;
        String message = failure(stick, new RadioCraftsTransport(stick, WMBusMode.C));
        assertTrue(message.contains("DATA_INTERFACE is 12"), message);
        // It must not remain in configuration mode
        assertFalse(stick.configuration);
    }

    @Test
    void otherDeviceIsReported() {
        Stick stick = new Stick(0);
        stick.silent = true;
        String message = failure(stick, new RadioCraftsTransport(stick, WMBusMode.C));
        assertTrue(message.contains("No answer") && message.contains("Radiocrafts"), message);
    }

    @Test
    void noise() throws Exception {
        Stick stick = new Stick(1);
        verifyNoise(stick, new RadioCraftsTransport(stick, WMBusMode.C), 0x00);
    }

}
