// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.transport;

import org.connectorio.pdk.buffer.RingBuffer;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;

/**
 * Hands received data over from the thread of the transport to the one which looks for frames.
 */
public final class ReceiveBuffer implements TransportListener {

    private final RingBuffer buffer;
    private volatile IOException failure;

    public ReceiveBuffer(int capacity) {
        buffer = new RingBuffer(capacity);
    }

    public RingBuffer getBuffer() {
        return buffer;
    }

    @Override
    public void received(byte[] data, int offset, int length) {
        buffer.write(data, offset, length);
    }

    @Override
    public void failed(IOException cause) {
        failure = cause;
        buffer.close();
    }

    /**
     * Reports a failure of the transport to the calling thread.
     */
    public void checkFailure() throws IOException {
        IOException cause = failure;
        if (cause != null) {
            throw new IOException("Transport failed: " + cause.getMessage(), cause);
        }
    }

}
