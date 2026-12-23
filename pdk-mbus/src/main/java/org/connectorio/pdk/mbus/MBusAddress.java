// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus;

import org.connectorio.pdk.mbus.protocol.MBusDeviceType;
import org.connectorio.pdk.mbus.protocol.MBusLinkAddress;
import org.connectorio.pdk.mbus.protocol.MBusMeterAddress;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Identity of a meter: identification number, manufacturer, version and device type. It is packed into a single number,
 * see {@link #toLong()}, which can be used as a key of a map.
 *
 * <p>Addresses found in received telegrams are reused, take the number or a {@link #copy()} to keep them.</p>
 */
public final class MBusAddress {

    private static final Pattern PATTERN = Pattern.compile("([0-9A-Fa-f]{8})(?:\\.([A-Za-z]{3})(?:\\.([0-9A-Fa-f]{2})(?:\\.([0-9A-Fa-f]{2}))?)?)?");
    private static final int ANY_MANUFACTURER = 0xFFFF;
    private static final int ANY = 0xFF;

    private long value;

    public MBusAddress() {
    }

    public MBusAddress(long value) {
        this.value = value;
    }

    /**
     * @param identificationNumber BCD, for example 0x12345678
     */
    public MBusAddress(long identificationNumber, String manufacturer, int version, int deviceType) {
        set(identificationNumber, encodeManufacturer(manufacturer), version, deviceType);
    }

    /**
     * Omitted parts match everything, as well as digits of the identification number given as F.
     *
     * @param address "identification number[.manufacturer[.version[.type]]]", for example 12345678.KAM.1B.16
     */
    public static MBusAddress parse(String address) {
        Matcher matcher = PATTERN.matcher(address);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid address " + address);
        }
        return new MBusAddress().set(Long.parseLong(matcher.group(1), 16),
            matcher.group(2) == null ? ANY_MANUFACTURER : encodeManufacturer(matcher.group(2)),
            matcher.group(3) == null ? ANY : Integer.parseInt(matcher.group(3), 16),
            matcher.group(4) == null ? ANY : Integer.parseInt(matcher.group(4), 16));
    }

    /**
     * Compares with the address of a meter, this one may contain wildcards.
     */
    public boolean matches(MBusAddress other) {
        for (int shift = 0; shift < 32; shift += 4) {
            long digit = getIdentificationNumber() >> shift & 0x0F;
            if (digit != 0x0F && digit != (other.getIdentificationNumber() >> shift & 0x0F)) {
                return false;
            }
        }
        return (getManufacturerCode() == ANY_MANUFACTURER || getManufacturerCode() == other.getManufacturerCode())
            && (getVersion() == ANY || getVersion() == other.getVersion())
            && (getDeviceTypeCode() == ANY || getDeviceTypeCode() == other.getDeviceTypeCode());
    }

    public MBusAddress set(long identificationNumber, int manufacturer, int version, int deviceType) {
        value = (long) manufacturer << 48 | (identificationNumber & 0xFFFFFFFFL) << 16 | (version & 0xFF) << 8 | deviceType & 0xFF;
        return this;
    }

    public MBusAddress set(long value) {
        this.value = value;
        return this;
    }

    public MBusAddress set(MBusLinkAddress address) {
        return set(address.getIdentificationNumber(), address.getManufacturer(), address.getVersion(), address.getDeviceType());
    }

    public MBusAddress set(MBusMeterAddress address) {
        return set(address.getIdentificationNumber(), address.getManufacturer(), address.getVersion(), address.getDeviceType());
    }

    public MBusAddress copy() {
        return new MBusAddress(value);
    }

    /**
     * @return manufacturer (16 bits), identification number (32 bits), version (8 bits) and device type (8 bits).
     */
    public long toLong() {
        return value;
    }

    /**
     * @return BCD number, 0x12345678 stands for 12345678
     */
    public long getIdentificationNumber() {
        return value >> 16 & 0xFFFFFFFFL;
    }

    public int getManufacturerCode() {
        return (int) (value >>> 48);
    }

    /**
     * @return the three letter code, for example KAM
     */
    public String getManufacturer() {
        int code = getManufacturerCode();
        return "" + (char) ((code >> 10 & 0x1F) + 64) + (char) ((code >> 5 & 0x1F) + 64) + (char) ((code & 0x1F) + 64);
    }

    public int getVersion() {
        return (int) (value >> 8) & 0xFF;
    }

    public int getDeviceTypeCode() {
        return (int) value & 0xFF;
    }

    public MBusDeviceType getDeviceType() {
        MBusDeviceType type = MBusDeviceType.of(getDeviceTypeCode());
        return type == null ? MBusDeviceType.UNKNOWN : type;
    }

    /**
     * Writes manufacturer, identification number, version and type as transmitted by the wireless link layer. This is
     * the beginning of all initialization vectors.
     */
    public void copyLinkLayerBytes(byte[] target, int offset) {
        long id = getIdentificationNumber();
        int manufacturer = getManufacturerCode();
        target[offset] = (byte) manufacturer;
        target[offset + 1] = (byte) (manufacturer >> 8);
        for (int i = 0; i < 4; i++) {
            target[offset + 2 + i] = (byte) (id >> 8 * i);
        }
        target[offset + 6] = (byte) getVersion();
        target[offset + 7] = (byte) getDeviceTypeCode();
    }

    public static int encodeManufacturer(String manufacturer) {
        if (manufacturer.length() != 3) {
            throw new IllegalArgumentException("Manufacturer code consists of three letters: " + manufacturer);
        }
        String upperCase = manufacturer.toUpperCase(Locale.ROOT);
        return (upperCase.charAt(0) - 64 & 0x1F) << 10 | (upperCase.charAt(1) - 64 & 0x1F) << 5 | upperCase.charAt(2) - 64 & 0x1F;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MBusAddress && ((MBusAddress) o).value == value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    /**
     * @return identification number, manufacturer, version and type, for example 12345678.KAM.1B.16
     */
    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%08X.%s.%02X.%02X", getIdentificationNumber(), getManufacturer(), getVersion(), getDeviceTypeCode());
    }

}
