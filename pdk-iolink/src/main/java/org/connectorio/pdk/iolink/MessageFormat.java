// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

import org.connectorio.pdk.iolink.protocol.IOLinkDirectParameters;
import org.connectorio.pdk.iolink.protocol.IOLinkMSequenceType;

/**
 * M-sequence type together with the lengths used in one of the states.
 */
final class MessageFormat {

    static final MessageFormat STARTUP = new MessageFormat(IOLinkMSequenceType.TYPE_0, 1, 0, 0, false);

    private static final int REVISION_1_0 = 0x10;

    /** Type of messages with on-request data. */
    final IOLinkMSequenceType type;
    final int onRequestData;
    final int processDataIn;
    final int processDataOut;
    /**
     * Process data has messages of its own (TYPE_1_1) with two octets each, which alternate with the ones for on-request
     * data. Otherwise it is a part of each message.
     */
    final boolean interleaved;

    private MessageFormat(IOLinkMSequenceType type, int onRequestData, int processDataIn, int processDataOut, boolean interleaved) {
        this.type = type;
        this.onRequestData = onRequestData;
        this.processDataIn = processDataIn;
        this.processDataOut = processDataOut;
        this.interleaved = interleaved;
    }

    static boolean isLegacy(IOLinkDirectParameters parameters) {
        return (parameters.getRevision().getMajor() << 4 | parameters.getRevision().getMinor()) <= REVISION_1_0;
    }

    static MessageFormat preoperate(IOLinkDirectParameters parameters) {
        switch (parameters.getMSequenceCapability().getPreoperateCode()) {
            case 0:
                return STARTUP;
            case 1:
                return withoutProcessData(2);
            case 2:
                return withoutProcessData(8);
            default:
                return withoutProcessData(32);
        }
    }

    /**
     * @return null if the combination is not defined by the standard
     */
    static MessageFormat operate(IOLinkDirectParameters parameters) {
        int code = parameters.getMSequenceCapability().getOperateCode();
        int in = parameters.getProcessDataIn().getOctetCount();
        int out = parameters.getProcessDataOut().getOctetCount();
        if (in > 32 || out > 32) {
            return null;
        }
        if (in == 0 && out == 0) {
            switch (code) {
                case 0:
                    return STARTUP;
                case 1:
                    return withoutProcessData(2);
                case 6:
                    return withoutProcessData(8);
                case 7:
                    return withoutProcessData(32);
                default:
                    return null;
            }
        }
        if (isLegacy(parameters)) {
            // The code does not matter in revision 1.0
            return in + out > 2 ? interleaved(in, out) : withProcessData(1, in, out);
        }
        switch (code) {
            case 0:
                return in > 2 || out > 2 ? interleaved(in, out) : withProcessData(1, in, out);
            case 4:
                return withProcessData(1, in, out);
            case 5:
                return withProcessData(2, in, out);
            case 6:
                return withProcessData(8, in, out);
            case 7:
                return withProcessData(32, in, out);
            default:
                return null;
        }
    }

    private static MessageFormat withoutProcessData(int onRequestData) {
        return new MessageFormat(IOLinkMSequenceType.TYPE_1, onRequestData, 0, 0, false);
    }

    private static MessageFormat withProcessData(int onRequestData, int in, int out) {
        return new MessageFormat(IOLinkMSequenceType.TYPE_2, onRequestData, in, out, false);
    }

    private static MessageFormat interleaved(int in, int out) {
        return new MessageFormat(IOLinkMSequenceType.TYPE_1, 2, in, out, true);
    }

    /**
     * Shortest time from one message to the next one until the device operates.
     */
    int recoveryBits() {
        return onRequestData <= 2 ? 100 : onRequestData <= 8 ? 210 : 550;
    }

    /**
     * Longest duration of a message together with its answer. The device may wait 10 bit times before the answer and 3
     * between its octets.
     */
    int sequenceBits() {
        int in = interleaved ? 0 : processDataIn;
        int out = interleaved ? 0 : processDataOut;
        // Interleaved process data has the same lengths as on-request data
        int octets = 2 + out + onRequestData + in + 1;
        return 11 * octets + 10 + 3 * (onRequestData + in);
    }

}
