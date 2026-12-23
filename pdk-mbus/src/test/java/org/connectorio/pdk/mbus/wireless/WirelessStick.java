// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import java.util.List;

import static org.connectorio.pdk.mbus.TestFrames.*;

/**
 * Sends the same frame over and over again.
 */
public final class WirelessStick {

    public final WMBusTransport transport;
    private final SimulatedStick port;
    private final byte[] output;

    private WirelessStick(WMBusTransport transport, SimulatedStick port, String output) {
        this.transport = transport;
        this.port = port;
        this.output = hex(output);
    }

    public static List<WirelessStick> all(String length, String content) {
        SimulatedStick amber = new AmberTransportTest.Stick(true, true);
        SimulatedStick imst = new ImstTransportTest.Stick(14);
        SimulatedStick radioCrafts = new RadioCraftsTransportTest.Stick(1);
        String frame = length + content;
        return List.of(
            new WirelessStick(new AmberTransport(amber, WMBusMode.C), amber, amber.output(frame, 1)),
            new WirelessStick(new ImstTransport(imst, WMBusMode.C), imst, imst.output(frame, 1)),
            new WirelessStick(new RadioCraftsTransport(radioCrafts, WMBusMode.C), radioCrafts, radioCrafts.output(frame, 1)));
    }

    public void receive() {
        port.listener.received(output, 0, output.length);
    }

}
