// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

import org.connectorio.pdk.iolink.protocol.IOLinkEvent;

/**
 * Receives events of a device. They are confirmed after the handler returned, the device repeats them otherwise.
 */
public interface IOLinkEventHandler {

    /**
     * Devices of revision 1.0 may report events without any details, they are translated as defined by the standard.
     *
     * @param event valid during the call only, use {@link IOLinkEvent#copy()} to keep it.
     */
    void onEvent(IOLinkEvent event);

}
