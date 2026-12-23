// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.wireless;

/**
 * The way frames are handed over by the receiver.
 */
public enum WMBusFrameFormat {

    /**
     * The receiver verified and removed the CRC fields. The length field does not count them.
     */
    NO_CRC {
        @Override
        int getSize(int length) {
            return length >= MINIMUM_CONTENT ? length + 1 : -1;
        }
    },

    /**
     * Frame format A of EN 13757-4 including all CRC fields.
     */
    A {
        @Override
        int getSize(int length) {
            return length >= MINIMUM_CONTENT ? length + 1 + 2 + 2 * ((length - 9 + 15) / 16) : -1;
        }
    },

    /**
     * Frame format B of EN 13757-4 including all CRC fields.
     */
    B {
        @Override
        int getSize(int length) {
            // The length includes the CRC fields. A third block has to consist of one byte at least.
            return length >= MINIMUM_CONTENT + 2 && length != 128 && length != 129 ? length + 1 : -1;
        }
    };

    // Link header (9 bytes) and the CI field
    private static final int MINIMUM_CONTENT = 10;

    /**
     * @param length value of the length field
     * @return number of bytes of the entire frame, -1 if there is no such frame.
     */
    abstract int getSize(int length);

}
