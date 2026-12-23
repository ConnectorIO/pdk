// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.transport.Transport;
import org.connectorio.pdk.transport.TransportListener;

import java.io.IOException;

/**
 * A receiver of wireless M-Bus frames, for example a USB stick. It is responsible for everything specific to the device:
 *
 * <ul>
 *   <li>its serial settings, which are applied to the port when the transport is opened,</li>
 *   <li>the commands which set it up,</li>
 *   <li>removal of the framing it uses, so that the listener gets nothing but frames as described by
 *   {@link #getFrameFormat()} and {@link #getTrailingBytes()},</li>
 *   <li>closing the port, also if the setup fails.</li>
 * </ul>
 *
 * <p>It does not verify, decrypt or decode frames, which is done by {@link WMBusReceiver}. It does not create threads,
 * look for ports or devices or connect again after a failure either, this is up to the application. Implementations must
 * not change settings of a device permanently.</p>
 */
public interface WMBusTransport extends Transport {

    /**
     * Opens the port and sets up the receiver. Blocks until the receiver confirmed its settings, if it is able to.
     *
     * @throws IOException if the port is not available, or the receiver does not answer or does not support the
     * settings. The port is closed in this case.
     */
    @Override
    void open(TransportListener listener) throws IOException;

    /**
     * Sends bytes to the device as they are.
     */
    @Override
    void write(byte[] data, int offset, int length) throws IOException;

    /**
     * @return format of the frames passed to the listener
     */
    WMBusFrameFormat getFrameFormat();

    /**
     * @return number of bytes which follow each frame. They are available as
     * {@link org.connectorio.pdk.mbus.decoder.MBusTelegram#getTrailer()}.
     */
    int getTrailingBytes();

    /**
     * @param trailer the bytes following a frame
     * @return signal strength in dBm, or {@link Double#NaN} if it is unknown.
     */
    double getSignalStrength(ByteSlice trailer);

}
