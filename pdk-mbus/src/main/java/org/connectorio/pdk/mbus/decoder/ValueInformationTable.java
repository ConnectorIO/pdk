// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;


import static org.connectorio.pdk.mbus.decoder.MBusQuantity.*;

/**
 * Meaning of the value information field (EN 13757-3): the primary table, the first (0xFD) and the second (0xFB)
 * extension table.
 */
final class ValueInformationTable {

    private static final int MINUTE = 60;
    private static final int HOUR = 3600;
    private static final int DAY = 86400;
    private static final int[] SECOND_TO_DAY = {1, MINUTE, HOUR, DAY};

    private static final Entry[] PRIMARY = new Entry[128];
    private static final Entry[] EXTENSION_FD = new Entry[128];
    private static final Entry[] EXTENSION_FB = new Entry[128];

    static {
        decades(PRIMARY, 0x00, 8, ENERGY, -3);
        decades(PRIMARY, 0x08, 8, ENERGY_JOULE, 0);
        decades(PRIMARY, 0x10, 8, VOLUME, -6);
        decades(PRIMARY, 0x18, 8, MASS, -3);
        durations(PRIMARY, 0x20, ON_TIME);
        durations(PRIMARY, 0x24, OPERATING_TIME);
        decades(PRIMARY, 0x28, 8, POWER, -3);
        decades(PRIMARY, 0x30, 8, POWER_JOULE_PER_HOUR, 0);
        decades(PRIMARY, 0x38, 8, VOLUME_FLOW, -6);
        decades(PRIMARY, 0x40, 8, VOLUME_FLOW, -7, MINUTE);
        decades(PRIMARY, 0x48, 8, VOLUME_FLOW, -9, HOUR);
        decades(PRIMARY, 0x50, 8, MASS_FLOW, -3);
        decades(PRIMARY, 0x58, 4, FLOW_TEMPERATURE, -3);
        decades(PRIMARY, 0x5C, 4, RETURN_TEMPERATURE, -3);
        decades(PRIMARY, 0x60, 4, TEMPERATURE_DIFFERENCE, -3);
        decades(PRIMARY, 0x64, 4, EXTERNAL_TEMPERATURE, -3);
        decades(PRIMARY, 0x68, 4, PRESSURE, -3);
        single(PRIMARY, 0x6C, DATE);
        single(PRIMARY, 0x6D, DATE_TIME);
        single(PRIMARY, 0x6E, HEAT_COST_ALLOCATION);
        durations(PRIMARY, 0x70, AVERAGING_DURATION);
        durations(PRIMARY, 0x74, ACTUALITY_DURATION);
        single(PRIMARY, 0x78, FABRICATION_NUMBER);
        single(PRIMARY, 0x79, ENHANCED_IDENTIFICATION);
        single(PRIMARY, 0x7A, BUS_ADDRESS);
        single(PRIMARY, 0x7C, PLAIN_TEXT);
        single(PRIMARY, 0x7F, MANUFACTURER_SPECIFIC);

        decades(EXTENSION_FD, 0x00, 4, CREDIT, -3);
        decades(EXTENSION_FD, 0x04, 4, DEBIT, -3);
        singles(EXTENSION_FD, 0x08, ACCESS_NUMBER, MEDIUM, MANUFACTURER, PARAMETER_SET_IDENTIFICATION, MODEL_VERSION,
            HARDWARE_VERSION, FIRMWARE_VERSION, SOFTWARE_VERSION, CUSTOMER_LOCATION, CUSTOMER, ACCESS_CODE, ACCESS_CODE,
            ACCESS_CODE, ACCESS_CODE, PASSWORD, ERROR_FLAGS, ERROR_MASK, SECURITY_KEY, DIGITAL_OUTPUT, DIGITAL_INPUT,
            BAUD_RATE, RESPONSE_DELAY, RETRY, REMOTE_CONTROL, FIRST_STORAGE_NUMBER, LAST_STORAGE_NUMBER, STORAGE_BLOCK_SIZE);
        durations(EXTENSION_FD, 0x24, STORAGE_INTERVAL);
        singles(EXTENSION_FD, 0x28, STORAGE_INTERVAL_MONTHS, STORAGE_INTERVAL_YEARS);
        durations(EXTENSION_FD, 0x2C, DURATION_SINCE_READOUT);
        single(EXTENSION_FD, 0x30, TARIFF_START);
        for (int i = 1; i < 4; i++) {
            EXTENSION_FD[0x30 + i] = new Entry(TARIFF_DURATION, 0, SECOND_TO_DAY[i]);
        }
        durations(EXTENSION_FD, 0x34, TARIFF_PERIOD);
        singles(EXTENSION_FD, 0x38, TARIFF_PERIOD_MONTHS, TARIFF_PERIOD_YEARS, DIMENSIONLESS, CONTAINER);
        durations(EXTENSION_FD, 0x3C, TRANSMISSION_PERIOD);
        decades(EXTENSION_FD, 0x40, 16, VOLTAGE, -9);
        decades(EXTENSION_FD, 0x50, 16, CURRENT, -12);
        singles(EXTENSION_FD, 0x60, RESET_COUNTER, CUMULATION_COUNTER, CONTROL_SIGNAL, DAY_OF_WEEK, WEEK_NUMBER, DAY_CHANGE,
            PARAMETER_ACTIVATION, SUPPLIER_INFORMATION);
        // Hours, days, months, years
        hoursToYears(0x68, DURATION_SINCE_CUMULATION, DURATION_SINCE_CUMULATION_MONTHS, DURATION_SINCE_CUMULATION_YEARS);
        hoursToYears(0x6C, BATTERY_OPERATING_TIME, BATTERY_OPERATING_TIME_MONTHS, BATTERY_OPERATING_TIME_YEARS);
        singles(EXTENSION_FD, 0x70, BATTERY_CHANGE, SIGNAL_LEVEL, DAYLIGHT_SAVING, LISTENING_WINDOW);
        EXTENSION_FD[0x74] = new Entry(REMAINING_BATTERY_LIFE, 0, DAY);
        singles(EXTENSION_FD, 0x75, STOP_COUNT, CONTAINER);

        decades(EXTENSION_FB, 0x00, 2, ENERGY, 5);
        decades(EXTENSION_FB, 0x02, 2, REACTIVE_ENERGY, 3);
        decades(EXTENSION_FB, 0x04, 2, APPARENT_ENERGY, 3);
        decades(EXTENSION_FB, 0x08, 2, ENERGY_JOULE, 8);
        decades(EXTENSION_FB, 0x0C, 4, ENERGY_CALORIE, 5);
        decades(EXTENSION_FB, 0x10, 2, VOLUME, 2);
        decades(EXTENSION_FB, 0x14, 4, REACTIVE_POWER, 0);
        decades(EXTENSION_FB, 0x18, 2, MASS, 5);
        decades(EXTENSION_FB, 0x1A, 2, RELATIVE_HUMIDITY, -1);
        decades(EXTENSION_FB, 0x20, 1, VOLUME_CUBIC_FEET, 0);
        decades(EXTENSION_FB, 0x21, 1, VOLUME_CUBIC_FEET, -1);
        decades(EXTENSION_FB, 0x22, 2, VOLUME_GALLON, -1);
        decades(EXTENSION_FB, 0x24, 1, VOLUME_FLOW_GALLON_PER_MINUTE, -3);
        single(EXTENSION_FB, 0x25, VOLUME_FLOW_GALLON_PER_MINUTE);
        single(EXTENSION_FB, 0x26, VOLUME_FLOW_GALLON_PER_HOUR);
        decades(EXTENSION_FB, 0x28, 2, POWER, 5);
        single(EXTENSION_FB, 0x2A, PHASE_VOLTAGE_ANGLE);
        single(EXTENSION_FB, 0x2B, PHASE_CURRENT_ANGLE);
        decades(EXTENSION_FB, 0x2C, 4, FREQUENCY, -3);
        decades(EXTENSION_FB, 0x30, 2, POWER_JOULE_PER_HOUR, 8);
        decades(EXTENSION_FB, 0x34, 4, APPARENT_POWER, 0);
        decades(EXTENSION_FB, 0x58, 4, FLOW_TEMPERATURE_FAHRENHEIT, -3);
        decades(EXTENSION_FB, 0x5C, 4, RETURN_TEMPERATURE_FAHRENHEIT, -3);
        decades(EXTENSION_FB, 0x60, 4, TEMPERATURE_DIFFERENCE_FAHRENHEIT, -3);
        decades(EXTENSION_FB, 0x64, 4, EXTERNAL_TEMPERATURE_FAHRENHEIT, -3);
        decades(EXTENSION_FB, 0x70, 4, TEMPERATURE_LIMIT_FAHRENHEIT, -3);
        decades(EXTENSION_FB, 0x74, 4, TEMPERATURE_LIMIT, -3);
        decades(EXTENSION_FB, 0x78, 8, MAXIMUM_POWER_CUMULATION, -3);
    }

