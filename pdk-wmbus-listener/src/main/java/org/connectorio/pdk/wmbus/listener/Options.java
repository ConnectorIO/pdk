// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.mbus.console.Console;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.wireless.WMBusFrameFormat;
import org.connectorio.pdk.transport.SerialSettings;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Command line of the listener.
 */
final class Options {

    static final String USAGE = String.join(System.lineSeparator(),
        "Usage: java -jar pdk-wmbus-listener-all.jar --list",
        "       java -jar pdk-wmbus-listener-all.jar <port> [options]",
        "",
        "  --list            show serial ports",
        "  --keys <file>     properties file, one line for each meter: 8 digits = 32 hexadecimal digits of the key",
        "  --mode <name>     ct: C1 and T1 meters (default), c, t or s: only one of them with a better range",
        "  --baud <rate>     baud rate, default 9600 (8 data bits, no parity, 1 stop bit)",
        "  --learn <hex>     DIF and VIF codes of a compact frame format, can be repeated",
        "  --raw             show all bytes exchanged with the receiver and the codes of each value as well",
        "",
        "  --receiver <name> amber (default) or plain for others, which have to be configured by other means.",
        "                    The following options are for plain receivers only:",
        "  --format <name>   none: the receiver removes CRC fields (default), a or b: frame format including them",
        "  --trailing <n>    number of bytes the receiver adds to each frame, default 0",
        "  --init <hex>      bytes sent to the receiver after the port was opened");

    boolean list;
    boolean raw;
    boolean amber = true;
    AmberTransport.Mode mode = AmberTransport.Mode.C_AND_T;
    String port;
    int baudRate = 9600;
    WMBusFrameFormat format = WMBusFrameFormat.NO_CRC;
    int trailingBytes;
    byte[] initialization = {};
    final List<byte[]> compactFrameFormats = new ArrayList<>();
    final MBusKeyStore keys = new MBusKeyStore();
    private String plainOption;

    static Options parse(String... arguments) throws IOException {
        Options options = new Options();
        for (int i = 0; i < arguments.length; i++) {
            String name = arguments[i];
            if (!name.startsWith("--")) {
                if (options.port != null) {
                    throw new IllegalArgumentException("Unexpected argument " + name);
                }
                options.port = name;
            } else if (name.equals("--list")) {
                options.list = true;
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
        if (options.amber && options.plainOption != null) {
            throw new IllegalArgumentException(options.plainOption + " needs --receiver plain");
        }
        return options;
    }

    private void set(String name, String value) throws IOException {
        switch (name) {
            case "--baud":
                baudRate = number(name, value);
                break;
            case "--receiver":
                if (!value.equals("amber") && !value.equals("plain")) {
                    throw new IllegalArgumentException("Unknown receiver " + value);
                }
                amber = value.equals("amber");
                break;
            case "--mode":
                mode = mode(value);
                break;
            case "--format":
                plainOption = name;
                format = format(value);
                break;
            case "--trailing":
                plainOption = name;
                trailingBytes = number(name, value);
                break;
            case "--keys":
                Console.readKeys(Path.of(value), keys);
                break;
            case "--learn":
                compactFrameFormats.add(bytes(name, value));
                break;
            case "--init":
                plainOption = name;
                initialization = bytes(name, value);
                break;
            default:
                throw new IllegalArgumentException("Unknown option " + name);
        }
    }

    SerialSettings getSerialSettings() {
        return new SerialSettings(baudRate, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);
    }

    private static AmberTransport.Mode mode(String value) {
        switch (value.toLowerCase(Locale.ROOT)) {
            case "ct":
                return AmberTransport.Mode.C_AND_T;
            case "c":
                return AmberTransport.Mode.C;
            case "t":
                return AmberTransport.Mode.T;
            case "s":
                return AmberTransport.Mode.S;
            default:
                throw new IllegalArgumentException("Unknown mode " + value);
        }
    }

    private static WMBusFrameFormat format(String value) {
        switch (value.toLowerCase(Locale.ROOT)) {
            case "none":
                return WMBusFrameFormat.NO_CRC;
            case "a":
                return WMBusFrameFormat.A;
            case "b":
                return WMBusFrameFormat.B;
            default:
                throw new IllegalArgumentException("Unknown frame format " + value);
        }
    }

    private static int number(String name, String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Value of " + name + " is not a number: " + value);
        }
    }

    private static byte[] bytes(String name, String value) {
        if (!value.matches("([0-9A-Fa-f]{2})+")) {
            throw new IllegalArgumentException("Value of " + name + " has to consist of pairs of hexadecimal digits");
        }
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(value.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }

}
