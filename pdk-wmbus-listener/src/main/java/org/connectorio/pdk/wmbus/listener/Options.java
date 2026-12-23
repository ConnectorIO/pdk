// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.mbus.console.Console;
import org.connectorio.pdk.mbus.security.MBusKeyStore;
import org.connectorio.pdk.mbus.wireless.AmberTransport;
import org.connectorio.pdk.mbus.wireless.ImstTransport;
import org.connectorio.pdk.mbus.wireless.PlainTransport;
import org.connectorio.pdk.mbus.wireless.RadioCraftsTransport;
import org.connectorio.pdk.mbus.wireless.WMBusFrameFormat;
import org.connectorio.pdk.mbus.wireless.WMBusMode;
import org.connectorio.pdk.mbus.wireless.WMBusTransport;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Command line of the listener.
 */
final class Options {

    private static final List<String> RECEIVERS = List.of("amber", "imst", "radiocrafts", "plain");

    static final String USAGE = String.join(System.lineSeparator(),
        "Usage: java -jar pdk-wmbus-listener-all.jar --list",
        "       java -jar pdk-wmbus-listener-all.jar <port> [options]",
        "",
        "  --list            show serial ports",
        "  --keys <file>     properties file, one line for each meter: 8 digits = 32 hexadecimal digits of the key",
        "  --receiver <name> amber (default): AMB8465-M and others of Amber Wireless or Würth Elektronik",
        "                    imst: iM871A-USB",
        "                    radiocrafts: RC1180-MBUS and others",
        "                    plain: any other, which has to be configured by other means",
        "  --mode <name>     ct: C1 and T1 meters (default), c, t or s: only one of them with a better range.",
        "                    Not for plain receivers",
        "  --baud <rate>     baud rate, default 9600 for amber and plain, 57600 for imst, 19200 for radiocrafts",
        "                    (8 data bits, no parity, 1 stop bit)",
        "  --learn <hex>     DIF and VIF codes of a compact frame format, can be repeated",
        "  --raw             show all bytes exchanged with the receiver and the codes of each value as well",
        "",
        "For plain receivers only:",
        "  --format <name>   none: the receiver removes CRC fields (default), a or b: frame format including them",
        "  --trailing <n>    number of bytes the receiver adds to each frame, default 0",
        "  --init <hex>      bytes sent to the receiver after the port was opened");

    boolean list;
    boolean raw;
    String port;
    private String receiver = "amber";
    private WMBusMode mode;
    private Integer baudRate;
    private WMBusFrameFormat format = WMBusFrameFormat.NO_CRC;
    private int trailingBytes;
    private byte[] initialization = {};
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
        boolean plain = options.receiver.equals("plain");
        if (!plain && options.plainOption != null) {
            throw new IllegalArgumentException(options.plainOption + " needs --receiver plain");
        }
        if (plain && options.mode != null) {
            throw new IllegalArgumentException("The mode of a plain receiver can't be set");
        }
        return options;
    }

    private void set(String name, String value) throws IOException {
        switch (name) {
            case "--baud":
                baudRate = number(name, value);
                if (baudRate <= 0) {
                    throw new IllegalArgumentException("Invalid baud rate " + value);
                }
                break;
            case "--receiver":
                if (!RECEIVERS.contains(value)) {
                    throw new IllegalArgumentException("Unknown receiver " + value);
                }
                receiver = value;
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

    WMBusTransport createTransport(SerialTransport port) {
        WMBusMode mode = this.mode == null ? WMBusMode.C_AND_T : this.mode;
        switch (receiver) {
            case "amber":
                return new AmberTransport(port, settings(AmberTransport.DEFAULT_SETTINGS), mode);
            case "imst":
                return new ImstTransport(port, settings(ImstTransport.DEFAULT_SETTINGS), mode);
            case "radiocrafts":
                return new RadioCraftsTransport(port, settings(RadioCraftsTransport.DEFAULT_SETTINGS), mode);
            default:
                return new PlainTransport(port, settings(PlainTransport.DEFAULT_SETTINGS), format, trailingBytes, initialization);
        }
    }

    /**
     * @return whether the user asked for bytes behind the frames
     */
    boolean hasTrailer() {
        return trailingBytes > 0;
    }

    private SerialSettings settings(SerialSettings defaults) {
        return baudRate == null ? defaults : defaults.withBaudRate(baudRate);
    }

    private static WMBusMode mode(String value) {
        switch (value.toLowerCase(Locale.ROOT)) {
            case "ct":
                return WMBusMode.C_AND_T;
            case "c":
                return WMBusMode.C;
            case "t":
                return WMBusMode.T;
            case "s":
                return WMBusMode.S;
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
