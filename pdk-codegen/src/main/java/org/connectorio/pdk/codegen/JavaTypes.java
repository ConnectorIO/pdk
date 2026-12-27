// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.apache.plc4x.plugins.codegenerator.types.references.ComplexTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.EnumTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.NonSimpleTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.SimpleTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.TypeReference;

/**
 * Representation of mspec types in Java.
 */
final class JavaTypes {

    private JavaTypes() {
    }

    static boolean isEnum(TypeReference type) {
        return type instanceof EnumTypeReference;
    }

    static boolean isComplex(TypeReference type) {
        return type instanceof ComplexTypeReference;
    }

    static boolean isBit(TypeReference type) {
        return type instanceof SimpleTypeReference && ((SimpleTypeReference) type).getBaseType() == SimpleTypeReference.SimpleBaseType.BIT;
    }

    static boolean isByte(TypeReference type) {
        return type instanceof SimpleTypeReference && ((SimpleTypeReference) type).getBaseType() == SimpleTypeReference.SimpleBaseType.BYTE;
    }

    static boolean isSigned(TypeReference type) {
        return type instanceof SimpleTypeReference && ((SimpleTypeReference) type).getBaseType() == SimpleTypeReference.SimpleBaseType.INT;
    }

    static int bits(TypeReference type) {
        if (type instanceof EnumTypeReference) {
            return ((EnumTypeReference) type).getEnumTypeDefinition().getType()
                .orElseThrow(() -> new GeneratorException("Enum without a type: " + type)).getSizeInBits();
        }
        return ((SimpleTypeReference) type).getSizeInBits();
    }

    static String name(TypeReference type) {
        if (type instanceof NonSimpleTypeReference) {
            return ((NonSimpleTypeReference) type).getName();
        }
        SimpleTypeReference simple = (SimpleTypeReference) type;
        int bits = simple.getSizeInBits();
        switch (simple.getBaseType()) {
            case BIT:
                return "boolean";
            case BYTE:
                return "int";
            case INT:
                return bits <= 32 ? "int" : checkSize(bits, type);
            case UINT:
                return bits <= 31 ? "int" : checkSize(bits, type);
            case FLOAT:
            case UFLOAT:
                if (bits == 32) {
                    return "float";
                } else if (bits == 64) {
                    return "double";
                }
                throw new GeneratorException("Unsupported floating point type with " + bits + " bits");
            default:
                throw new GeneratorException("Unsupported type " + simple.getBaseType());
        }
    }

    private static String checkSize(int bits, TypeReference type) {
        if (bits > 64) {
            throw new GeneratorException("Numbers are limited to 64 bits: " + type);
        }
        return "long";
    }

    /**
     * @return expression which reads a value of a simple type
     */
    static String read(TypeReference type) {
        SimpleTypeReference simple = (SimpleTypeReference) type;
        int bits = bits(type);
        String cast = "int".equals(name(type)) ? "(int) " : "";
        switch (simple.getBaseType()) {
            case BIT:
                return "buffer.readBit()";
            case INT:
                return cast + "buffer.readSigned(" + bits + ")";
            case FLOAT:
            case UFLOAT:
                return bits == 32 ? "buffer.readFloat()" : "buffer.readDouble()";
            default:
                return cast + "buffer.readUnsigned(" + bits + ")";
        }
    }

    /**
     * @return statement which writes a value of a simple type or an enum
     */
    static String write(TypeReference type, String value) {
        if (isEnum(type)) {
            return "buffer.writeUnsigned(" + bits(type) + ", " + value + ".getValue());";
        }
        switch (((SimpleTypeReference) type).getBaseType()) {
            case BIT:
                return "buffer.writeBit(" + value + ");";
            case INT:
                return "buffer.writeSigned(" + bits(type) + ", " + value + ");";
            case FLOAT:
            case UFLOAT:
                return bits(type) == 32 ? "buffer.writeFloat(" + value + ");" : "buffer.writeDouble(" + value + ");";
            default:
                return "buffer.writeUnsigned(" + bits(type) + ", " + value + ");";
        }
    }

}
