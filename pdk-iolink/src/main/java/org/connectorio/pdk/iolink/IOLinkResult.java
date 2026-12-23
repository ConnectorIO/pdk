// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

/**
 * Outcome of an operation. Problems which are part of the daily business are reported this way instead of exceptions.
 */
public enum IOLinkResult {

    OK,
    /** There was no answer. */
    TIMEOUT,
    /** The answer was damaged or does not follow the standard. */
    MALFORMED,
    /** The device refused to read or write a parameter, see {@link IOLinkMaster#getErrorCode()}. */
    REJECTED,
    /** The device does not have this feature, or the master does not implement what the device asks for. */
    UNSUPPORTED,
    /** Not possible in the current state, see {@link IOLinkMaster#getState()}. */
    WRONG_STATE

}
