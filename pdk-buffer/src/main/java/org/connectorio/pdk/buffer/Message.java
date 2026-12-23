// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

/**
 * A structure defined by a protocol. Generated types are mutable and are meant to be reused: parsing overwrites the
 * content, byte arrays refer to the parsed data. Use {@code copy()} of the type to keep it.
 */
public interface Message {

    int lengthInBits();

    default int lengthInBytes() {
        return (lengthInBits() + 7) / 8;
    }

    /**
     * @throws IndexOutOfBoundsException if there is not enough space in the buffer
     */
    void serialize(WriteBuffer buffer);

    default byte[] toByteArray() {
        WriteBuffer buffer = new WriteBuffer(lengthInBytes());
        serialize(buffer);
        return buffer.toByteArray();
    }

}
