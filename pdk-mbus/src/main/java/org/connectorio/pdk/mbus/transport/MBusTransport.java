// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.transport;

import org.connectorio.pdk.transport.Transport;

import java.io.IOException;

/**
 * Access to a wired M-Bus.
 */
public interface MBusTransport extends Transport {

    /**
     * Changes the speed. Everything written before has to be transmitted with the previous one.
     */
    void setBaudRate(int baudRate) throws IOException;

}
