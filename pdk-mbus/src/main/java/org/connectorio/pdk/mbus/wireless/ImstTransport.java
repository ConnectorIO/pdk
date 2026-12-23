// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;

import java.io.IOException;

/**
 * Receivers of IMST: iM871A-USB and others with the same commands, see the Wireless M-Bus Host Controller Interface
 * Specification.
 *
 * <p>The mode and the output of the signal strength are set when the transport is opened. This lasts until the receiver
 * is restarted, nothing is written to its flash memory. {@link WMBusMode#C_AND_T} needs firmware 1.4 or later.</p>
 */
public final class ImstTransport extends CommandTransport {

    /** 57600 baud, 8 data bits, no parity and one stop bit */
    public static final SerialSettings DEFAULT_SETTINGS =
        new SerialSettings(57600, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);

    // It would be less than -120 dBm
    private static final int UNKNOWN_SIGNAL_STRENGTH = 0;

    // Start, control bits and endpoint, message identifier and length of the payload
    private static final int START = 0xA5;
    private static final int HEADER = 4;

    // Upper half of the second byte. Tells what follows the payload, the length does not include it.
    private static final int RESERVED = 0x10;
    private static final int TIMESTAMP = 0x20;
    private static final int SIGNAL_STRENGTH = 0x40;
    private static final int CRC = 0x80;

    private static final int DEVICE_MANAGEMENT = 1;
    private static final int RADIO_LINK = 2;
    private static final int LAST_ENDPOINT = 4;

    private static final int SET_CONFIGURATION = 0x03;
    private static final int GET_CONFIGURATION = 0x05;
    private static final int FRAME_INDICATION = 0x03;

    // Fields of the configuration are optional, these bits tell which ones are there
    private static final int DEVICE_MODE_FIELD = 0x01;
    private static final int LINK_MODE_FIELD = 0x02;
    private static final int SIGNAL_STRENGTH_FIELD = 0x10;
    private static final int TIMESTAMP_FIELD = 0x20;

    public ImstTransport(SerialTransport port, WMBusMode mode) {
        this(port, DEFAULT_SETTINGS, mode);
    }

    public ImstTransport(SerialTransport port, SerialSettings settings, WMBusMode mode) {
        super("IMST", port, settings, mode, UNKNOWN_SIGNAL_STRENGTH);
    }

    private static int code(WMBusMode mode) {
        switch (mode) {
            case C_AND_T:
                return 10;
            case C:
                return 7;
            case T:
                return 3;
            default:
                return 0;
        }
    }

    @Override
    void initialize() throws IOException {
        execute(SET_CONFIGURATION,
            0, // until it is restarted
            DEVICE_MODE_FIELD | LINK_MODE_FIELD,
            0, // receives meters
            code(mode),
            SIGNAL_STRENGTH_FIELD | TIMESTAMP_FIELD,
            1,
            0);
        // The answer does not tell whether each of the settings was accepted
        byte[] configuration = execute(GET_CONFIGURATION);
        if (linkMode(configuration) != code(mode)) {
            throw new IOException("The receiver does not support mode " + mode
                + (mode == WMBusMode.C_AND_T ? ", which needs firmware 1.4. Use C or T instead" : ""));
        }
    }

    private static int linkMode(byte[] configuration) throws IOException {
        int fields = configuration.length > 0 ? configuration[0] : 0;
        int position = (fields & DEVICE_MODE_FIELD) != 0 ? 2 : 1;
        if ((fields & LINK_MODE_FIELD) == 0 || position >= configuration.length) {
            throw new IOException("Unexpected answer of the receiver to a request for its configuration");
        }
        return configuration[position] & 0xFF;
    }

    /**
     * @return payload of the answer
     */
    private byte[] execute(int message, int... payload) throws IOException {
        byte[] request = new byte[HEADER + payload.length];
        request[0] = (byte) START;
        request[1] = DEVICE_MANAGEMENT;
        request[2] = (byte) message;
        request[3] = (byte) payload.length;
        for (int i = 0; i < payload.length; i++) {
            request[HEADER + i] = (byte) payload[i];
        }
        return execute(request, message + 1);
    }

    @Override
    int process(byte[] input, int position, int end) {
        if ((input[position] & 0xFF) != START) {
            return 1;
        }
        if (end - position < HEADER) {
            return 0;
        }
        int control = input[position + 1] & 0xF0;
        int endpoint = input[position + 1] & 0x0F;
        if ((control & RESERVED) != 0 || endpoint == 0 || endpoint > LAST_ENDPOINT) {
            return 1;
        }
        int message = input[position + 2] & 0xFF;
        int payload = position + HEADER;
        int length = input[position + 3] & 0xFF;
        int signalStrength = payload + length + ((control & TIMESTAMP) != 0 ? 4 : 0);
        int crc = signalStrength + ((control & SIGNAL_STRENGTH) != 0 ? 1 : 0);
        int next = crc + ((control & CRC) != 0 ? 2 : 0);
        if (next > end) {
            return 0;
        }
        if ((control & CRC) != 0 && crc(input, position + 1, crc) != ((input[crc] & 0xFF) | (input[crc + 1] & 0xFF) << 8)) {
            return 1;
        }
        if (endpoint == DEVICE_MANAGEMENT) {
            answer(message, input, payload, length);
        } else if (endpoint == RADIO_LINK && message == FRAME_INDICATION) {
            // The frame comes without its length field
            deliver(input, payload, length, (control & SIGNAL_STRENGTH) != 0 ? input[signalStrength] & 0xFF : UNKNOWN_SIGNAL_STRENGTH);
        }
        return next - position;
    }

    /**
     * CRC-16 of CCITT, least significant bit first
     */
    private static int crc(byte[] data, int start, int end) {
        int result = 0xFFFF;
        for (int i = start; i < end; i++) {
            result ^= data[i] & 0xFF;
            for (int bit = 0; bit < 8; bit++) {
                result = (result & 1) != 0 ? result >> 1 ^ 0x8408 : result >> 1;
            }
        }
        return ~result & 0xFFFF;
    }

    /**
     * The radio chip reports 45 at -100 dBm and 205 at -20 dBm.
     */
    @Override
    double toDbm(int value) {
        return (value - 45) / 2.0 - 100;
    }

}
