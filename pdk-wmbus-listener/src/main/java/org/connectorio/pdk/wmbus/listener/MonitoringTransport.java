// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.wmbus.listener;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.transport.Transport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.util.function.Consumer;

/**
 * Shows everything that is received, which helps to find out what a receiver actually sends.
 */
final class MonitoringTransport implements Transport {

    private final Transport transport;
    private final Consumer<String> monitor;

    MonitoringTransport(Transport transport, Consumer<String> monitor) {
        this.transport = transport;
        this.monitor = monitor;
    }

    @Override
    public void open(TransportListener listener) throws IOException {
        transport.open(new TransportListener() {
            @Override
            public void received(byte[] data, int offset, int length) {
                monitor.accept(new ByteSlice().set(data, offset, length).toHexString());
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
        transport.write(data, offset, length);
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
