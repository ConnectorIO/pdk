// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

/**
 * Modes of EN 13757-4 a receiver can listen to.
 */
public enum WMBusMode {
    /** Meters using C1 and T1. Usually a bit less sensitive than the other modes. */
    C_AND_T,
    /** C1, for example Kamstrup */
    C,
    /** T1 */
    T,
    /** S1 */
    S
}
