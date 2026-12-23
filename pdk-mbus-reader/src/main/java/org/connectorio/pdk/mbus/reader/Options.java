// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.reader;

import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.console.Console;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.transport.SerialSettings;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Command line of the reader.
 */
final class Options {

    static final String USAGE = String.join(System.lineSeparator(),
        "Usage: java -jar pdk-mbus-reader-all.jar --list",
        "       java -jar pdk-mbus-reader-all.jar <port> <meter> [options]",
        "       java -jar pdk-mbus-reader-all.jar <port> --scan [options]",
        "",
        "  <meter>           primary address: 0 to 250, or 254 if there is only one meter on the bus",
        "                    or identification number: all 8 digits, F stands for any digit. It can be followed by",
        "                    manufacturer, version and type, for example 12345678.KAM.1B.16",
        "",
        "  --list            show serial ports",
        "  --scan            find all meters which can be read by identification number",
        "  --baud <rate>     baud rate, default 2400",
        "  --parity <name>   even (default), none or odd",
        "  --tx <port>       port used for sending, if it is not the one used for receiving",
        "  --timeout <ms>    how long to wait for a response, the default depends on the baud rate",
        "  --retries <n>     how often a request is repeated, default 2",
        "  --keys <file>     properties file, one line for each meter: 8 digits = 32 hexadecimal digits of the key",
        "  --raw             show all bytes sent and received and the codes of each value as well");

    private static final int ANY_DEVICE = 254;
    private static final int MAXIMUM_DEVICE = 250;

    boolean list;
    boolean scan;
    boolean raw;
    String port;
    String transmitPort;
    String meter;
    int primaryAddress;
    /** Null if the primary address is used */
    MBusAddress secondaryAddress;
    int retries = 2;
    final MBusKeyStore keys = new MBusKeyStore();
    private int baudRate = 2400;
    private int timeout;
    private SerialSettings.Parity parity = SerialSettings.Parity.EVEN;

    static Options parse(String... arguments) throws IOException {
        Options options = new Options();
        for (int i = 0; i < arguments.length; i++) {
            String name = arguments[i];
            if (!name.startsWith("--")) {
                if (options.port == null) {
                    options.port = name;
                } else if (options.meter == null) {
                    options.setMeter(name);
                } else {
                    throw new IllegalArgumentException("Unexpected argument " + name);
                }
            } else if (name.equals("--list")) {
                options.list = true;
            } else if (name.equals("--scan")) {
                options.scan = true;
            } else if (name.equals("--raw")) {
                options.raw = true;
            } else if (i + 1 == arguments.length) {
                throw new IllegalArgumentException("Unknown option or missing value: " + name);
            } else {
                options.set(name, arguments[++i]);
            }
        }
        if (options.port == null && !options.list) {
            throw new IllegalArgumentException("Port is missing");
        }
        if ((options.meter == null) != (options.scan || options.list)) {
            throw new IllegalArgumentException(options.meter == null ? "Meter or --scan is missing" : "Either a meter, --scan or --list can be given");
        }
        return options;
    }

    private void setMeter(String value) {
        meter = value;
        if (value.matches("[0-9]{1,3}")) {
            primaryAddress = Integer.parseInt(value);
            if (primaryAddress > MAXIMUM_DEVICE && primaryAddress != ANY_DEVICE) {
                throw new IllegalArgumentException("Primary address " + value + " can't be assigned to a meter");
            }
        } else if (value.matches("[0-9]{4,7}")) {
            throw new IllegalArgumentException("Identification numbers have 8 digits, add leading zeros to " + value);
        } else {
            secondaryAddress = MBusAddress.parse(value);
        }
    }

    private void set(String name, String value) throws IOException {
        switch (name) {
            case "--baud":
                baudRate = number(name, value, 1);
                break;
            case "--parity":
                parity = parity(value);
                break;
            case "--tx":
                transmitPort = value;
                break;
            case "--timeout":
                timeout = number(name, value, 1);
                break;
            case "--retries":
                retries = number(name, value, 0);
                break;
            case "--keys":
                Console.readKeys(Path.of(value), keys);
                break;
            default:
                throw new IllegalArgumentException("Unknown option " + name);
        }
    }

    SerialSettings getSerialSettings() {
        return new SerialSettings(baudRate, 8, parity, SerialSettings.StopBits.ONE);
    }

    /**
     * @return milliseconds
     */
    long getTimeout() {
        // The request has up to 17 bytes of 11 bits, meters respond within 330 bits and 50 ms. The rest is a reserve for
        // slow adapters and meters.
        return timeout > 0 ? timeout : 500 + (17 * 11 + 330) * 1000L / baudRate;
    }

    private static SerialSettings.Parity parity(String value) {
        switch (value.toLowerCase(Locale.ROOT)) {
            case "even":
                return SerialSettings.Parity.EVEN;
            case "none":
                return SerialSettings.Parity.NONE;
            case "odd":
                return SerialSettings.Parity.ODD;
            default:
                throw new IllegalArgumentException("Unknown parity " + value);
        }
    }

    private static int number(String name, String value, int minimum) {
        try {
            int result = Integer.parseInt(value);
            if (result >= minimum) {
                return result;
            }
        } catch (NumberFormatException e) {
            // Same as a number out of range
        }
        throw new IllegalArgumentException("Invalid value of " + name + ": " + value);
    }

}
