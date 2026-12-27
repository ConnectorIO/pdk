// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteOrder;
import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.NumberType;
import org.connectorio.pdk.buffer.ParseException;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.connectorio.pdk.buffer.ReusableList;
import org.connectorio.pdk.mbus.protocol.*;

/**
 * Decodes variable data records. An instance must not be shared between threads.
 */
final class MBusRecordDecoder {

    private static final int MAXIMUM_EXTENSIONS = 10;

    // Codes of VIFE following the actual VIF
    private static final int RECORD_ERROR_FIRST = 0x01;
    private static final int RECORD_ERROR_LAST = 0x1C;
    private static final int NO_ERROR = 0x00;
    private static final int STANDARD_CONFORM = 0x1D;
    private static final int CORRECTION_FACTOR = 0x70;
    private static final int CORRECTION_OFFSET = 0x78;
    private static final int CORRECTION_THOUSAND = 0x7D;
    private static final int MANUFACTURER_EXTENSION = 0x7F;

    private static final int[] SECONDS = {1, 60, 3600, 86400};
    private static final int[] DAYS = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};

    private final ReadBuffer buffer = new ReadBuffer();
    private final MBusVariableData variableData = new MBusVariableData();
    private final MBusDate date = new MBusDate();
    private final MBusTime time = new MBusTime();
    private final MBusDateTime dateTime = new MBusDateTime();
    private final MBusDateTimeSeconds dateTimeSeconds = new MBusDateTimeSeconds();

    // Scale of the current record: raw * factor * 10^exponent + offset * 10^offsetExponent
    private int factor;
    private int exponent;
    private long offset;
    private int offsetExponent;
    private boolean timePoint;

    // Result of the last calculation
    private long sum;
    private int sumExponent;

    /**
     * @return true if more records follow in the next telegram
     */
    boolean decode(ByteSlice data, ReusableList<MBusRecord> target, CompactFrameFormats formats) throws ParseException {
        variableData.parse(buffer.wrap(data), data.length());
        ReusableList<MBusDataRecord> records = variableData.getRecords();
        formats.begin();
        boolean describable = true;
        // Records follow each other without gaps, so the header starts where the previous record ended
        int start = data.offset();
        boolean moreRecordsFollow = false;
        for (int i = 0; i < records.size(); i++) {
            MBusDataRecord record = records.get(i);
            ByteSlice content;
            int headerEnd;
            switch (record.getCase()) {
                case SPECIAL:
                    content = record.getSpecial().getData();
                    headerEnd = content.offset();
                    if (content.length() > 0) {
                        MBusRecord result = next(target, data, start, headerEnd, content);
                        result.quantity = MBusQuantity.MANUFACTURER_SPECIFIC;
                        result.type = MBusValueType.BYTES;
                        describable = false;
                    }
                    moreRecordsFollow = !record.isExtension() && record.getStorageNumberLsb() == 0 && record.getFunctionField() == MBusFunction.MAXIMUM;
                    break;
                case VARIABLE:
                    content = record.getVariable().getData();
                    headerEnd = content.offset() - 1;
                    decode(record, next(target, data, start, headerEnd, content), record.getVariable().getDife(), record.getVariable().getVib(), record.getVariable().getLvar().getValue());
                    formats.add(data.array(), start, headerEnd - start);
                    moreRecordsFollow = false;
                    break;
                default:
                    content = record.getFixed().getData();
                    headerEnd = content.offset();
                    decode(record, next(target, data, start, headerEnd, content), record.getFixed().getDife(), record.getFixed().getVib(), -1);
                    formats.add(data.array(), start, headerEnd - start);
                    moreRecordsFollow = false;
                    break;
            }
            start = content.offset() + content.length();
        }
        if (describable) {
            formats.commit();
        }
        return moreRecordsFollow;
    }

    private static MBusRecord next(ReusableList<MBusRecord> target, ByteSlice data, int start, int headerEnd, ByteSlice content) {
        MBusRecord result = target.add();
        result.reset();
        result.header.set(data.array(), start, headerEnd - start);
        result.data.set(content);
        return result;
    }

    private void decode(MBusDataRecord record, MBusRecord result, MBusDataInformationExtension dife, MBusValueInformation vib, int lvar) throws ParseException {
        result.function = record.getFunctionField();
        result.storageNumber = record.getStorageNumberLsb();
        for (int i = 0; dife != null; i++, dife = dife.getNext()) {
            if (i == MAXIMUM_EXTENSIONS) {
                throw ParseException.Reason.NESTED_TOO_DEEP.exception();
            }
            result.storageNumber |= (long) dife.getStorageNumber() << 1 + 4 * i;
            result.tariff |= dife.getTariff() << 2 * i;
            result.subUnit |= dife.getSubUnit() << i;
        }
        decodeValueInformation(vib, result);
        if (!result.faulty) {
            decodeValue(record.getCoding(), lvar, result);
        }
    }

    private void decodeValueInformation(MBusValueInformation vib, MBusRecord result) {
        MBusValueInformationExtension vife;
        MBusPlainTextUnit plainText = null;
        if (vib.getCase() == MBusValueInformation.Case.PLAIN_TEXT) {
            MBusValueInformationPlainText unit = vib.getPlainText();
            vife = unit.getVife();
            plainText = unit.hasLeadingText() ? unit.getLeadingText() : unit.getTrailingText();
        } else {
            vife = vib.getStandard().getVife();
        }
        ValueInformationTable.Entry entry;
        if (vib.getCode() == 0x7D && vife != null) {
            entry = ValueInformationTable.extensionFd(vife.getCode());
            vife = vife.getNext();
        } else if (vib.getCode() == 0x7B && vife != null) {
            entry = ValueInformationTable.extensionFb(vife.getCode());
            vife = vife.getNext();
        } else {
            entry = ValueInformationTable.primary(vib.getCode());
        }
        result.quantity = entry.quantity;
        result.unit = entry.quantity.getUnit();
        factor = entry.factor;
        exponent = entry.exponent;
        offset = 0;
        offsetExponent = 0;
        timePoint = false;
        if (plainText != null) {
            result.unit = null;
            result.unitText.set(plainText.getText());
        }

        // All VIFE after 0x7F, as well as the ones of a manufacturer specific VIF, do not follow the standard
        boolean manufacturerSpecific = result.quantity == MBusQuantity.MANUFACTURER_SPECIFIC;
        for (; vife != null; vife = vife.getNext()) {
            int code = vife.getCode();
            if (manufacturerSpecific) {
                addQualifier(result, code);
            } else if (code == MANUFACTURER_EXTENSION) {
                manufacturerSpecific = true;
                addQualifier(result, code);
            } else if (code >= RECORD_ERROR_FIRST && code <= RECORD_ERROR_LAST) {
                result.faulty = true;
                addQualifier(result, code);
            } else if (code >= CORRECTION_FACTOR && code < CORRECTION_OFFSET) {
                exponent += code - CORRECTION_FACTOR - 6;
            } else if (code >= CORRECTION_OFFSET && code < CORRECTION_OFFSET + 4) {
                // The offset is given in the unit of the VIF
                if (add(offset, offsetExponent, entry.factor, entry.exponent + code - CORRECTION_OFFSET - 3)) {
                    offset = sum;
                    offsetExponent = sumExponent;
                }
            } else if (code == CORRECTION_THOUSAND) {
                exponent += 3;
            } else if (code != NO_ERROR && code != STANDARD_CONFORM) {
                addQualifier(result, code);
                if (isTimePoint(code)) {
                    timePoint = true;
                    result.unit = "";
                } else if ((code & 0x77) == 0x41 || code >= 0x50 && code <= 0x67) {
                    applyLimitQualifier(result, code);
                }
            }
        }
        while (exponent < 0 && factor % 10 == 0) {
            factor /= 10;
            exponent++;
        }
    }

    private static void addQualifier(MBusRecord result, int code) {
        // The parser limits the number of extensions to less than that
        if (result.qualifierCount < MBusRecord.MAXIMUM_QUALIFIERS) {
            result.qualifiers[result.qualifierCount++] = code;
        }
    }

    /**
     * The value is not the quantity itself, but the date of an event related to it.
     */
    private static boolean isTimePoint(int code) {
        return code == 0x39                       // start of
            || (code & 0x72) == 0x42              // begin or end of a limit violation
            || (code & 0x7A) == 0x6A;             // begin or end of
    }

    /**
     * The value is not the quantity itself, but the number (0x41, 0x49) or the duration of limit violations.
     */
    private void applyLimitQualifier(MBusRecord result, int code) {
        offset = 0;
        offsetExponent = 0;
        exponent = 0;
        if ((code & 0x77) == 0x41) {
            result.unit = "";
            factor = 1;
        } else {
            result.unit = "s";
            factor = SECONDS[code & 0x03];
        }
    }

    private void decodeValue(MBusDataCoding coding, int lvar, MBusRecord result) throws ParseException {
        ByteSlice data = result.data;
        switch (coding) {
            case NO_DATA:
            case READOUT_SELECTION:
                break;
            case REAL32: {
                float value = Float.intBitsToFloat((int) read(NumberType.UNSIGNED, data));
                if (!Float.isNaN(value) && !Float.isInfinite(value)) {
                    setFloat(result, value);
                    result.sent = value;
                    result.sentFactor = factor;
                    result.exponent = exponent;
                    result.sentOffset = offset;
                    result.sentOffsetExponent = offsetExponent;
                }
                break;
            }
            case BCD_2_DIGIT:
            case BCD_4_DIGIT:
            case BCD_6_DIGIT:
            case BCD_8_DIGIT:
            case BCD_12_DIGIT:
                setDigits(result, read(NumberType.SIGNED_BCD, data));
                break;
            case VARIABLE_LENGTH:
                decodeVariable(lvar, result);
                break;
            default:
                if (isTimePoint(result.quantity, data.length())) {
                    decodeTimePoint(result);
                } else if (result.quantity.isUnsigned()) {
                    long value = read(NumberType.UNSIGNED, data);
                    result.unsigned = value < 0;
                    setNumber(result, value);
                } else {
                    setNumber(result, read(NumberType.SIGNED, data));
                }
                break;
        }
    }

    private void decodeVariable(int lvar, MBusRecord result) {
        ByteSlice data = result.data;
        if (lvar <= 0xBF) {
            result.type = MBusValueType.TEXT;
        } else if (lvar <= 0xC9) {
            setDigits(result, read(NumberType.BCD, data));
        } else if (lvar <= 0xD9) {
            long value = read(NumberType.BCD, data);
            setDigits(result, value == NumberType.INVALID ? value : -value);
        } else if (data.length() > 0 && data.length() <= NumberType.SIGNED.getMaximumLength()) {
            setNumber(result, read(NumberType.SIGNED, data));
        } else {
            result.type = MBusValueType.BYTES;
        }
    }

    private static long read(NumberType type, ByteSlice data) {
        return type.read(data.array(), data.offset(), data.length(), ByteOrder.LITTLE_ENDIAN);
    }

    /**
     * Meters use values which are not digits to signal an error, there is no value then.
     */
    private void setDigits(MBusRecord result, long value) {
        if (value != NumberType.INVALID) {
            setNumber(result, value);
        }
    }

    private void setNumber(MBusRecord result, long raw) {
        if (result.unsigned) {
            if (factor == 1 && offset == 0) {
                result.type = MBusValueType.NUMBER;
                result.mantissa = raw;
                result.exponent = exponent;
            } else {
                result.unsigned = false;
                setFloat(result, (raw >>> 1) * 2.0 + (raw & 1));
            }
            return;
        }
        long scaled = raw * factor;
        if (!isProduct(raw, factor, scaled) || offset != 0 && !add(scaled, exponent, offset, offsetExponent)) {
            setFloat(result, raw);
            return;
        }
        result.type = MBusValueType.NUMBER;
        result.mantissa = offset == 0 ? scaled : sum;
        result.exponent = offset == 0 ? exponent : sumExponent;
    }

    private void setFloat(MBusRecord result, double raw) {
        result.type = MBusValueType.FLOAT;
        result.floatingPoint = MBusRecord.scale(raw * factor, exponent) + (offset == 0 ? 0 : MBusRecord.scale(offset, offsetExponent));
    }

    /**
     * Adds two decimal numbers.
     *
     * @return false if the result does not fit into 64 bits
     */
    private boolean add(long a, int exponentA, long b, int exponentB) {
        while (exponentA > exponentB) {
            long shifted = a * 10;
            if (!isProduct(a, 10, shifted)) {
                return false;
            }
            a = shifted;
            exponentA--;
        }
        while (exponentB > exponentA) {
            long shifted = b * 10;
            if (!isProduct(b, 10, shifted)) {
                return false;
            }
            b = shifted;
            exponentB--;
        }
        sum = a + b;
        sumExponent = exponentA;
        return ((a ^ sum) & (b ^ sum)) >= 0;
    }

    private static boolean isProduct(long a, long b, long product) {
        return Math.multiplyHigh(a, b) == product >> 63;
    }

    private boolean isTimePoint(MBusQuantity quantity, int length) {
        if (length < 2 || length > 6 || length == 5) {
            return false;
        }
        switch (quantity) {
            case DATE:
            case DATE_TIME:
            case BATTERY_CHANGE:
            case TARIFF_START:
                return true;
            case DAYLIGHT_SAVING:
                return length != 6 || timePoint;
            default:
                return timePoint;
        }
    }

    /**
     * Unset clocks report month or day zero, "every day" is coded with all bits set. There is no value in these cases.
     */
    private void decodeTimePoint(MBusRecord result) throws ParseException {
        buffer.wrap(result.data);
        switch (result.data.length()) {
            case 2:
                date.parse(buffer);
                setDate(result, date, 0, MBusValueType.DATE);
                break;
            case 3:
                time.parse(buffer);
                setTime(result, time.getHour(), time.getMinute(), time.getSecond(), MBusValueType.TIME);
                break;
            case 4:
                dateTime.parse(buffer);
                if (!dateTime.isInvalid() && setTime(result, dateTime.getHour(), dateTime.getMinute(), 0, MBusValueType.NONE)) {
                    setDate(result, dateTime.getDateValue(), dateTime.getHundredYear(), MBusValueType.DATE_TIME);
                }
                break;
            default:
                dateTimeSeconds.parse(buffer);
                if (!dateTimeSeconds.isInvalid()
                    && setTime(result, dateTimeSeconds.getHour(), dateTimeSeconds.getMinute(), dateTimeSeconds.getSecond(), MBusValueType.NONE)) {
                    setDate(result, dateTimeSeconds.getDateValue(), 0, MBusValueType.DATE_TIME);
                }
                break;
        }
    }

    private static boolean setTime(MBusRecord result, int hour, int minute, int second, MBusValueType type) {
        if (hour > 23 || minute > 59 || second > 59) {
            return false;
        }
        result.hour = hour;
        result.minute = minute;
        result.second = second;
        result.type = type;
        return true;
    }

    private static void setDate(MBusRecord result, MBusDate date, int hundredYear, MBusValueType type) {
        int year = date.getYear();
        if (hundredYear > 0) {
            year += 1900 + 100 * hundredYear;
        } else {
            // Without the century values up to 80 belong to this one
            year += year <= 80 ? 2000 : 1900;
        }
        int month = date.getMonth();
        int day = date.getDay();
        if (month < 1 || month > 12 || day < 1) {
            return;
        }
        boolean leapDay = month == 2 && year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
        if (day > DAYS[month - 1] + (leapDay ? 1 : 0)) {
            return;
        }
        result.year = year;
        result.month = month;
        result.day = day;
        result.type = type;
    }

}
