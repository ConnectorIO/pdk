// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Receivers of Radiocrafts: RC1180-MBUS and others with the same commands, see the MBUS User Manual.
 *
 * <p>The mode is set when the transport is opened, and meters are received whether they are registered or not. This lasts
 * until the receiver is restarted, nothing is written to its flash memory.</p>
 *
 * <p>The signal strength is known only if the receiver was configured to add it (RSSI_MODE), as this is possible in flash
 * memory only. All other parts of the output have to be the ones as delivered (DATA_INTERFACE 0).</p>
 */
public final class RadioCraftsTransport extends CommandTransport {

    /** 19200 baud, 8 data bits, no parity and one stop bit: the receiver as delivered */
    public static final SerialSettings DEFAULT_SETTINGS =
        new SerialSettings(19200, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);

    // It would be 0 dBm
    private static final int UNKNOWN_SIGNAL_STRENGTH = 0;

    private static final int CONFIGURE = 0x00;
    private static final int PROMPT = '>';
    private static final int SET_MODE = 'G';
    private static final int SET_INSTALL_MODE = 'I';
    private static final int READ_MEMORY = 'Y';
    private static final int EXIT = 'X';

    private static final int ACCEPT_ALL_METERS = 2;
    private static final int RSSI_MODE = 0x05;
    private static final int DATA_INTERFACE = 0x36;

    // The prompt follows whatever the receiver was about to send. Bytes of a frame can look like it, but don't end there.
    private static final long QUIET_MILLIS = 50;
    // The receiver drops an incomplete message after 2 seconds
    private static final long INPUT_TIMEOUT_MILLIS = 2100;

    private static final int NO_KEY = 0;

    // Whether the receiver is out of configuration mode, or about to be
    private volatile boolean receiving;
    private volatile boolean signalStrength;

    public RadioCraftsTransport(SerialTransport port, WMBusMode mode) {
        this(port, DEFAULT_SETTINGS, mode);
    }

    /**
     * @param settings if the receiver was configured to other ones than those as delivered
     */
    public RadioCraftsTransport(SerialTransport port, SerialSettings settings, WMBusMode mode) {
        super("Radiocrafts", port, settings, mode, UNKNOWN_SIGNAL_STRENGTH);
    }

    private static int code(WMBusMode mode) {
        switch (mode) {
            case C_AND_T:
                return 11;
            case C:
                return 9;
            case T:
                return 1;
            default:
                return 0;
        }
    }

    @Override
    void initialize() throws IOException {
        receiving = false;
        enterConfiguration();
        try {
            signalStrength = readMemory(RSSI_MODE) == 1;
            int output = readMemory(DATA_INTERFACE);
            if (output != 0) {
                throw new IOException("The receiver is configured to an output which is not supported, DATA_INTERFACE is " + output + " instead of 0");
            }
            set(SET_MODE, code(mode));
            set(SET_INSTALL_MODE, ACCEPT_ALL_METERS);
        } catch (IOException | RuntimeException e) {
            try {
                send(EXIT);
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
        // There is no answer to this one, frames can follow immediately
        receiving = true;
        send(EXIT);
    }

    private void enterConfiguration() throws IOException {
        if (requestPrompt()) {
            return;
        }
        // Still in configuration mode if an application ended during the setup. Otherwise this is taken for the length of
        // a message, which is dropped as there is no more of it.
        send(EXIT);
        pause(INPUT_TIMEOUT_MILLIS);
        if (!requestPrompt() && !requestPrompt()) {
            throw noAnswer();
        }
    }

    private boolean requestPrompt() throws IOException {
        clearAnswer(NO_KEY);
        send(CONFIGURE);
        int minimum = 1;
        // Continuous input is not an answer either
        long start = System.nanoTime();
        while (System.nanoTime() - start < TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MILLIS)) {
            byte[] data = awaitAnswer(minimum, QUIET_MILLIS, TIMEOUT_MILLIS);
            if (data == null) {
                return false;
            }
            if (data[data.length - 1] == PROMPT) {
                return true;
            }
            minimum = data.length + 1;
        }
        return false;
    }

    private int readMemory(int address) throws IOException {
        exchange(READ_MEMORY, 1);
        return exchange(address, 2)[0] & 0xFF;
    }

    private void set(int command, int value) throws IOException {
        exchange(command, 1);
        exchange(value, 1);
    }

    /**
     * @param length length of the answer including the prompt at its end
     */
    private byte[] exchange(int value, int length) throws IOException {
        clearAnswer(NO_KEY);
        send(value);
        byte[] result = awaitAnswer(length, 0, TIMEOUT_MILLIS);
        if (result == null || result.length != length || result[length - 1] != PROMPT) {
            throw new IOException("Unexpected answer of the receiver during its configuration");
        }
        return result;
    }

    private void send(int value) throws IOException {
        write(new byte[]{(byte) value}, 0, 1);
    }

    @Override
    int process(byte[] input, int position, int end) {
        if (receiving) {
            return processFrame(input, position, end, signalStrength);
        }
        collect(input, position, end - position);
        return end - position;
    }

    @Override
    double toDbm(int value) {
        return -value / 2.0;
    }

}
