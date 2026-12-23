// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.util.Objects;

/**
 * Receivers which send nothing but frames, and which are configured by other means.
 *
 * <p>Initialization is limited to bytes which are sent once, after the port was opened. Nobody waits for an answer or
 * checks it: whatever the receiver returns is treated as any other input, so {@link WMBusReceiver} skips what is not a
 * frame. Receivers which need more than that deserve their own {@link WMBusTransport}.</p>
 */
public final class PlainTransport implements WMBusTransport {

    /** 9600 baud, 8 data bits, no parity and one stop bit */
    public static final SerialSettings DEFAULT_SETTINGS =
        new SerialSettings(9600, 8, SerialSettings.Parity.NONE, SerialSettings.StopBits.ONE);

    private final SerialTransport port;
    private final SerialSettings settings;
    private final WMBusFrameFormat frameFormat;
    private final int trailingBytes;
    private final byte[] initialization;

    /**
     * Uses the default settings, sends nothing and expects nothing behind the frames.
     */
    public PlainTransport(SerialTransport port, WMBusFrameFormat frameFormat) {
        this(port, DEFAULT_SETTINGS, frameFormat, 0);
    }

    /**
     * @param trailingBytes number of bytes the receiver adds to each frame
     * @param initialization sent to the receiver after the port was opened, can be empty.
     */
    public PlainTransport(SerialTransport port, SerialSettings settings, WMBusFrameFormat frameFormat, int trailingBytes, byte... initialization) {
        this.port = Objects.requireNonNull(port, "port");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.frameFormat = Objects.requireNonNull(frameFormat, "frameFormat");
        this.trailingBytes = trailingBytes;
        this.initialization = initialization.clone();
    }

    @Override
    public void open(TransportListener listener) throws IOException {
        if (port.isOpen()) {
            throw new IOException("The port is already open");
        }
        port.configure(settings);
        port.open(listener);
        if (initialization.length == 0) {
            return;
        }
        try {
            port.write(initialization, 0, initialization.length);
        } catch (IOException | RuntimeException e) {
            port.close();
            throw e;
        }
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        port.write(data, offset, length);
    }

    @Override
    public WMBusFrameFormat getFrameFormat() {
        return frameFormat;
    }

    @Override
    public int getTrailingBytes() {
        return trailingBytes;
    }

    /**
     * @return always {@link Double#NaN}, the meaning of the trailing bytes is not known.
     */
    @Override
    public double getSignalStrength(ByteSlice trailer) {
        return Double.NaN;
    }

    @Override
    public boolean isOpen() {
        return port.isOpen();
    }

    @Override
    public void close() throws IOException {
        port.close();
    }

    @Override
    public String toString() {
        return "plain receiver, frame format " + frameFormat + ", " + settings;
    }

}