    private static final Entry UNDEFINED = new Entry(UNKNOWN, 0, 1);

    private ValueInformationTable() {
    }

    static Entry primary(int code) {
        return get(PRIMARY, code);
    }

    static Entry extensionFd(int code) {
        return get(EXTENSION_FD, code);
    }

    static Entry extensionFb(int code) {
        return get(EXTENSION_FB, code);
    }

    private static Entry get(Entry[] table, int code) {
        return table[code] == null ? UNDEFINED : table[code];
    }

    private static void decades(Entry[] table, int start, int count, MBusQuantity quantity, int firstExponent) {
        decades(table, start, count, quantity, firstExponent, 1);
    }

    private static void decades(Entry[] table, int start, int count, MBusQuantity quantity, int firstExponent, int factor) {
        for (int i = 0; i < count; i++) {
            table[start + i] = new Entry(quantity, firstExponent + i, factor);
        }
    }

    private static void durations(Entry[] table, int start, MBusQuantity quantity) {
        for (int i = 0; i < SECOND_TO_DAY.length; i++) {
            table[start + i] = new Entry(quantity, 0, SECOND_TO_DAY[i]);
        }
    }

    private static void hoursToYears(int start, MBusQuantity seconds, MBusQuantity months, MBusQuantity years) {
        EXTENSION_FD[start] = new Entry(seconds, 0, HOUR);
        EXTENSION_FD[start + 1] = new Entry(seconds, 0, DAY);
        singles(EXTENSION_FD, start + 2, months, years);
    }

    private static void single(Entry[] table, int code, MBusQuantity quantity) {
        table[code] = new Entry(quantity, 0, 1);
    }

    private static void singles(Entry[] table, int start, MBusQuantity... quantities) {
        for (int i = 0; i < quantities.length; i++) {
            single(table, start + i, quantities[i]);
        }
    }

    /**
     * Quantity and its scale: factor * 10^exponent. The factor is not one for units of time.
     */
    static final class Entry {
        final MBusQuantity quantity;
        final int factor;
        final int exponent;

        private Entry(MBusQuantity quantity, int exponent, int factor) {
            this.quantity = quantity;
            this.factor = factor;
            this.exponent = exponent;
        }
    }

}
