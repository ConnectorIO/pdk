// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink.transport;

import org.connectorio.pdk.transport.SerialTransport;

import java.io.IOException;

/**
 * Line which tells the circuit to send a wake-up request. The circuit has to generate the pulse of 80 microseconds on
 * its own as soon as the line gets active, no computer is able to do this with a serial port.
 */
@FunctionalInterface
public interface WakeUpLine {

    WakeUpLine RTS = SerialTransport::setRts;

    WakeUpLine DTR = SerialTransport::setDtr;

    /**
     * @param port open port used for transmission
     */
    void set(SerialTransport port, boolean active) throws IOException;

}
