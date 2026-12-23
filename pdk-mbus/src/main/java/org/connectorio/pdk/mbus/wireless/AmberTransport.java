// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;

import java.io.IOException;

/**
 * Receivers of Amber Wireless, now Würth Elektronik: AMB8465-M (USB stick), AMB8426-M (Metis-I) and others with the
 * same commands, see the manual of Metis-I.
 *
 * <p>The mode is set when the transport is opened. This lasts until the receiver is restarted, nothing is written to its
 * flash memory. Both ways of output are supported, whatever the receiver is configured to: plain frames (as delivered)
 * and command output, with or without signal strength.</p>
 */
public final class AmberTransport extends CommandTransport {

    /** 9600 baud, 8 data bits, no parity and one stop bit: the receiver as delivered */
    public static final SerialSettings DEFAULT_SETTINGS =
        new SerialSettings(9600, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);

    // Actual values never get that low
    private static final int UNKNOWN_SIGNAL_STRENGTH = 0x80;

    private static final int START = 0xFF;
    private static final int CONFIRMATION = 0x80;
    private static final int DATA_INDICATION = 0x03;
    private static final int SET_MODE = 0x04;
    private static final int GET_SETTING = 0x0A;
    private static final int SETTING_COMMAND_OUTPUT = 5;
    private static final int SETTING_SIGNAL_STRENGTH = 69;

    // Start, command, length and checksum
    private static final int OVERHEAD = 4;

    private volatile boolean commandOutput;
    private volatile boolean signalStrength;

    public AmberTransport(SerialTransport port, WMBusMode mode) {
        this(port, DEFAULT_SETTINGS, mode);
    }

    /**
     * @param settings if the receiver was configured to other ones than those as delivered
     */
    public AmberTransport(SerialTransport port, SerialSettings settings, WMBusMode mode) {
        super("Amber", port, settings, mode, UNKNOWN_SIGNAL_STRENGTH);
    }

    private static int code(WMBusMode mode) {
        switch (mode) {
            case C_AND_T:
                return 0x09;
            case C:
                return 0x0E;
            case T:
                return 0x08;
            default:
                return 0x03;
        }
    }

    @Override
    void initialize() throws IOException {
        commandOutput = readSetting(SETTING_COMMAND_OUTPUT) == 1;
        signalStrength = readSetting(SETTING_SIGNAL_STRENGTH) == 1;
        byte[] result = execute(SET_MODE, code(mode));
        if (result.length != 1 || result[0] != 0) {
            throw new IOException("The receiver does not support mode " + mode);
        }
    }

    private int readSetting(int position) throws IOException {
        byte[] result = execute(GET_SETTING, position, 1);
        if (result.length != 3 || result[0] != position || result[1] != 1) {
            throw new IOException("Unexpected answer of the receiver to a request for setting " + position);
        }
        return result[2];
    }

    /**
     * @return data of the confirmation
     */
    private byte[] execute(int command, int... parameters) throws IOException {
        byte[] request = new byte[parameters.length + OVERHEAD];
        request[0] = (byte) START;
        request[1] = (byte) command;
        request[2] = (byte) parameters.length;
        for (int i = 0; i < parameters.length; i++) {
            request[3 + i] = (byte) parameters[i];
        }
        request[request.length - 1] = checksum(request, 0, request.length - 1);
        return execute(request, command | CONFIRMATION);
    }

    @Override
    int process(byte[] input, int position, int end) {
        return isReady() && !commandOutput ? processFrame(input, position, end, signalStrength) : processMessage(input, position, end);
    }

    /**
     * Command output and confirmations: start, command, length, data and checksum.
     */
    private int processMessage(byte[] input, int position, int end) {
        if ((input[position] & 0xFF) != START) {
            return 1;
        }
        if (end - position < 3) {
            return 0;
        }
        int command = input[position + 1] & 0xFF;
        // Frames received during the setup do not start a message
        if (command != DATA_INDICATION && (command & CONFIRMATION) == 0) {
            return 1;
        }
        int length = input[position + 2] & 0xFF;
        int size = length + OVERHEAD;
        if (size > end - position) {
            return 0;
        }
        if (checksum(input, position, size - 1) != input[position + size - 1]) {
            return 1;
        }
        if (command == DATA_INDICATION) {
            deliver(input, position + 3, length, signalStrength);
        } else {
            answer(command, input, position + 3, length);
        }
        return size;
    }

    private static byte checksum(byte[] data, int offset, int length) {
        byte result = 0;
        for (int i = 0; i < length; i++) {
            result ^= data[offset + i];
        }
        return result;
    }

    @Override
    double toDbm(int value) {
        return (value >= 128 ? value - 256 : value) / 2.0 - 74;
    }

}
