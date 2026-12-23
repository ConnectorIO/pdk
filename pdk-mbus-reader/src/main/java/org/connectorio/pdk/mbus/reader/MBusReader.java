// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.reader;

import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusHandler;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.console.MonitoringTransport;
import org.connectorio.pdk.mbus.console.RecordFormat;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.transport.SerialMBusTransport;
import org.connectorio.pdk.mbus.wired.MBusMaster;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.purejavacomm.PureJavaCommTransport;

import java.io.Closeable;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * Prints all telegrams of a meter.
 */
final class MBusReader implements Closeable, MBusHandler {

    private final Options options;
    private final PrintStream output;
    private final RecordFormat recordFormat;
    private final MBusMaster master;

    /**
     * @param charset the one used by the output
     */
    MBusReader(Options options, PrintStream output, Charset charset) {
        this.options = options;
        this.output = output;
        recordFormat = new RecordFormat(charset, options.raw);
        SerialTransport receiver = port(options.port);
        SerialTransport transmitter = options.transmitPort == null ? receiver : port(options.transmitPort);
        master = new MBusMaster(new SerialMBusTransport(receiver, transmitter, options.getSerialSettings()), options.keys)
            .setResponseTimeout(options.getTimeout())
            .setRetries(options.retries);
    }

    private SerialTransport port(String name) {
        SerialTransport port = new PureJavaCommTransport(name);
        return options.raw ? new MonitoringTransport(port, this::print) : port;
    }

    /**
     * @throws IOException if the port is not available or was removed
     */
    MBusResult read() throws IOException {
        master.open();
        return options.secondaryAddress == null
            ? master.read(options.primaryAddress, this)
            : master.read(options.secondaryAddress, this);
    }

    /**
     * @return number of meters found
     */
    int scan() throws IOException {
        master.open();
        int[] count = new int[1];
        master.search(new MBusHandler() {
            @Override
            public void onTelegram(MBusTelegram telegram) {
                count[0]++;
                print(telegram.getAddress() == null ? "meter without an address in its response" : describe(telegram.getAddress()));
            }

            @Override
            public void onRejected(MBusResult result, MBusAddress address) {
                count[0]++;
                print(describe(address) + ": " + (result == MBusResult.TIMEOUT ? "several meters or a disturbed response" : explain(result)));
            }
        });
        return count[0];
    }

    private static String describe(MBusAddress address) {
        // Without wildcards of the search
        return address.getManufacturerCode() == 0xFFFF
            ? String.format(Locale.ROOT, "%08X", address.getIdentificationNumber())
            : address + " " + address.getDeviceType();
    }

    @Override
    public void onTelegram(MBusTelegram telegram) {
        StringBuilder text = new StringBuilder(telegram.getAddress() == null
            ? "meter " + options.meter
            : describe(telegram.getAddress()));
        if (telegram.getStatus() > 0) {
            text.append(String.format(Locale.ROOT, " status %02X", telegram.getStatus()));
        }
        if (telegram.isApplicationError()) {
            text.append(" reports an error");
        }
        for (int i = 0; i < telegram.getRecords().size(); i++) {
            text.append(System.lineSeparator()).append("    ").append(recordFormat.format(telegram.getRecords().get(i)));
        }
        if (telegram.getRecords().size() == 0) {
            text.append(" data ").append(telegram.getData().toHexString());
        }
        print(text.toString());
    }

    static String explain(MBusResult result) {
        switch (result) {
            case TIMEOUT:
                return "no response. Check address, baud rate and wiring. --scan finds meters, --raw shows if there is any answer at all";
            case UNKNOWN_FORMAT:
                return "the response is a compact frame of an unknown format";
            case KEY_MISSING:
                return "the response is encrypted and there is no key for this meter";
            case WRONG_KEY:
                return "the key does not fit";
            case UNSUPPORTED:
                return "encryption is not supported";
            default:
                return "malformed response";
        }
    }

    // Raw data is printed by the thread of the port
    private synchronized void print(String text) {
        output.println(LocalTime.now().truncatedTo(ChronoUnit.MILLIS) + " " + text);
        output.flush();
    }

    @Override
    public void close() throws IOException {
        master.close();
    }

}
