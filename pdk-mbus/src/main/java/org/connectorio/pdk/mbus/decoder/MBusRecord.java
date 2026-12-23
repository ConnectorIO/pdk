// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.mbus.protocol.MBusFunction;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Locale;

/**
 * Value reported by a meter together with its meaning. Numbers are scaled to the unit of the quantity.
 *
 * <p>Methods which return objects like String, BigDecimal or LocalDateTime create them on each call. All others do not
 * allocate anything.</p>
 */
public final class MBusRecord {

    static final int MAXIMUM_QUALIFIERS = 32;

    private static final double[] POWERS = new double[23];

    static {
        for (int i = 0; i < POWERS.length; i++) {
            POWERS[i] = Double.parseDouble("1e" + i);
        }
    }

    final ByteSlice header = new ByteSlice();
    final ByteSlice data = new ByteSlice();
    final ByteSlice unitText = new ByteSlice();
    final int[] qualifiers = new int[MAXIMUM_QUALIFIERS];
    int qualifierCount;
    MBusFunction function;
    long storageNumber;
    int tariff;
    int subUnit;
    MBusQuantity quantity;
    /** Null if the unit was sent by the meter as text */
    String unit;
    boolean faulty;

    MBusValueType type;
    long mantissa;
    int exponent;
    boolean unsigned;
    double floatingPoint;
    /** The value is sent * factor * 10^exponent + offset * 10^offsetExponent, not used if the factor is zero. */
    float sent;
    int sentFactor;
    long sentOffset;
    int sentOffsetExponent;
    int year;
    int month;
    int day;
    int hour;
    int minute;
    int second;

    MBusRecord() {
    }

    void reset() {
        header.clear();
        data.clear();
        unitText.clear();
        qualifierCount = 0;
        function = MBusFunction.INSTANTANEOUS;
        storageNumber = 0;
        tariff = 0;
        subUnit = 0;
        quantity = MBusQuantity.UNKNOWN;
        unit = "";
        faulty = false;
        type = MBusValueType.NONE;
        mantissa = 0;
        exponent = 0;
        unsigned = false;
        floatingPoint = 0;
        sent = 0;
        sentFactor = 0;
        year = 0;
        month = 0;
        day = 0;
        hour = 0;
        minute = 0;
        second = 0;
    }

    /**
     * @return independent copy, which stays valid after the next telegram.
     */
    public MBusRecord copy() {
        MBusRecord copy = new MBusRecord();
        copy.copyFrom(this);
        return copy;
    }

    void copyFrom(MBusRecord other) {
        header.copyFrom(other.header);
        data.copyFrom(other.data);
        unitText.copyFrom(other.unitText);
        System.arraycopy(other.qualifiers, 0, qualifiers, 0, other.qualifierCount);
        qualifierCount = other.qualifierCount;
        function = other.function;
        storageNumber = other.storageNumber;
        tariff = other.tariff;
        subUnit = other.subUnit;
        quantity = other.quantity;
        unit = other.unit;
        faulty = other.faulty;
        type = other.type;
        mantissa = other.mantissa;
        exponent = other.exponent;
        unsigned = other.unsigned;
        floatingPoint = other.floatingPoint;
        sent = other.sent;
        sentFactor = other.sentFactor;
        sentOffset = other.sentOffset;
        sentOffsetExponent = other.sentOffsetExponent;
        year = other.year;
        month = other.month;
        day = other.day;
        hour = other.hour;
        minute = other.minute;
        second = other.second;
    }

    /**
     * @return DIF, DIFE, VIF and VIFE. They identify the record within telegrams of a given type of meter.
     */
    public ByteSlice getHeader() {
        return header;
    }

    /**
     * @return data as transmitted
     */
    public ByteSlice getData() {
        return data;
    }

    public MBusFunction getFunction() {
        return function;
    }

    public long getStorageNumber() {
        return storageNumber;
    }

    public int getTariff() {
        return tariff;
    }

    public int getSubUnit() {
        return subUnit;
    }

    public MBusQuantity getQuantity() {
        return quantity;
    }

    /**
     * @return unit of the value, empty if it has none. Allocates only if the meter describes the unit with a text.
     */
    public String getUnit() {
        return unit == null ? reversed(unitText) : unit;
    }

    /**
     * @return number of VIFE codes which change the meaning of the value, for example "per hour" or "accumulation of
     * negative contributions only". Correction factors are not counted, they are already applied.
     */
    public int getQualifierCount() {
        return qualifierCount;
    }

    public int getQualifier(int index) {
        if (index < 0 || index >= qualifierCount) {
            throw new IndexOutOfBoundsException("index " + index + " of " + qualifierCount);
        }
        return qualifiers[index];
    }

    /**
     * @return true if the meter reported that the value is not usable
     */
    public boolean isFaulty() {
        return faulty;
    }

    public MBusValueType getType() {
        return type;
    }

    public boolean isNumber() {
        return type == MBusValueType.NUMBER || type == MBusValueType.FLOAT;
    }

    /**
     * @return true for exact numbers without decimal places. This depends on the header only, never on the value.
     */
    public boolean isIntegral() {
        return type == MBusValueType.NUMBER && exponent >= 0;
    }

