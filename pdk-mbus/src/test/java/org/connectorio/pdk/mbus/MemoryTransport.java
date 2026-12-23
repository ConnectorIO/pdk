// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.mbus.transport.MBusTransport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Transport connected to a simulated meter.
 */
public final class MemoryTransport implements MBusTransport {

    private final Function<String, String> meter;
    public final List<String> written = new ArrayList<>();
    public final List<Integer> baudRates = new ArrayList<>();
    private volatile TransportListener listener;

    /**
     * @param meter returns the response to a request, or null
     */
    public MemoryTransport(Function<String, String> meter) {
        this.meter = meter;
    }

    @Override
    public void open(TransportListener listener) {
        this.listener = listener;
    }

    public void receive(byte[] data) {
        listener.received(data, 0, data.length);
    }

    public void fail(IOException cause) {
        listener.failed(cause);
    }

    @Override
    public void write(byte[] data, int offset, int length) {
        String request = new ByteSlice().set(data, offset, length).toHexString();
        written.add(request);
        String response = meter.apply(request);
        if (response != null) {
            receive(TestFrames.hex(response));
        }
    }

    @Override
    public void setBaudRate(int baudRate) {
        baudRates.add(baudRate);
    }

    @Override
    public boolean isOpen() {
        return listener != null;
    }

    @Override
    public void close() {
        listener = null;
    }

}
