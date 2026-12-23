// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.MBusHandler;
import org.connectorio.pdk.mbus.MBusResult;
import org.connectorio.pdk.mbus.console.MonitoringTransport;
import org.connectorio.pdk.mbus.console.RecordFormat;
import org.connectorio.pdk.mbus.decoder.MBusTelegram;
import org.connectorio.pdk.mbus.wireless.WMBusFrameFormat;
import org.connectorio.pdk.mbus.wireless.WMBusReceiver;
import org.connectorio.pdk.transport.Transport;
import org.connectorio.pdk.transport.purejavacomm.PureJavaCommTransport;

import java.io.Closeable;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

/**
 * Prints telegrams received through a serial port.
 */
final class WMBusListener implements Closeable, MBusHandler {

    private final Options options;
    private final PrintStream output;
    private final RecordFormat recordFormat;
    private final PureJavaCommTransport port;
    private final WMBusReceiver receiver;

    /**
     * @param charset the one used by the output
     */
    WMBusListener(Options options, PrintStream output, Charset charset) throws IOException {
        this.options = options;
        this.output = output;
        recordFormat = new RecordFormat(charset, options.raw);
        port = new PureJavaCommTransport(options.port);
        port.configure(options.getSerialSettings());
        Transport transport = options.raw ? new MonitoringTransport(port, this::print) : port;
        receiver = options.amber
            ? new WMBusReceiver(new AmberTransport(transport, options.mode), WMBusFrameFormat.NO_CRC, AmberTransport.TRAILING_BYTES, options.keys, this)
            : new WMBusReceiver(transport, options.format, options.trailingBytes, options.keys, this);
        options.compactFrameFormats.forEach(receiver::learnFormat);
    }

    /**
     * Listens until the listener is closed.
     *
     * @throws IOException if the port is not available or was removed
     */
    void run() throws IOException {
        receiver.open();
        if (options.initialization.length > 0) {
            port.write(options.initialization, 0, options.initialization.length);
        }
        print("listening on " + options.port + ", " + options.getSerialSettings() + ", " + (options.amber ? "Amber receiver, mode " + options.mode : "frame format " + options.format));
        receiver.run();
    }

    @Override
    public void onTelegram(MBusTelegram telegram) {
        StringBuilder text = new StringBuilder(telegram.getAddress() + " " + telegram.getAddress().getDeviceType());
        if (options.amber) {
            int signal = telegram.getTrailer().getUnsigned(0);
            text.append(signal == AmberTransport.UNKNOWN_SIGNAL_STRENGTH ? "" : " " + AmberTransport.toDbm(signal) + " dBm");
        } else if (telegram.getTrailer().length() > 0) {
            text.append(" trailer ").append(telegram.getTrailer().toHexString());
        }
        for (int i = 0; i < telegram.getRecords().size(); i++) {
            text.append(System.lineSeparator()).append("    ").append(recordFormat.format(telegram.getRecords().get(i)));
        }
        if (telegram.getRecords().size() == 0) {
            text.append(" data ").append(telegram.getData().toHexString());
        }
        print(text.toString());
    }

    @Override
    public void onRejected(MBusResult result, MBusAddress sender) {
        print(sender + " " + sender.getDeviceType() + ": " + explain(result));
    }

    private static String explain(MBusResult result) {
        switch (result) {
            case INCOMPLETE:
                return "part of a message, waiting for the rest";
            case UNKNOWN_FORMAT:
                return "compact frame, waiting for a full frame which explains it";
            case KEY_MISSING:
                return "encrypted, there is no key for this meter";
            case WRONG_KEY:
                return "the key does not fit";
            case UNSUPPORTED:
                return "encryption is not supported";
            default:
                return "malformed message";
        }
    }

    // Raw data is printed by the thread of the port
    private synchronized void print(String text) {
        output.println(LocalTime.now().truncatedTo(ChronoUnit.MILLIS) + " " + text);
        output.flush();
    }

    @Override
    public void close() throws IOException {
        receiver.close();
    }

}
