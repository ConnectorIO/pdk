// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.transport;

import java.io.Closeable;
import java.io.IOException;

/**
 * Connection to a device or a line. The transport owns everything needed to move bytes: the device itself, its streams
 * and threads. It knows nothing about the protocol.
 */
public interface Transport extends Closeable {

    /**
     * Opens the connection and starts to deliver received data.
     */
    void open(TransportListener listener) throws IOException;

    /**
     * Sends data. Returns after the data was handed over to the operating system or the device.
     */
    void write(byte[] data, int offset, int length) throws IOException;

    boolean isOpen();

    /**
     * Stops delivery of data and releases all resources. Closing a closed transport has no effect.
     */
    @Override
    void close() throws IOException;

}