    /**
     * @return digits of an exact number, the value is mantissa * 10^exponent.
     */
    public long getMantissa() {
        require(type == MBusValueType.NUMBER);
        return mantissa;
    }

    public int getExponent() {
        require(type == MBusValueType.NUMBER);
        return exponent;
    }

    /**
     * @return true if the mantissa is an unsigned number and uses all its 64 bits
     */
    public boolean isUnsignedMantissa() {
        return unsigned;
    }

    public double doubleValue() {
        require(isNumber());
        if (type == MBusValueType.FLOAT) {
            return floatingPoint;
        }
        double number = unsigned ? (mantissa >>> 1) * 2.0 + (mantissa & 1) : mantissa;
        return scale(number, exponent);
    }

    static double scale(double number, int exponent) {
        int digits = Math.abs(exponent);
        double power = digits < POWERS.length ? POWERS[digits] : Math.pow(10, digits);
        // Division gives the nearest representable value, a multiplication by 0.001 does not
        return exponent < 0 ? number / power : number * power;
    }

    /**
     * @return the value without decimal places. A value which does not fit is limited to the range of long.
     */
    public long longValue() {
        require(isNumber());
        if (type == MBusValueType.FLOAT) {
            return (long) floatingPoint;
        }
        if (exponent == 0) {
            return mantissa;
        }
        long result = mantissa;
        for (int i = exponent; i < 0; i++) {
            result /= 10;
        }
        for (int i = exponent; i > 0; i--) {
            if (Math.abs(result) > Long.MAX_VALUE / 10) {
                return result < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
            }
            result *= 10;
        }
        return result;
    }

    public BigDecimal toBigDecimal() {
        require(isNumber());
        if (type == MBusValueType.FLOAT) {
            if (sentFactor == 0) {
                return new BigDecimal(Double.toString(floatingPoint));
            }
            // The shortest representation of what was sent, digits beyond its precision are meaningless.
            BigDecimal value = new BigDecimal(Float.toString(sent)).multiply(BigDecimal.valueOf(sentFactor)).scaleByPowerOfTen(exponent);
            return sentOffset == 0 ? value : value.add(BigDecimal.valueOf(sentOffset).scaleByPowerOfTen(sentOffsetExponent));
        }
        BigInteger digits = unsigned ? new BigInteger(Long.toUnsignedString(mantissa)) : BigInteger.valueOf(mantissa);
        return new BigDecimal(digits, -exponent);
    }

    public int getYear() {
        return year;
    }

    public int getMonth() {
        return month;
    }

    public int getDay() {
        return day;
    }

    public int getHour() {
        return hour;
    }

    public int getMinute() {
        return minute;
    }

    public int getSecond() {
        return second;
    }

    public LocalDate toLocalDate() {
        require(type == MBusValueType.DATE || type == MBusValueType.DATE_TIME);
        return LocalDate.of(year, month, day);
    }

    public LocalTime toLocalTime() {
        require(type == MBusValueType.TIME || type == MBusValueType.DATE_TIME);
        return LocalTime.of(hour, minute, second);
    }

    public LocalDateTime toLocalDateTime() {
        require(type == MBusValueType.DATE_TIME);
        return LocalDateTime.of(year, month, day, hour, minute, second);
    }

    public String getText() {
        require(type == MBusValueType.TEXT);
        return reversed(data);
    }

    /**
     * @return true if it is the current value: neither a maximum, a stored one, one of a tariff nor of a subunit.
     */
    public boolean isCurrentValue() {
        return function == MBusFunction.INSTANTANEOUS && storageNumber == 0 && tariff == 0 && subUnit == 0;
    }

    /**
     * @return name composed of quantity and all non default attributes, for example VOLUME_MAXIMUM_S1
     */
    public String getName() {
        StringBuilder name = new StringBuilder(quantity.name());
        if (function != MBusFunction.INSTANTANEOUS) {
            name.append('_').append(function.name());
        }
        if (storageNumber != 0) {
            name.append("_S").append(storageNumber);
        }
        if (tariff != 0) {
            name.append("_T").append(tariff);
        }
        if (subUnit != 0) {
            name.append("_U").append(subUnit);
        }
        for (int i = 0; i < qualifierCount; i++) {
            name.append(String.format(Locale.ROOT, "_Q%02X", qualifiers[i]));
        }
        return name.toString();
    }

    @Override
    public String toString() {
        String text = getUnit();
        return getName() + "=" + valueToString() + (text.isEmpty() ? "" : " " + text);
    }

    private String valueToString() {
        switch (type) {
            case NUMBER:
            case FLOAT:
                return toBigDecimal().toPlainString();
            case DATE:
                return toLocalDate().toString();
            case TIME:
                return toLocalTime().toString();
            case DATE_TIME:
                return toLocalDateTime().toString();
            case TEXT:
                return getText();
            case BYTES:
                return data.toHexString();
            default:
                return "none";
        }
    }

    private void require(boolean condition) {
        if (!condition) {
            throw new IllegalStateException("The value is of type " + type);
        }
    }

    private static String reversed(ByteSlice slice) {
        byte[] bytes = new byte[slice.length()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = slice.get(bytes.length - 1 - i);
        }
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }


}
