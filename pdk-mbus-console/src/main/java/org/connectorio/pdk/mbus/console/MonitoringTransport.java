// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.console;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.transport.SerialSettings;
import org.connectorio.pdk.transport.SerialTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.util.function.Consumer;

/**
 * Shows everything that is sent and received, which helps to find out what a device actually does.
 */
public final class MonitoringTransport implements SerialTransport {

    private final SerialTransport transport;
    private final Consumer<String> monitor;

    /**
     * @param monitor called by the threads which send and receive
     */
    public MonitoringTransport(SerialTransport transport, Consumer<String> monitor) {
        this.transport = transport;
        this.monitor = monitor;
    }

    @Override
    public void open(TransportListener listener) throws IOException {
        transport.open(new TransportListener() {
            @Override
            public void received(byte[] data, int offset, int length) {
                monitor.accept("raw " + new ByteSlice().set(data, offset, length).toHexString());
                listener.received(data, offset, length);
            }

            @Override
            public void failed(IOException cause) {
                listener.failed(cause);
            }
        });
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
        monitor.accept("sent " + new ByteSlice().set(data, offset, length).toHexString());
        transport.write(data, offset, length);
    }

    @Override
    public void configure(SerialSettings settings) throws IOException {
        transport.configure(settings);
    }

    @Override
    public SerialSettings getSettings() {
        return transport.getSettings();
    }

    @Override
    public void setRts(boolean on) throws IOException {
        transport.setRts(on);
    }

    @Override
    public void setDtr(boolean on) throws IOException {
        transport.setDtr(on);
    }

    @Override
    public boolean isOpen() {
        return transport.isOpen();
    }

    @Override
    public void close() throws IOException {
        transport.close();
    }

}
