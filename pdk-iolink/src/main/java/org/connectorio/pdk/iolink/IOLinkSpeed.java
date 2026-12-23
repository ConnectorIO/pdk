// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.iolink;

/**
 * Transmission rates. A device supports exactly one of them, the master tries all.
 */
public enum IOLinkSpeed {

    COM1(4800),
    COM2(38400),
    COM3(230400);

    private final int baudRate;

    IOLinkSpeed(int baudRate) {
        this.baudRate = baudRate;
    }

    public int getBaudRate() {
        return baudRate;
    }

    /**
     * Octets have 11 bits: start, 8 data bits, even parity and stop.
     */
    public long nanosOfOctets(int octets) {
        return nanosOfBits(11 * octets);
    }

    public long nanosOfBits(int bits) {
        return bits * 1_000_000_000L / baudRate;
    }

}
