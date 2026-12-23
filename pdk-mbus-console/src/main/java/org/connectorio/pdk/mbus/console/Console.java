// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.console;

import org.connectorio.pdk.mbus.security.MBusKeyStore;
import purejavacomm.CommPortIdentifier;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;

/**
 * What command line tools have in common.
 */
public final class Console {

    private Console() {
    }

    /**
     * @return charset of the standard output
     */
    public static Charset outputCharset() {
        // Java 19 and later, earlier versions if the output is a terminal, otherwise it is the default
        for (String property : new String[]{"stdout.encoding", "sun.stdout.encoding"}) {
            String name = System.getProperty(property);
            if (name != null && Charset.isSupported(name)) {
                return Charset.forName(name);
            }
        }
        return Charset.defaultCharset();
    }

    /**
     * @return names of serial ports
     */
    public static List<String> getPorts() {
        List<String> names = new ArrayList<>();
        Enumeration<?> ports = CommPortIdentifier.getPortIdentifiers();
        while (ports.hasMoreElements()) {
            names.add(((CommPortIdentifier) ports.nextElement()).getName());
        }
        return names;
    }

    public static void printPorts() {
        List<String> ports = getPorts();
        if (ports.isEmpty()) {
            System.err.println("There are no serial ports, or access to them is not permitted");
        }
        ports.forEach(System.out::println);
    }

    /**
     * @param file properties, identification number of the meter = 32 hexadecimal digits of the key
     */
    public static void readKeys(Path file, MBusKeyStore keys) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        }
        for (String meter : properties.stringPropertyNames()) {
            try {
                keys.add(meter, properties.getProperty(meter).trim());
            } catch (IllegalArgumentException e) {
                // Does not contain the key
                throw new IllegalArgumentException("Meter " + meter + " in " + file + ": " + e.getMessage());
            }
        }
    }

}
