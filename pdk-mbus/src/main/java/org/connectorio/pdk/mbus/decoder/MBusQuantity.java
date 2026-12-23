// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

/**
 * Physical quantities and other information defined by the value information field, each of them with the unit in which
 * values are reported. Prefixes (kWh, MWh, ...) and multiples (minutes, hours, m³/min, ...) are converted by the
 * decoder.
 */
public enum MBusQuantity {
    ENERGY("Wh"),
    ENERGY_JOULE("J"),
    ENERGY_CALORIE("cal"),
    REACTIVE_ENERGY("varh"),
    APPARENT_ENERGY("VAh"),
    VOLUME("m³"),
    VOLUME_CUBIC_FEET("ft³"),
    VOLUME_GALLON("gal"),
    MASS("kg"),
    ON_TIME("s"),
    OPERATING_TIME("s"),
    POWER("W"),
    POWER_JOULE_PER_HOUR("J/h"),
    REACTIVE_POWER("var"),
    APPARENT_POWER("VA"),
    MAXIMUM_POWER_CUMULATION("W"),
    VOLUME_FLOW("m³/h"),
    VOLUME_FLOW_GALLON_PER_MINUTE("gal/min"),
    VOLUME_FLOW_GALLON_PER_HOUR("gal/h"),
    MASS_FLOW("kg/h"),
    FLOW_TEMPERATURE("°C"),
    RETURN_TEMPERATURE("°C"),
    TEMPERATURE_DIFFERENCE("K"),
    EXTERNAL_TEMPERATURE("°C"),
    TEMPERATURE_LIMIT("°C"),
    FLOW_TEMPERATURE_FAHRENHEIT("°F"),
    RETURN_TEMPERATURE_FAHRENHEIT("°F"),
    TEMPERATURE_DIFFERENCE_FAHRENHEIT("°F"),
    EXTERNAL_TEMPERATURE_FAHRENHEIT("°F"),
    TEMPERATURE_LIMIT_FAHRENHEIT("°F"),
    PRESSURE("bar"),
    RELATIVE_HUMIDITY("%"),
    DATE(""),
    DATE_TIME(""),
    HEAT_COST_ALLOCATION(""),
    AVERAGING_DURATION("s"),
    ACTUALITY_DURATION("s"),
    FABRICATION_NUMBER(""),
    ENHANCED_IDENTIFICATION(""),
    BUS_ADDRESS(""),
    PHASE_VOLTAGE_ANGLE("°"),
    PHASE_CURRENT_ANGLE("°"),
    FREQUENCY("Hz"),
    CREDIT(""),
    DEBIT(""),
    ACCESS_NUMBER(""),
    MEDIUM(""),
    MANUFACTURER(""),
    PARAMETER_SET_IDENTIFICATION(""),
    MODEL_VERSION(""),
    HARDWARE_VERSION(""),
    FIRMWARE_VERSION(""),
    SOFTWARE_VERSION(""),
    CUSTOMER_LOCATION(""),
    CUSTOMER(""),
    ACCESS_CODE(""),
    PASSWORD(""),
    ERROR_FLAGS("", true),
    ERROR_MASK("", true),
    SECURITY_KEY(""),
    DIGITAL_OUTPUT("", true),
    DIGITAL_INPUT("", true),
    BAUD_RATE("Bd"),
    RESPONSE_DELAY("bit times"),
    RETRY(""),
    REMOTE_CONTROL("", true),
    FIRST_STORAGE_NUMBER(""),
    LAST_STORAGE_NUMBER(""),
    STORAGE_BLOCK_SIZE(""),
    STORAGE_INTERVAL("s"),
    STORAGE_INTERVAL_MONTHS("months"),
    STORAGE_INTERVAL_YEARS("years"),
    DURATION_SINCE_READOUT("s"),
    TARIFF_START(""),
    TARIFF_DURATION("s"),
    TARIFF_PERIOD("s"),
    TARIFF_PERIOD_MONTHS("months"),
    TARIFF_PERIOD_YEARS("years"),
    DIMENSIONLESS(""),
    CONTAINER(""),
    TRANSMISSION_PERIOD("s"),
    VOLTAGE("V"),
    CURRENT("A"),
    RESET_COUNTER(""),
    CUMULATION_COUNTER(""),
    CONTROL_SIGNAL(""),
    DAY_OF_WEEK(""),
    WEEK_NUMBER(""),
    DAY_CHANGE(""),
    PARAMETER_ACTIVATION(""),
    SUPPLIER_INFORMATION(""),
    DURATION_SINCE_CUMULATION("s"),
    DURATION_SINCE_CUMULATION_MONTHS("months"),
    DURATION_SINCE_CUMULATION_YEARS("years"),
    BATTERY_OPERATING_TIME("s"),
    BATTERY_OPERATING_TIME_MONTHS("months"),
    BATTERY_OPERATING_TIME_YEARS("years"),
    BATTERY_CHANGE(""),
    SIGNAL_LEVEL("dBm"),
    DAYLIGHT_SAVING(""),
    LISTENING_WINDOW(""),
    REMAINING_BATTERY_LIFE("s"),
    STOP_COUNT(""),
    PLAIN_TEXT(""),
    MANUFACTURER_SPECIFIC("", true),
    UNKNOWN("", true);

    private final String unit;
    private final boolean unsigned;

    MBusQuantity(String unit) {
        this(unit, false);
    }

    MBusQuantity(String unit, boolean unsigned) {
        this.unit = unit;
        this.unsigned = unsigned;
    }

    public String getUnit() {
        return unit;
    }

    /**
     * @return true for bit fields and other content which is not a signed number
     */
    boolean isUnsigned() {
        return unsigned;
    }
}
