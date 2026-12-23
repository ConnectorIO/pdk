// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.iolink.protocol.IOLinkEvent;
import org.connectorio.pdk.iolink.protocol.IOLinkEventMode;
import org.connectorio.pdk.iolink.protocol.IOLinkEventType;
import org.connectorio.pdk.iolink.transport.IOLinkTransport;
import org.connectorio.pdk.transport.TransportListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.connectorio.pdk.iolink.SimulatedDevice.hex;
import static org.junit.jupiter.api.Assertions.*;

class IOLinkMasterTest {

    // ISDU supported, 8 octets of on-request data while preoperating, code 0 while operating
    private static final int CAPABILITY = 0x21;

    private static SimulatedDevice device(int capability, int in, int out) {
        return new SimulatedDevice(IOLinkSpeed.COM3, 0x11, capability, in, out);
    }

    private static IOLinkMaster open(SimulatedDevice device) throws IOException {
        IOLinkMaster master = new IOLinkMaster(device).setResponseTimeout(20);
        master.open();
        return master;
    }

    @ParameterizedTest
    @EnumSource(IOLinkSpeed.class)
    void connects(IOLinkSpeed speed) throws IOException {
        SimulatedDevice device = new SimulatedDevice(speed, 0x11, CAPABILITY, 0x08, 0x00);
        IOLinkMaster master = open(device);
        assertEquals(IOLinkResult.WRONG_STATE, master.operate());
        assertEquals(IOLinkResult.OK, master.connect());
        assertEquals(1, device.wakeUps);
        assertEquals(speed, master.getSpeed());
        assertEquals(IOLinkState.PREOPERATE, master.getState());
        assertEquals(SimulatedDevice.Mode.PREOPERATE, device.mode);
        assertEquals(0x0136, master.getParameters().getVendorId());
        assertEquals(0x010203, master.getParameters().getDeviceId());
        assertEquals(2300, master.getParameters().getMinCycleTime().getMicroseconds());
        assertEquals(8, master.getParameters().getProcessDataIn().getBitCount());
        assertEquals("A200", device.written.get(0));
        assertTrue(device.written.contains("203695"));
        master.disconnect();
        assertEquals(SimulatedDevice.Mode.SIO, device.mode);
    }

    @Test
    void nothingIsConnected() throws IOException {
        SimulatedDevice device = device(CAPABILITY, 8, 0);
        device.losses = Integer.MAX_VALUE;
        IOLinkMaster master = open(device);
        assertEquals(IOLinkResult.TIMEOUT, master.connect());
        assertEquals(3, device.wakeUps);
        assertEquals(IOLinkState.DISCONNECTED, master.getState());
    }

    // Capability, descriptors of both directions
    @ParameterizedTest
    @CsvSource({
        "0x21, 0x01, 0x00", "0x21, 0x10, 0x00", "0x21, 0x00, 0x08", "0x21, 0x00, 0x10", "0x01, 0x08, 0x08",
        "0x19, 0x9F, 0x9F", "0x2B, 0x82, 0x00", "0x3D, 0x82, 0x83", "0x3F, 0x9F, 0x9F", "0x2D, 0x08, 0x00"})
    void processData(String capability, String in, String out) throws IOException {
        SimulatedDevice device = device(Integer.decode(capability), Integer.decode(in), Integer.decode(out));
        device.parameters.put(0x1000, "vendor".getBytes(StandardCharsets.US_ASCII));
        IOLinkMaster master = open(device);
        assertEquals(IOLinkResult.OK, master.connect());
        assertEquals(IOLinkResult.WRONG_STATE, master.exchange());
        assertEquals(IOLinkResult.OK, master.operate());
        for (int cycle = 1; cycle < 4; cycle++) {
            for (int i = 0; i < device.input.length; i++) {
                device.input[i] = (byte) (cycle * 31 + i);
            }
            byte[] output = new byte[device.output.length];
            for (int i = 0; i < output.length; i++) {
                output[i] = (byte) (cycle * 17 + i);
            }
            if (output.length > 0) {
                master.setOutput(output, 0, output.length);
            }
            assertEquals(IOLinkResult.OK, master.exchange());
            assertArrayEquals(device.input, master.getInput().toByteArray());
            assertEquals(device.input.length > 0, master.isInputValid());
            assertArrayEquals(output, device.output);
            assertEquals(output.length > 0, device.outputsActive);
        }
        // Parameters do not stop process data
        ByteSlice value = new ByteSlice();
        assertEquals(IOLinkResult.OK, master.readParameter(16, 0, value));
        assertEquals("vendor", value.toString(StandardCharsets.US_ASCII));
        device.inputInvalid = true;
        assertEquals(IOLinkResult.OK, master.exchange());
        assertFalse(master.isInputValid());
        master.invalidateOutput();
        assertEquals(IOLinkResult.OK, master.exchange());
        assertFalse(device.outputsActive);
    }

