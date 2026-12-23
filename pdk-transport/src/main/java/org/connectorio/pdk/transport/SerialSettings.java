// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.transport;

import java.util.Objects;

/**
 * Parameters of a serial line. Instances are immutable.
 */
public final class SerialSettings {

    public enum Parity {
        NONE, EVEN, ODD, MARK, SPACE
    }

    public enum StopBits {
        ONE, ONE_AND_HALF, TWO
    }

    private final int baudRate;
    private final int dataBits;
    private final Parity parity;
    private final StopBits stopBits;

    public SerialSettings(int baudRate, int dataBits, Parity parity, StopBits stopBits) {
        if (baudRate <= 0) {
            throw new IllegalArgumentException("Invalid baud rate " + baudRate);
        }
        if (dataBits < 5 || dataBits > 8) {
            throw new IllegalArgumentException("Invalid number of data bits " + dataBits);
        }
        this.baudRate = baudRate;
        this.dataBits = dataBits;
        this.parity = Objects.requireNonNull(parity, "parity");
        this.stopBits = Objects.requireNonNull(stopBits, "stopBits");
    }

    public int getBaudRate() {
        return baudRate;
    }

    public int getDataBits() {
        return dataBits;
    }

    public Parity getParity() {
        return parity;
    }

    public StopBits getStopBits() {
        return stopBits;
    }

    public SerialSettings withBaudRate(int baudRate) {
        return new SerialSettings(baudRate, dataBits, parity, stopBits);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SerialSettings)) {
            return false;
        }
        SerialSettings that = (SerialSettings) o;
        return baudRate == that.baudRate && dataBits == that.dataBits && parity == that.parity && stopBits == that.stopBits;
    }

    @Override
    public int hashCode() {
        return Objects.hash(baudRate, dataBits, parity, stopBits);
    }

    @Override
    public String toString() {
        return baudRate + " " + dataBits + " " + parity + " " + stopBits;
    }

}
