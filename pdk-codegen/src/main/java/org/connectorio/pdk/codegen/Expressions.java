// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.apache.plc4x.plugins.codegenerator.types.definitions.Argument;
import org.apache.plc4x.plugins.codegenerator.types.definitions.ComplexTypeDefinition;
import org.apache.plc4x.plugins.codegenerator.types.fields.ArrayField;
import org.apache.plc4x.plugins.codegenerator.types.fields.NamedField;
import org.apache.plc4x.plugins.codegenerator.types.fields.TypedField;
import org.apache.plc4x.plugins.codegenerator.types.references.ComplexTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.TypeReference;
import org.apache.plc4x.plugins.codegenerator.types.terms.*;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Translates mspec expressions used within a type into Java.
 */
final class Expressions {

    private final ComplexTypeDefinition type;
    private final ComplexTypeDefinition parent;
    private final String functions;

    Expressions(ComplexTypeDefinition type, String functions) {
        this.type = type;
        this.parent = type.getParentType().orElse(null);
        this.functions = functions;
    }

    String translate(Term term) {
        if (term instanceof TernaryTerm) {
            TernaryTerm ternary = (TernaryTerm) term;
            return nested(ternary.getA()) + " ? " + nested(ternary.getB()) + " : " + nested(ternary.getC());
        } else if (term instanceof BinaryTerm) {
            BinaryTerm binary = (BinaryTerm) term;
            if ("^".equals(binary.getOperation())) {
                throw new GeneratorException("Power is not supported: " + term.stringRepresentation());
            }
            return nested(binary.getA()) + " " + binary.getOperation() + " " + nested(binary.getB());
        } else if (term instanceof UnaryTerm) {
            UnaryTerm unary = (UnaryTerm) term;
            return "()".equals(unary.getOperation()) ? translate(unary.getA()) : unary.getOperation() + nested(unary.getA());
        } else if (term instanceof VariableLiteral) {
            return variable((VariableLiteral) term);
        } else if (term instanceof NullLiteral) {
            return "null";
        } else if (term instanceof BooleanLiteral) {
            return String.valueOf(((BooleanLiteral) term).getValue());
        } else if (term instanceof NumericLiteral) {
            return ((NumericLiteral) term).getNumber().toString();
        } else if (term instanceof HexadecimalLiteral) {
            return ((HexadecimalLiteral) term).getHexString();
        } else if (term instanceof StringLiteral) {
            return '"' + ((StringLiteral) term).getValue() + '"';
        }
        throw new GeneratorException("Unsupported expression " + term.stringRepresentation());
    }

    /**
     * Same as {@link #translate}, ready to be used as an operand.
     */
    String nested(Term term) {
        if (term instanceof UnaryTerm && "()".equals(((UnaryTerm) term).getOperation())) {
            return nested(((UnaryTerm) term).getA());
        }
        String expression = translate(term);
        return term instanceof BinaryTerm || term instanceof TernaryTerm ? "(" + expression + ")" : expression;
    }

    String cast(Term term, TypeReference target) {
        return "int".equals(JavaTypes.isComplex(target) || JavaTypes.isEnum(target) ? "" : JavaTypes.name(target))
            ? toInt(term) : translate(term);
    }

    String toInt(Term term) {
        return term instanceof NumericLiteral || term instanceof HexadecimalLiteral ? translate(term) : "(int) " + nested(term);
    }

    private String variable(VariableLiteral variable) {
        String name = variable.getName();
        if (variable.getIndex().isPresent()) {
            throw new GeneratorException("Access by index is not supported: " + variable.stringRepresentation());
        }
        if (variable.getArgs().isPresent()) {
            return call(name, variable.getArgs().get());
        }
        String expression;
        if ("readBuffer".equals(name)) {
            expression = "buffer";
        } else if ("lengthInBytes".equals(name) || "lengthInBits".equals(name)) {
            expression = (parent == null ? "" : "parent.") + name + "()";
        } else {
            expression = resolve(name);
        }
        if (variable.getChild().isEmpty()) {
            return expression;
        }
        return expression + child(typeOf(name), variable.getChild().get());
    }

    private TypeReference typeOf(String name) {
        Optional<NamedField> field = findField(type, name);
        if (field.isEmpty() && parent != null) {
            field = findField(parent, name);
        }
        return field.map(found -> ((TypedField) found).getType())
            .orElseThrow(() -> new GeneratorException(name + " has no properties"));
    }

    private static String child(TypeReference owner, VariableLiteral variable) {
        String name = variable.getName();
        if (variable.getArgs().isPresent() || variable.getIndex().isPresent()) {
            throw new GeneratorException("Unsupported expression " + variable.stringRepresentation());
        }
        if ("lengthInBytes".equals(name) || "lengthInBits".equals(name)) {
            return "." + name + "()";
        }
        if (JavaTypes.isEnum(owner)) {
            return ".get" + capitalize(name) + "()";
        }
        NamedField field = Optional.of(owner).filter(JavaTypes::isComplex)
            .flatMap(reference -> findField(((ComplexTypeReference) reference).getTypeDefinition(), name))
            .orElseThrow(() -> new GeneratorException("Unknown property " + name));
        String expression = "." + getter(field) + "()";
        return variable.getChild().isEmpty() ? expression : expression + child(((TypedField) field).getType(), variable.getChild().get());
    }

    private String call(String name, List<Term> arguments) {
        if ("STATIC_CALL".equals(name)) {
            return functions + "." + functionName(arguments) + "("
                + arguments.stream().skip(1).map(this::translate).collect(Collectors.joining(", ")) + ")";
        }
        if ("COUNT".equals(name) && arguments.size() == 1) {
            String field = ((VariableLiteral) arguments.get(0)).getName();
            boolean bytes = findField(type, field).filter(ArrayField.class::isInstance)
                .map(found -> JavaTypes.isByte(((ArrayField) found).getType().getElementTypeReference()))
                .orElseThrow(() -> new GeneratorException("COUNT needs an array, " + field + " is not one"));
            return resolve(field) + (bytes ? ".length()" : ".size()");
        }
        throw new GeneratorException("Unsupported function " + name);
    }

    static String functionName(List<Term> arguments) {
        return ((StringLiteral) arguments.get(0)).getValue();
    }

    private String resolve(String name) {
        Optional<NamedField> own = findField(type, name);
        if (own.isPresent()) {
            return getter(own.get()) + "()";
        }
        if (parent != null) {
            Optional<NamedField> inherited = findField(parent, name);
            if (inherited.isPresent()) {
                return "parent." + getter(inherited.get()) + "()";
            }
            if (hasArgument(parent, name)) {
                return "parent." + name;
            }
        } else if (hasArgument(type, name)) {
            return name;
        }
        throw new GeneratorException("Unknown field " + name + " used by " + type.getName());
    }

    private static boolean hasArgument(ComplexTypeDefinition type, String name) {
        return type.getParserArguments().orElse(List.of()).stream().map(Argument::getName).anyMatch(name::equals);
    }

    static Optional<NamedField> findField(ComplexTypeDefinition type, String name) {
        return type.getFields().stream().filter(NamedField.class::isInstance).map(NamedField.class::cast)
            .filter(field -> field.getName().equals(name)).findFirst();
    }

    static String getter(NamedField field) {
        boolean bit = !(field instanceof ArrayField) && field instanceof TypedField && JavaTypes.isBit(((TypedField) field).getType());
        return (bit ? "is" : "get") + capitalize(field.getName());
    }

    static String capitalize(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

}
