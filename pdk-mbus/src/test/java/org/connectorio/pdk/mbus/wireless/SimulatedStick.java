// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.connectorio.pdk.mbus.TestFrames.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Serial port with a simulated receiver connected to it.
 */
abstract class SimulatedStick implements SerialTransport {

    /** 12.345 m³, not encrypted. Without CRC fields. */
    static final String FRAME = "10" + "44" + "2D2C" + "78563412" + "1B" + "07" + "78" + "041339300000";
    /** Contains the prompt of Radiocrafts, also as its last byte */
    static final String FRAME_WITH_PROMPT = "10" + "44" + "2D2C" + "3E563412" + "1B" + "07" + "78" + "04133E30003E";
    /** Frame format B without its CRC */
    static final String ENCRYPTED_FRAME = "21" + MULTICAL_21.substring(2, MULTICAL_21.length() - 4);

    final List<String> requests = new ArrayList<>();
    SerialSettings settings;
    TransportListener listener;
    boolean silent;

    abstract void answer(String request);

    /**
     * @param frame including the length field
     * @return what the receiver sends to the computer
     */
    abstract String output(String frame, int signal);

    @Override
    public void open(TransportListener listener) {
        this.listener = listener;
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        if (listener == null) {
            throw new IOException("Not open");
        }
        String request = new ByteSlice().set(data, offset, length).toHexString();
        requests.add(request);
        if (!silent) {
            answer(request);
        }
    }

    void send(String data) {
        byte[] bytes = hex(data);
        listener.received(bytes, 0, bytes.length);
    }

    @Override
    public void configure(SerialSettings settings) {
        this.settings = settings;
    }

    @Override
    public SerialSettings getSettings() {
        return settings;
    }

    @Override
    public void setRts(boolean on) {
    }

    @Override
    public void setDtr(boolean on) {
    }

    @Override
    public boolean isOpen() {
        return listener != null;
    }

    @Override
    public void close() {
        listener = null;
    }

    /**
     * Receives frames as a whole, in pieces, encrypted and after some bytes were lost.
     *
     * @param signals values as sent by the receiver and in dBm
     */
    static void verifyReception(SimulatedStick stick, WMBusTransport transport, int[] signals, double... expected) throws Exception {
        List<MBusTelegram> telegrams = new ArrayList<>();
        MBusKeyStore keys = new MBusKeyStore().add("63714545", MULTICAL_21_KEY);
        try (WMBusReceiver receiver = new WMBusReceiver(transport, keys, telegram -> telegrams.add(telegram.copy()))) {
            receiver.learnFormat(hex(MULTICAL_21_FORMAT));
            receiver.open();
            assertTrue(transport.isOpen());

            stick.send(stick.output(FRAME, signals[0]));
            assertEquals(MBusResult.OK, receiver.poll(1000));

            // The checksum of encrypted content includes all bytes, a single one too many looks like a wrong key
            String encrypted = stick.output(ENCRYPTED_FRAME, signals[1]);
            for (int i = 0; i < encrypted.length(); i += 2) {
                stick.send(encrypted.substring(i, i + 2));
            }
            assertEquals(MBusResult.OK, receiver.poll(1000));

            // Two at once
            stick.send(stick.output(FRAME, signals[0]) + stick.output(FRAME_WITH_PROMPT, signals[1]));
            assertEquals(MBusResult.OK, receiver.poll(1000));
            assertEquals(MBusResult.OK, receiver.poll(1000));

            stick.send(stick.output(FRAME, signals[0]).substring(0, 20));
            Thread.sleep(300);
            stick.send(stick.output(FRAME, signals[1]));
            assertEquals(MBusResult.OK, receiver.poll(1000));
            assertEquals(MBusResult.TIMEOUT, receiver.poll(1));
        }
        assertFalse(stick.isOpen());
        assertFalse(transport.isOpen());
        assertEquals(5, telegrams.size());
        assertEquals("VOLUME=12.345 m³", telegrams.get(0).getRecords().get(0).toString());
        assertEquals("63714545.KAM.1B.16", telegrams.get(1).getAddress().toString());
        for (int i = 0; i < telegrams.size(); i++) {
            assertEquals(expected[new int[]{0, 1, 0, 1, 1}[i]], transport.getSignalStrength(telegrams.get(i).getTrailer()));
        }
    }

    /**
     * Any amount of noise must not lead to anything but complete frames.
     */
    static void verifyNoise(SimulatedStick stick, WMBusTransport transport, int start) throws IOException {
        transport.open(new TransportListener() {
            @Override
            public void received(byte[] data, int offset, int length) {
                assertEquals((data[offset] & 0xFF) + 1 + transport.getTrailingBytes(), length);
            }

            @Override
            public void failed(IOException cause) {
                fail(cause);
            }
        });
        Random random = new Random(5);
        for (int i = 0; i < 20_000; i++) {
            byte[] noise = new byte[1 + random.nextInt(3000 >> random.nextInt(10))];
            random.nextBytes(noise);
            if (random.nextInt(4) == 0) {
                noise[0] = (byte) start;
            }
            stick.listener.received(noise, 0, noise.length);
        }
        transport.close();
    }

    /**
     * Opens a transport which is expected to fail, and verifies that the port is closed.
     */
    static String failure(SimulatedStick stick, WMBusTransport transport) {
        IOException error = assertThrows(IOException.class, () -> transport.open(null));
        assertFalse(stick.isOpen());
        assertFalse(transport.isOpen());
        return error.getMessage();
    }

}
