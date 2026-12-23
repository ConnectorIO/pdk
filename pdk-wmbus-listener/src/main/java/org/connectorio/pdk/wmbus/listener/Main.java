// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.mbus.console.Console;

import java.io.IOException;

/**
 * Listens for wireless M-Bus frames on a USB or serial port.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] arguments) {
        Options options;
        try {
            options = Options.parse(arguments);
        } catch (IllegalArgumentException | IOException e) {
            System.err.println(e instanceof IOException ? "Unable to read keys: " + e : e.getMessage());
            System.err.println(Options.USAGE);
            System.exit(2);
            return;
        }
        if (options.list) {
            Console.printPorts();
            return;
        }
        try (WMBusListener listener = new WMBusListener(options, System.out, Console.outputCharset())) {
            // Releases the port on Ctrl+C
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    listener.close();
                } catch (IOException e) {
                    System.err.println(e.getMessage());
                }
            }));
            listener.run();
        } catch (IllegalArgumentException | IOException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

}
