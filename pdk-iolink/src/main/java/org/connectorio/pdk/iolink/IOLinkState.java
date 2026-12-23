// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

public enum IOLinkState {

    /** There is no communication, or it was lost. */
    DISCONNECTED,
    /** Direct parameters are accessible. Devices of revision 1.0 stay here until they operate. */
    STARTUP,
    /** All parameters are accessible, there is no process data. */
    PREOPERATE,
    /** Process data is exchanged, parameters are still accessible. */
    OPERATE

}
