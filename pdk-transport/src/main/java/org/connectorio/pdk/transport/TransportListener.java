// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.transport;

import java.io.IOException;

/**
 * Receives data from a {@link Transport}. The transport calls it from one thread at a time.
 */
public interface TransportListener {

    /**
     * @param data array owned by the transport, it is valid only during the call.
     */
    void received(byte[] data, int offset, int length);

    /**
     * The connection broke, there will be no more data. Not called when the transport is closed by its user.
     */
    void failed(IOException cause);

}
