// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus;

import org.connectorio.pdk.mbus.decoder.MBusTelegram;

/**
 * Receives decoded telegrams.
 */
public interface MBusHandler {

    /**
     * @param telegram it is reused for the next telegram and valid only during the call, use its copy to keep it.
     */
    void onTelegram(MBusTelegram telegram);

    /**
     * A wireless message was received, but its content is not available. Usually it is a meter of somebody else. The
     * master of a wired bus returns the result instead.
     *
     * @param sender address of the link layer. It is valid only during the call.
     */
    default void onRejected(MBusResult result, MBusAddress sender) {
    }

}
