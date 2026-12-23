// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus;

/**
 * Outcome of an operation. Problems which are part of the daily business are reported this way instead of exceptions.
 */
public enum MBusResult {

    OK,
    /** The message is a fragment, more of them have to follow. */
    INCOMPLETE,
    /** It is a compact frame, the meter did not send the full frame which explains its content yet. */
    UNKNOWN_FORMAT,
    /** The message does not follow the standard or was damaged. */
    MALFORMED,
    /** The message is encrypted and there is no key for the meter. */
    KEY_MISSING,
    /** Verification after the decryption failed, usually because of a wrong key. */
    WRONG_KEY,
    /** The security mechanism is not implemented. */
    UNSUPPORTED,
    /** The meter did not answer. */
    TIMEOUT,
    /** The transport is closed or it failed. */
    DISCONNECTED

}
