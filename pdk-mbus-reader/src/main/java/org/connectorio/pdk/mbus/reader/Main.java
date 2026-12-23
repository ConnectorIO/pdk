// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.reader;

import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.console.Console;

import java.io.IOException;

/**
 * Reads a meter of a wired M-Bus.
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
        MBusResult result = MBusResult.OK;
        try (MBusReader reader = new MBusReader(options, System.out, Console.outputCharset())) {
            if (options.scan) {
                System.err.println("Searching, this can take a few minutes if there are many meters");
                int count = reader.scan();
                System.err.println(count == 0 ? "No meter answered. Check baud rate and wiring, --raw shows if there is any answer at all" : count + " found");
            } else {
                result = reader.read();
            }
        } catch (IOException e) {
            System.err.println(e.getMessage());
            System.exit(1);
            return;
        }
        if (result != MBusResult.OK) {
            System.err.println("Meter " + options.meter + ": " + MBusReader.explain(result));
            System.exit(1);
        }
    }

}
