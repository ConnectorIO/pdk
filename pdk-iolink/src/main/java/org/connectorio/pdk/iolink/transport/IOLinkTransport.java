// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink.transport;

import org.connectorio.pdk.iolink.IOLinkSpeed;
import org.connectorio.pdk.transport.Transport;

import java.io.IOException;

/**
 * Access to a single port, which has one device. Messages are written and received exactly as they are on the C/Q line,
 * each message of the master is written by a single call.
 */
public interface IOLinkTransport extends Transport {

    /**
     * Requests the device to listen (WURQ). Returns once the device is ready to receive messages, which takes it up to
     * 0.5 ms.
     */
    void wakeUp() throws IOException;

    /**
     * Changes the speed. Everything written before has to be transmitted with the previous one.
     */
    void setSpeed(IOLinkSpeed speed) throws IOException;

}
