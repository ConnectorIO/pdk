// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus.decoder;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.ReusableList;
import org.connectorio.pdk.mbus.MBusAddress;
import org.connectorio.pdk.mbus.protocol.MBusControlInformation;

import java.util.Locale;

/**
 * Decrypted and decoded message of a meter. Instances are filled in by the {@link MBusTelegramDecoder} again and again.
 */
public final class MBusTelegram {

    final MBusAddress address = new MBusAddress();
    boolean addressPresent;
    int controlInformation;
    int accessNumber;
    int status;
    boolean authenticated;
    boolean moreRecordsFollow;
    final ReusableList<MBusRecord> records = new ReusableList<>(MBusRecord::new);
    final ByteSlice data = new ByteSlice();
    private final ByteSlice trailer = new ByteSlice();

    void reset() {
        addressPresent = false;
        controlInformation = 0;
        accessNumber = -1;
        status = -1;
        authenticated = false;
        moreRecordsFollow = false;
        records.clear();
        data.clear();
        trailer.clear();
    }

    /**
     * @return independent copy, which stays valid after the next telegram.
     */
    public MBusTelegram copy() {
        MBusTelegram copy = new MBusTelegram();
        copy.address.set(address.toLong());
        copy.addressPresent = addressPresent;
        copy.controlInformation = controlInformation;
        copy.accessNumber = accessNumber;
        copy.status = status;
        copy.authenticated = authenticated;
        copy.moreRecordsFollow = moreRecordsFollow;
        for (int i = 0; i < records.size(); i++) {
            copy.records.add().copyFrom(records.get(i));
        }
        copy.data.copyFrom(data);
        copy.trailer.copyFrom(trailer);
        return copy;
    }

    /**
     * @return identity of the meter, null for wired devices answering without the long header.
     */
    public MBusAddress getAddress() {
        return addressPresent ? address : null;
    }

    /**
     * @return CI field of the application layer
     */
    public int getControlInformation() {
        return controlInformation;
    }

    /**
     * @return true for application errors reported by the device
     */
    public boolean isApplicationError() {
        return controlInformation == MBusControlInformation.APPLICATION_ERROR.getValue()
            || controlInformation == MBusControlInformation.APPLICATION_ERROR_SHORT.getValue()
            || controlInformation == MBusControlInformation.APPLICATION_ERROR_LONG.getValue();
    }

    /**
     * @return -1 if the message has no header
     */
    public int getAccessNumber() {
        return accessNumber;
    }

    /**
     * @return -1 if the message has no header
     */
    public int getStatus() {
        return status;
    }

    /**
     * @return true if the message was protected by an authentication code, and it was correct
     */
    public boolean isAuthenticated() {
        return authenticated;
    }

    /**
     * @return true if there is another telegram to be fetched from a wired device
     */
    public boolean isMoreRecordsFollow() {
        return moreRecordsFollow;
    }

    public ReusableList<MBusRecord> getRecords() {
        return records;
    }

    /**
     * @return current value of the quantity, null if it is not a part of the telegram.
     */
    public MBusRecord find(MBusQuantity quantity) {
        for (int i = 0; i < records.size(); i++) {
            MBusRecord record = records.get(i);
            if (record.getQuantity() == quantity && record.isCurrentValue()) {
                return record;
            }
        }
        return null;
    }

    /**
     * @return decrypted application data. It is all there is if the CI field does not stand for data records.
     */
    public ByteSlice getData() {
        return data;
    }

    /**
     * @return bytes added by a wireless receiver behind the frame, for example the signal strength.
     */
    public ByteSlice getTrailer() {
        return trailer;
    }

    @Override
    public String toString() {
        return "MBusTelegram{address=" + getAddress() + ", controlInformation="
            + String.format(Locale.ROOT, "%02X", controlInformation) + ", records=" + records + '}';
    }

}
