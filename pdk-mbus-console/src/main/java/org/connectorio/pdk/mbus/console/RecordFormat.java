// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.console;

import org.connectorio.pdk.mbus.decoder.MBusRecord;

import java.math.BigDecimal;
import java.nio.charset.Charset;

/**
 * Text shown for a record.
 */
public final class RecordFormat {

    private final boolean symbols;
    private final boolean codes;

    /**
     * @param charset the one of the terminal, some of them do not know all symbols of units.
     * @param codes also show the bytes the value was decoded from
     */
    public RecordFormat(Charset charset, boolean codes) {
        symbols = charset.canEncode() && charset.newEncoder().canEncode("\u00b0\u00b3");
        this.codes = codes;
    }

    public String format(MBusRecord record) {
        String text = record.toString();
        // Meters show these units, the ones of the library do not depend on the size of the meter
        if (record.isNumber() && record.getUnit().equals("J")) {
            text = scaled(record, -9, "GJ");
        } else if (record.isNumber() && record.getUnit().equals("Wh")) {
            text = scaled(record, -3, "kWh");
        }
        if (codes) {
            text += "   [" + record.getHeader().toHexString() + " " + record.getData().toHexString() + "]";
        }
        return symbols ? text : text.replace("\u00b3", "3").replace("\u00b0", "");
    }

    private static String scaled(MBusRecord record, int exponent, String unit) {
        BigDecimal value = record.toBigDecimal().scaleByPowerOfTen(exponent);
        return record.getName() + "=" + value.toPlainString() + " " + unit;
    }

}
