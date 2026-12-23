// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

public enum MBusValueType {

    /** There is no value, or the meter marked it as invalid. */
    NONE,
    /** Exact number: mantissa * 10^exponent */
    NUMBER,
    /** The meter sent a floating point number, or the exact one does not fit into 64 bits. */
    FLOAT,
    DATE,
    TIME,
    DATE_TIME,
    TEXT,
    /** Content of unknown meaning */
    BYTES

}
