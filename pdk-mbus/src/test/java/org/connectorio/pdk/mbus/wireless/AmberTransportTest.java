// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.util.List;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.connectorio.pdk.mbus.wireless.SimulatedStick.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Behaviour of the receiver is simulated according to the manual of Metis-I, version 3.6.
 */
@Timeout(20)
class AmberTransportTest {

    static final class Stick extends SimulatedStick {
        private final boolean commandOutput;
        private final boolean signalStrength;
        private boolean modeRejected;
        private boolean unplugged;

        Stick(boolean commandOutput, boolean signalStrength) {
            this.commandOutput = commandOutput;
            this.signalStrength = signalStrength;
        }

        @Override
        void answer(String request) {
            if (unplugged) {
                listener.failed(new IOException("unplugged"));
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

        @Override
        String output(String frame, int signal) {
            // The signal strength is included in the length, as seen on an actual receiver
            String content = frame.substring(2) + (signalStrength ? String.format("%02X", signal) : "");
            return commandOutput ? message("03", content) : String.format("%02X", content.length() / 2) + content;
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
        // A signal strength looking like a length field must not confuse anything
        verifyReception(stick, new AmberTransport(stick, WMBusMode.C_AND_T), new int[]{0x44, 0xC8},
            signalStrength ? -40 : Double.NaN, signalStrength ? -102 : Double.NaN);
        // The last one is the example of the manual
        assertEquals(List.of("FF0A020501F3", "FF0A024501B3", "FF040109F3"), stick.requests);
        assertEquals("9600 8 NONE ONE", stick.settings.toString());
    }

    @ParameterizedTest
    @CsvSource({"C, FF04010EF4", "T, FF040108F2", "S, FF040103F9"})
    void modes(WMBusMode mode, String request) throws Exception {
        Stick stick = new Stick(false, true);
        SerialSettings settings = AmberTransport.DEFAULT_SETTINGS.withBaudRate(115200);
        new AmberTransport(stick, settings, mode).open(null);
        assertEquals(request, stick.requests.get(2));
        assertEquals(settings, stick.settings);
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void noise(boolean commandOutput) throws Exception {
        Stick stick = new Stick(commandOutput, false);
        verifyNoise(stick, new AmberTransport(stick, WMBusMode.C), 0xFF);
    }

    @Test
    void otherDeviceIsReported() {
        Stick stick = new Stick(false, false);
        stick.silent = true;
        String message = failure(stick, new AmberTransport(stick, WMBusMode.C_AND_T));
        assertTrue(message.contains("No answer"), message);
        assertEquals(3, stick.requests.size());
    }

    @Test
    void unsupportedModeIsReported() {
        Stick stick = new Stick(false, false);
        stick.modeRejected = true;
        String message = failure(stick, new AmberTransport(stick, WMBusMode.S));
        assertTrue(message.contains("mode S"), message);
    }

    @Test
    void failureDuringTheSetupIsReportedOnce() {
        Stick stick = new Stick(false, false);
        stick.unplugged = true;
        // There is no listener, so the failure must not be passed to it
        assertEquals("unplugged", failure(stick, new AmberTransport(stick, WMBusMode.C)));
    }

    @Test
    void closedDuringTheSetup() throws Exception {
        Stick stick = new Stick(false, false);
        stick.silent = true;
        AmberTransport transport = new AmberTransport(stick, WMBusMode.C);
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(100);
                transport.close();
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        long start = System.nanoTime();
        thread.start();
        assertTrue(failure(stick, transport).contains("closed"));
        assertTrue(System.nanoTime() - start < 900_000_000L);
        thread.join();
    }

    @Test
    void openedAgain() throws Exception {
        Stick stick = new Stick(false, true);
        AmberTransport transport = new AmberTransport(stick, WMBusMode.C);
        int[] frames = {0};
        TransportListener listener = new TransportListener() {
            @Override
            public void received(byte[] data, int offset, int length) {
                frames[0]++;
            }

            @Override
            public void failed(IOException cause) {
            }
        };
        transport.open(listener);
        assertThrows(IOException.class, () -> transport.open(listener));
        assertTrue(transport.isOpen());
        // Incomplete, must not affect the next session
        stick.send("10442D2C");
        transport.close();
        transport.open(listener);
        stick.send(stick.output(FRAME, 0));
        assertEquals(1, frames[0]);
    }

    @Test
    void signalStrength() {
        AmberTransport transport = new AmberTransport(new Stick(false, false), WMBusMode.C);
        assertEquals(-74, transport.getSignalStrength(new ByteSlice((byte) 0)));
        assertEquals(-50, transport.getSignalStrength(new ByteSlice((byte) 0x30)));
        assertEquals(-102, transport.getSignalStrength(new ByteSlice((byte) 0xC8)));
    }

}