    @ParameterizedTest
    @CsvSource({"0x01, TYPE_0", "0x13, TYPE_1", "0x2D, TYPE_1", "0x3F, TYPE_1"})
    void withoutProcessData(String capability, String type) throws IOException {
        SimulatedDevice device = device(Integer.decode(capability), 0, 0);
        IOLinkMaster master = open(device);
        assertEquals(IOLinkResult.OK, master.connect());
        assertEquals(IOLinkResult.OK, master.operate());
        assertEquals(IOLinkResult.OK, master.exchange());
        assertEquals(0, master.getInput().length());
        assertFalse(master.isInputValid());
        assertThrows(IllegalArgumentException.class, () -> master.setOutput(new byte[1], 0, 1));
    }

    @Test
    void cycleTimeIsRespected() throws IOException {
        SimulatedDevice device = device(CAPABILITY, 8, 0);
        IOLinkMaster master = open(device);
        master.connect();
        master.operate();
        long start = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            assertEquals(IOLinkResult.OK, master.exchange());
        }
        assertTrue(System.nanoTime() - start >= 19 * 2_300_000L);
    }

    // Preoperate codes: 1, 2, 8 and 32 octets per message
    @ParameterizedTest
    @ValueSource(ints = {0x01, 0x11, 0x21, 0x31})
    void parameters(int capability) throws IOException {
        SimulatedDevice device = device(capability, 8, 0);
        IOLinkMaster master = open(device);
        assertEquals(IOLinkResult.OK, master.connect());
        ByteSlice value = new ByteSlice();
        int[][] addresses = {{16, 0}, {24, 3}, {300, 0}, {0x4001, 7}};
        for (int[] address : addresses) {
            // Around the limits of short and extended lengths and of segments
            for (int length : new int[] {0, 1, 9, 10, 11, 12, 13, 14, 15, 29, 64, 232}) {
                byte[] data = new byte[length];
                for (int i = 0; i < length; i++) {
                    data[i] = (byte) (i * 7 + length);
                }
                int key = address[0] << 8 | address[1];
                device.parameters.put(key, new byte[0]);
                assertEquals(IOLinkResult.OK, master.writeParameter(address[0], address[1], data, 0, length));
                assertArrayEquals(data, device.parameters.get(key));
                assertEquals(IOLinkResult.OK, master.readParameter(address[0], address[1], value));
                assertArrayEquals(data, value.toByteArray());
            }
        }
        assertEquals(IOLinkResult.REJECTED, master.readParameter(99, 0, value));
        assertEquals(0x8011, master.getErrorCode());
        assertEquals(IOLinkResult.REJECTED, master.writeParameter(9999, 1, new byte[1], 0, 1));
        assertThrows(IllegalArgumentException.class, () -> master.writeParameter(1, 0, new byte[233], 0, 233));
        assertThrows(IllegalArgumentException.class, () -> master.readParameter(0x10000, 0, value));
    }

    @Test
    void parameterIsNotAnsweredInTime() throws IOException {
        SimulatedDevice device = device(CAPABILITY, 8, 0);
        device.parameters.put(0x1000, new byte[1]);
        IOLinkMaster master = open(device).setParameterTimeout(50);
        master.connect();
        device.busyAnswers = Integer.MAX_VALUE;
        assertEquals(IOLinkResult.TIMEOUT, master.readParameter(16, 0, new ByteSlice()));
        // The connection is still fine
        assertEquals(IOLinkState.PREOPERATE, master.getState());
        device.busyAnswers = 0;
        assertEquals(IOLinkResult.OK, master.readParameter(16, 0, new ByteSlice()));
    }

    @Test
    void directParameters() throws IOException {
        SimulatedDevice device = device(0x20, 8, 0);
        IOLinkMaster master = open(device);
        ByteSlice value = new ByteSlice();
        assertEquals(IOLinkResult.WRONG_STATE, master.readDirectParameter(0x10, value));
        master.connect();
        assertEquals(IOLinkResult.UNSUPPORTED, master.readParameter(16, 0, value));
        assertEquals(IOLinkResult.OK, master.writeDirectParameter(0x10, 0xAB));
        assertEquals(IOLinkResult.OK, master.readDirectParameter(0x10, value));
        assertEquals("AB", value.toHexString());
        assertThrows(IllegalArgumentException.class, () -> master.writeDirectParameter(0, 0x5A));
        assertThrows(IllegalArgumentException.class, () -> master.readDirectParameter(0x20, value));
    }

    @Test
    void events() throws IOException {
        SimulatedDevice device = device(CAPABILITY, 8, 0);
        IOLinkMaster master = open(device);
        master.connect();
        master.operate();
        List<IOLinkEvent> events = new ArrayList<>();
        assertEquals(IOLinkResult.OK, master.readEvents(event -> events.add(event.copy())));
        // First and third entry
        System.arraycopy(hex("85" + "F45111" + "000000" + "648CA0"), 0, device.eventMemory, 0, 10);
        assertEquals(IOLinkResult.OK, master.exchange());
        assertTrue(master.isEventPending());
        assertEquals(IOLinkResult.OK, master.readEvents(event -> events.add(event.copy())));
        assertFalse(master.isEventPending());
        assertEquals(2, events.size());
        assertEquals(IOLinkEventMode.APPEARS, events.get(0).getMode());
        assertEquals(IOLinkEventType.ERROR, events.get(0).getEventType());
        assertEquals(4, events.get(0).getInstance());
        assertEquals(0x5111, events.get(0).getCode());
        assertEquals(IOLinkEventMode.SINGLE_SHOT, events.get(1).getMode());
        assertEquals(IOLinkEventType.WARNING, events.get(1).getEventType());
        assertEquals(0x8CA0, events.get(1).getCode());
    }

    @Test
    void messagesAreRepeated() throws IOException {
        SimulatedDevice device = device(CAPABILITY, 8, 0);
        device.parameters.put(0x1000, new byte[40]);
        IOLinkMaster master = open(device);
        master.connect();
        master.operate();
        device.losses = 2;
        assertEquals(IOLinkResult.OK, master.exchange());
        device.damages = 2;
        assertEquals(IOLinkResult.OK, master.exchange());
        device.losses = 1;
        assertEquals(IOLinkResult.OK, master.readParameter(16, 0, new ByteSlice()));
        device.damages = 3;
        assertEquals(IOLinkResult.MALFORMED, master.exchange());
        assertEquals(IOLinkState.DISCONNECTED, master.getState());
        assertEquals(IOLinkResult.WRONG_STATE, master.exchange());
        // It was not told to return to standard IO mode, so it still operates and has to be reset
        device.mode = SimulatedDevice.Mode.SIO;
        assertEquals(IOLinkResult.OK, master.connect());
        assertEquals(IOLinkResult.OK, master.operate());
        device.losses = 3;
        assertEquals(IOLinkResult.TIMEOUT, master.exchange());
        assertFalse(master.isInputValid());
    }

    @Test
    void legacyDevice() throws IOException {
        SimulatedDevice device = new SimulatedDevice(IOLinkSpeed.COM2, 0x10, 0x01, 0x10, 0x00);
        device.parameters.put(0x1000, new byte[] {1});
        IOLinkMaster master = open(device);
        assertEquals(IOLinkResult.OK, master.connect());
        assertEquals(IOLinkState.STARTUP, master.getState());
        assertFalse(device.written.contains("203695"));
        assertEquals(IOLinkResult.WRONG_STATE, master.readParameter(16, 0, new ByteSlice()));
        assertEquals(IOLinkResult.OK, master.operate());
        device.input = hex("1234");
        assertEquals(IOLinkResult.OK, master.exchange());
        assertEquals("1234", master.getInput().toHexString());
        assertEquals(IOLinkResult.OK, master.readParameter(16, 0, new ByteSlice()));
    }

    // Revision, descriptors of both directions
    @ParameterizedTest
    @CsvSource({"0x10, 0x82, 0x00", "0x10, 0x00, 0x83", "0x10, 0x10, 0x08", "0x10, 0x9F, 0x9E", "0x11, 0x84, 0x08", "0x11, 0x00, 0x9F"})
    void interleavedProcessData(String revision, String in, String out) throws IOException {
        SimulatedDevice device = new SimulatedDevice(IOLinkSpeed.COM3, Integer.decode(revision), 0x01, Integer.decode(in), Integer.decode(out));
        // As fast as possible
        device.page[2] = 0;
        device.parameters.put(0x1000, hex("0102030405"));
        IOLinkMaster master = open(device);
        assertEquals(IOLinkResult.OK, master.connect());
        assertEquals(IOLinkResult.OK, master.operate());
        for (int cycle = 1; cycle < 4; cycle++) {
            for (int i = 0; i < device.input.length; i++) {
                device.input[i] = (byte) (cycle * 31 + i);
            }
            byte[] output = new byte[device.output.length];
            for (int i = 0; i < output.length; i++) {
                output[i] = (byte) (cycle * 17 + i);
            }
            if (output.length > 0) {
                master.setOutput(output, 0, output.length);
            }
            device.written.clear();
            assertEquals(IOLinkResult.OK, master.exchange());
            assertArrayEquals(device.input, master.getInput().toByteArray());
            assertEquals(device.input.length > 0, master.isInputValid());
            assertArrayEquals(output, device.output);
            assertEquals(output.length > 0, device.outputsActive);
            int messages = (device.input.length + 1) / 2 + (device.output.length + 1) / 2;
            assertEquals(2 * messages, device.written.size());
            ByteSlice value = new ByteSlice();
            assertEquals(IOLinkResult.OK, master.readParameter(16, 0, value));
            assertEquals("0102030405", value.toHexString());
        }
        device.inputInvalid = true;
        assertEquals(IOLinkResult.OK, master.exchange());
        assertFalse(master.isInputValid());
    }

    @Test
    void cycleTimeIsAnnounced() throws IOException {
        for (int microseconds : new int[] {400, 6300, 6400, 6401, 31_600, 31_601, 32_000, 33_000, 132_800}) {
            int decoded = IOLinkMaster.decodeCycleTime(IOLinkMaster.encodeCycleTime(microseconds));
            assertTrue(decoded >= microseconds && decoded < microseconds + 1600, microseconds + " became " + decoded);
        }
        SimulatedDevice device = device(CAPABILITY, 8, 0);
        IOLinkMaster master = open(device);
        master.connect();
        master.operate();
        assertEquals(0x17, device.page[1]);
        device.mode = SimulatedDevice.Mode.SIO;
        master = open(device).setCycleTime(10_000);
        master.connect();
        master.operate();
        assertEquals(0x49, device.page[1]);
        // The device does not tell its minimum: 5 octets, 10 bits before the answer and 2 gaps of 3 bits
        device.page[2] = 0;
        device.mode = SimulatedDevice.Mode.SIO;
        master = open(device);
        master.connect();
        master.operate();
        assertEquals(4, device.page[1]);
        assertThrows(IllegalArgumentException.class, () -> open(device).setCycleTime(132_801));
    }

    @Test
    void eventsWithoutDetails() throws IOException {
        SimulatedDevice device = new SimulatedDevice(IOLinkSpeed.COM3, 0x10, 0x01, 0x08, 0x00);
        IOLinkMaster master = open(device);
        master.connect();
        master.operate();
        device.eventMemory[0] = 0x15;
        master.exchange();
        List<Integer> codes = new ArrayList<>();
        assertEquals(IOLinkResult.OK, master.readEvents(event -> {
            assertEquals(IOLinkEventMode.SINGLE_SHOT, event.getMode());
            assertEquals(IOLinkEventType.NOTIFICATION, event.getEventType());
            codes.add(event.getCode());
        }));
        assertEquals(List.of(0xFF10, 0x6320, 0xFF80), codes);
        assertFalse(master.isEventPending());
    }

    @Test
    void failureOfTransport() throws IOException {
        AtomicReference<TransportListener> line = new AtomicReference<>();
        IOLinkMaster master = new IOLinkMaster(new IOLinkTransport() {
            @Override
            public void wakeUp() {
            }

            @Override
            public void setSpeed(IOLinkSpeed speed) {
            }

            @Override
            public void open(TransportListener listener) {
                line.set(listener);
            }

            @Override
            public void write(byte[] data, int offset, int length) {
                line.get().failed(new IOException("unplugged"));
            }

            @Override
            public boolean isOpen() {
                return true;
            }

            @Override
            public void close() {
            }
        });
        master.open();
        IOException failure = assertThrows(IOException.class, master::connect);
        assertTrue(failure.getMessage().contains("unplugged"));
    }

}
