// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.mbus;

/**
 * Published messages together with their keys.
 */
public final class TestFrames {

    /**
     * Kamstrup MULTICAL 21, mode C1, frame format B, extended link layer with AES-128-CTR. Published by the owner of the
     * meter at https://stackoverflow.com/questions/29392226/wm-bus-extended-layer-decoding
     * The published frame ends with CE8C, which is not the CRC of the frame (probably status bytes that the receiver
     * puts there). It has been replaced with the calculated CRC, all other bytes are the original ones.
     */
    public static final String MULTICAL_21 = "23442D2C454571631B168D206A31FB7C2039A379604B90BDFCBE8DD8CB18CE77DC414D9C";
    public static final String MULTICAL_21_KEY = "B97A6D4EC274A46D870E3127D9A0AF63";
    /** Format of the compact frame above */
    public static final String MULTICAL_21_FORMAT = "02FF2004164416";

    // Open Metering System Specification, Volume 2, Annex N (message examples), release E

    public static final String OMS_MASTER_KEY = "000102030405060708090A0B0C0D0E0F";

    /** N.2.1: gas meter, frame format A, security profile A (mode 5) */
    public static final String OMS_PROFILE_A = "2E4493157856341233033363" + "7A2A0020255923C95AAA26D1B2E7493BC2AD"
        + "013EC4A6F6D3529B520EDFF0EA6DEFC955B2" + "9D6D69EBF3EC8A";
    public static final String OMS_PROFILE_A_KEY = "0102030405060708090A0B0C0D0E0F11";

    /** N.2.3: gas meter, frame format A, security profile B (mode 7 and CMAC) */
    public static final String OMS_PROFILE_B = "434493157856341233037AC9" + "8C2075900F002C25B30A000021924D4FBA37"
        + "2FB66E017A75002007109058475F4BC9D128" + "1DF878B80A1B0F98B629024AAC7279429398" + "BFC549233C0140829B93BAA1";

    /** N.2.5: the same meter on the wired bus, security profile B */
    public static final String OMS_PROFILE_B_WIRED = "683131680803900F002C25B30A0000A08518CCB022C5FD72785634129315330375"
        + "00100710D371C801D409B0D928D5659759C2EC935B16";

    /** N.2.6: gas meter, frame format A, security profile D (mode 10) */
    public static final String OMS_PROFILE_D = "30449315785634123303B56B" + "8C20757A7500112A1001B30A0000C882C518"
        + "038E223BBC1091CEB8C0A1009D388A5A5E96" + "F7883A5B5A7FD684D8";

    /** N.3: water meter, frame format A, security profile B, message split into three fragments */
    public static final String[] OMS_PROFILE_B_FRAGMENTS = {
        "3908496A7856341201071464" + "8E80113A63665544330A3190090178" + "65D438"
            + "B30A000056007A0500500710" + "30539A7C63AB" + "DB1CBCA6D43CB02D762A1E1626FEEF0E8E95",
        "3908496A7856341201071464" + "8E80123A63665544330A3190020240C4E9B3"
            + "90278E41A48BAD1438BDE38D4D116630215F" + "5DEFF6392B6BE31A9FC812757BE805B4B186",
        "3B08496A7856341201076342" + "8E80133A63665544330A31900A0304BE41AF"
            + "47ED4C9CC11A7806CC3E0457C725B4B2CD8C" + "9BE7FEF078777187CCEF8E2AF51CC7299583" + "EF7AC7F2"
    };

    private TestFrames() {
    }

    public static byte[] hex(String value) {
        String digits = value.replace(" ", "");
        byte[] result = new byte[digits.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(digits.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }

    /**
     * @param content control field, address and user data of a long frame
     */
    public static String longFrame(String content) {
        int checksum = 0;
        byte[] bytes = hex(content);
        for (byte value : bytes) {
            checksum += value;
        }
        return String.format("68%02X%02X68%s%02X16", bytes.length, bytes.length, content.replace(" ", ""), checksum & 0xFF);
    }

}
