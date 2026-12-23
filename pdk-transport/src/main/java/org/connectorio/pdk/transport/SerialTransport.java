// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.transport;

import java.io.IOException;

/**
 * Transport over a serial port, to be implemented on top of any serial library.
 */
public interface SerialTransport extends Transport {

    /**
     * Applies the settings. They are used as soon as the port is open, or immediately if it is open already.
     */
    void configure(SerialSettings settings) throws IOException;

    SerialSettings getSettings();

    /**
     * Requires an open port.
     */
    void setRts(boolean on) throws IOException;

    /**
     * Requires an open port.
     */
    void setDtr(boolean on) throws IOException;

}
