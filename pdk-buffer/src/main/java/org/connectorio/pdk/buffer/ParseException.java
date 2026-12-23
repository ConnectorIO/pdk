// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

/**
 * Data does not match the description of the protocol. Malformed frames are nothing special on noisy lines, therefore
 * there is one shared instance per reason and no stack trace. Catch it close to the parser and translate it into a
 * result. The position of the buffer tells where parsing stopped.
 */
public final class ParseException extends Exception {

    public enum Reason {
        /** The data ended before the message did, or a length field is negative. */
        TRUNCATED,
        /** A field with a fixed value had another one. */
        CONSTANT_MISMATCH,
        CHECKSUM_MISMATCH,
        /** Fields contradict each other. */
        VALIDATION_FAILED,
        /** A value which is not defined by the protocol. */
        UNKNOWN_VALUE,
        /** A structure contains itself too many times. */
        NESTED_TOO_DEEP;

        private final ParseException exception = new ParseException(this);

        public ParseException exception() {
            return exception;
        }
    }

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    private ParseException(Reason reason) {
        super(reason.name(), null, false, false);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }

}
