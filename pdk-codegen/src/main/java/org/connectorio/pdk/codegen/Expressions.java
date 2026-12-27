// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.apache.plc4x.plugins.codegenerator.types.definitions.Argument;
import org.apache.plc4x.plugins.codegenerator.types.definitions.ComplexTypeDefinition;
import org.apache.plc4x.plugins.codegenerator.types.definitions.EnumTypeDefinition;
import org.apache.plc4x.plugins.codegenerator.types.definitions.TypeDefinition;
import org.apache.plc4x.plugins.codegenerator.types.fields.ArrayField;
import org.apache.plc4x.plugins.codegenerator.types.fields.DiscriminatorField;
import org.apache.plc4x.plugins.codegenerator.types.fields.Field;
import org.apache.plc4x.plugins.codegenerator.types.fields.NamedField;
import org.apache.plc4x.plugins.codegenerator.types.fields.OptionalField;
import org.apache.plc4x.plugins.codegenerator.types.fields.SimpleField;
import org.apache.plc4x.plugins.codegenerator.types.fields.TypedField;
import org.apache.plc4x.plugins.codegenerator.types.fields.VirtualField;
import org.apache.plc4x.plugins.codegenerator.types.references.ComplexTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.TypeReference;
import org.apache.plc4x.plugins.codegenerator.types.terms.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Translates mspec expressions used within a type into Java.
 */
final class Expressions {

    private static final Set<String> LOGICAL = Set.of("&&", "||");
    private static final Set<String> COMPARISON = Set.of("==", "!=", "<", "<=", ">", ">=");
    private static final Set<String> SUM = Set.of("+", "-");
    private static final Set<String> PRODUCT = Set.of("*", "/");

    private final ComplexTypeDefinition type;
    private final ComplexTypeDefinition parent;
    private final String functions;
    private final Map<String, TypeDefinition> types;
    // Expressions which can be used at certain places only, null if they are not available
    private boolean reading;
    private boolean spans;

    Expressions(ComplexTypeDefinition type, String functions, Map<String, TypeDefinition> types) {
        this.type = type;
        this.parent = type.getParentType().orElse(null);
        this.functions = functions;
        this.types = types;
    }

    /**
     * Makes curPos available. It is a variable with the number of bytes read since the start of the type.
     */
    void whileReading(Runnable generator) {
        reading = true;
        try {
            generator.run();
        } finally {
            reading = false;
        }
    }

    /**
     * Fields given to a STATIC_CALL are replaced by their bytes. Variables with the suffixes Start and End have to exist
     * for the first and the last one.
     */
    <T> T withBytesOfFields(Supplier<T> translation) {
        spans = true;
        try {
            return translation.get();
        } finally {
            spans = false;
        }
    }

    String translate(Term term) {
        if (term instanceof TernaryTerm) {
            TernaryTerm ternary = (TernaryTerm) term;
            return branch(ternary.getA()) + " ? " + branch(ternary.getB()) + " : " + branch(ternary.getC());
        } else if (term instanceof BinaryTerm) {
            BinaryTerm binary = (BinaryTerm) term;
            if ("^".equals(binary.getOperation())) {
                throw new GeneratorException("Power is not supported: " + term.stringRepresentation());
            }
            Optional<String> presence = presence(binary);
            return presence.orElseGet(() -> operand(binary, binary.getA(), true) + " " + binary.getOperation() + " " + operand(binary, binary.getB(), false));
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

    private String branch(Term term) {
        Term inner = term;
        while (inner instanceof UnaryTerm && "()".equals(((UnaryTerm) inner).getOperation())) {
            inner = ((UnaryTerm) inner).getA();
        }
        return inner instanceof TernaryTerm ? nested(inner) : translate(inner);
    }

    /**
     * @return Java expression which is true if the given one is false
     */
    String negate(Term term) {
        if (term instanceof UnaryTerm && "()".equals(((UnaryTerm) term).getOperation())) {
            return negate(((UnaryTerm) term).getA());
        }
        if (term instanceof BinaryTerm && "==".equals(((BinaryTerm) term).getOperation()) && presence((BinaryTerm) term).isEmpty()) {
            BinaryTerm binary = (BinaryTerm) term;
            return operand(binary, binary.getA(), true) + " != " + operand(binary, binary.getB(), false);
        }
        return "!(" + translate(term) + ")";
    }

    /**
     * Leaves out parentheses where nobody would write them. They remain for mixed logical and for bitwise operators.
     */
    private String operand(BinaryTerm owner, Term term, boolean left) {
        Term inner = term;
        while (inner instanceof UnaryTerm && "()".equals(((UnaryTerm) inner).getOperation())) {
            inner = ((UnaryTerm) inner).getA();
        }
        if (inner instanceof BinaryTerm) {
            String outerOperation = owner.getOperation();
            String operation = ((BinaryTerm) inner).getOperation();
            boolean logical = LOGICAL.contains(outerOperation);
            boolean comparison = COMPARISON.contains(outerOperation);
            boolean sum = SUM.contains(outerOperation);
            if (logical && (COMPARISON.contains(operation) || operation.equals(outerOperation))
                || comparison && (SUM.contains(operation) || PRODUCT.contains(operation))
                || sum && (PRODUCT.contains(operation) || left && SUM.contains(operation))
                || presence((BinaryTerm) inner).isPresent()) {
                return translate(inner);
            }
        }
        return nested(inner);
    }

    /**
     * An optional number has no null in Java.
     */
    private Optional<String> presence(BinaryTerm binary) {
        boolean equal = "==".equals(binary.getOperation());
        if (!equal && !"!=".equals(binary.getOperation()) || !(binary.getB() instanceof NullLiteral) || !(binary.getA() instanceof VariableLiteral)) {
            return Optional.empty();
        }
        VariableLiteral variable = (VariableLiteral) binary.getA();
        if (variable.getArgs().isPresent() || variable.getChild().isPresent()) {
            return Optional.empty();
        }
        ComplexTypeDefinition owner = findField(type, variable.getName()).isPresent() || parent == null ? type : parent;
        return findField(owner, variable.getName()).filter(OptionalField.class::isInstance)
            .map(field -> (equal ? "!" : "") + (owner == type ? "" : "parent.") + "has" + capitalize(field.getName()) + "()");
    }

    private String variable(VariableLiteral variable) {
        String name = variable.getName();
        if (variable.getIndex().isPresent()) {
            throw new GeneratorException("Access by index is not supported: " + variable.stringRepresentation());
        }
        if (variable.getArgs().isPresent()) {
            if (variable.getChild().isPresent()) {
                throw new GeneratorException("Put the result of " + name + " into a virtual field to access its properties");
            }
            return call(name, variable.getArgs().get());
        }
        if (isEnumConstant(variable)) {
            return name + "." + variable.getChild().get().getName();
        }
        String expression;
        if ("readBuffer".equals(name)) {
            expression = "buffer";
        } else if ("curPos".equals(name)) {
            if (!reading) {
                throw new GeneratorException("curPos is available while reading only");
            }
            return name;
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
        if ("STATIC_CALL".equals(name) && spans) {
            List<NamedField> span = span(arguments);
            if (!span.isEmpty()) {
                String first = span.get(0).getName() + "Start";
                return functions + "." + functionName(arguments) + "(buffer.array(), " + first + ", " + span.get(span.size() - 1).getName() + "End - " + first + ")";
            }
        }
        if ("STATIC_CALL".equals(name)) {
            return functions + "." + functionName(arguments) + "("
                + arguments.stream().skip(1).map(this::translate).collect(Collectors.joining(", ")) + ")";
        }
        if ("CAST".equals(name) && arguments.size() == 2) {
            Term target = arguments.get(1);
            String targetName = target instanceof StringLiteral ? ((StringLiteral) target).getValue() : target.stringRepresentation();
            TypeDefinition definition = types.get(targetName);
            if (!(definition instanceof EnumTypeDefinition)) {
                throw new GeneratorException("CAST is supported for enumerations only: " + targetName);
            }
            String valueType = JavaTypes.name(((EnumTypeDefinition) definition).getType().orElseThrow(() -> new GeneratorException("Enum needs a type")));
            return targetName + ".of(" + ("int".equals(valueType) ? toInt(arguments.get(0)) : translate(arguments.get(0))) + ")";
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

    /**
     * @return fields of this type given to a STATIC_CALL, empty if there are values among its arguments.
     */
    private List<NamedField> span(List<Term> arguments) {
        List<NamedField> result = new ArrayList<>();
        for (Term argument : arguments.subList(1, arguments.size())) {
            Optional<NamedField> field = Optional.of(argument).filter(VariableLiteral.class::isInstance).map(VariableLiteral.class::cast)
                .filter(variable -> variable.getArgs().isEmpty() && variable.getChild().isEmpty() && variable.getIndex().isEmpty())
                .flatMap(variable -> findField(type, variable.getName()));
            if (field.isEmpty()) {
                return List.of();
            }
            result.add(field.get());
        }
        if (!result.isEmpty()) {
            List<Field> stored = new ArrayList<>(type.getFields());
            stored.removeIf(field -> field instanceof VirtualField || "validation".equals(field.getTypeName()));
            int first = stored.indexOf(result.get(0));
            if (first < 0 || first + result.size() > stored.size() || !stored.subList(first, first + result.size()).equals(result)) {
                throw new GeneratorException("The fields given to " + functionName(arguments) + " have to follow each other");
            }
        }
        return result;
    }

    /**
     * @return fields given to each STATIC_CALL of the expression.
     */
    List<List<NamedField>> spans(Term term) {
        List<List<NamedField>> result = new ArrayList<>();
        visit(term, variable -> {
            if ("STATIC_CALL".equals(variable.getName()) && variable.getArgs().isPresent()) {
                List<NamedField> span = span(variable.getArgs().get());
                if (!span.isEmpty()) {
                    result.add(span);
                }
            }
        });
        return result;
    }

    static boolean uses(Term term, String name) {
        boolean[] result = {false};
        visit(term, variable -> result[0] |= name.equals(variable.getName()));
        return result[0];
    }

    private static void visit(Term term, Consumer<VariableLiteral> visitor) {
        if (term instanceof TernaryTerm) {
            visit(((TernaryTerm) term).getA(), visitor);
            visit(((TernaryTerm) term).getB(), visitor);
            visit(((TernaryTerm) term).getC(), visitor);
        } else if (term instanceof BinaryTerm) {
            visit(((BinaryTerm) term).getA(), visitor);
            visit(((BinaryTerm) term).getB(), visitor);
        } else if (term instanceof UnaryTerm) {
            visit(((UnaryTerm) term).getA(), visitor);
        } else if (term instanceof VariableLiteral) {
            visitor.accept((VariableLiteral) term);
            ((VariableLiteral) term).getArgs().ifPresent(arguments -> arguments.forEach(argument -> visit(argument, visitor)));
        }
    }

    /**
     * Tells whether the expression has a value when a message is written, which has been built from scratch. Arguments of
     * the parser, the position and fields which are calculated do not have one.
     */
    boolean isKnownWhenWriting(Term term) {
        return isKnown(type, term);
    }

    private boolean isKnown(ComplexTypeDefinition owner, Term term) {
        boolean[] result = {true};
        visit(term, variable -> result[0] &= isKnownVariable(owner, variable));
        return result[0];
    }

    private boolean isKnownVariable(ComplexTypeDefinition owner, VariableLiteral variable) {
        String name = variable.getName();
        if (variable.getArgs().isPresent() || "lengthInBytes".equals(name) || "lengthInBits".equals(name)) {
            // Arguments are visited on their own
            return true;
        }
        Optional<NamedField> own = findField(owner, name);
        if (own.isEmpty() && owner.getParentType().isPresent()) {
            return isKnownVariable((ComplexTypeDefinition) owner.getParentType().get(), variable);
        }
        if (own.isEmpty()) {
            return isEnumConstant(variable);
        }
        NamedField field = own.get();
        if (field instanceof VirtualField ? !isKnown(owner, ((VirtualField) field).getValueExpression())
            : !(field instanceof SimpleField || field instanceof DiscriminatorField || field instanceof OptionalField || field instanceof ArrayField)) {
            return false;
        }
        TypeReference reference = ((TypedField) field).getType();
        return variable.getChild().isEmpty() || !JavaTypes.isComplex(reference)
            || isKnownVariable(((ComplexTypeReference) reference).getTypeDefinition(), variable.getChild().get());
    }

    private boolean isEnumConstant(VariableLiteral variable) {
        String name = variable.getName();
        return variable.getChild().isPresent() && findField(type, name).isEmpty() && types.get(name) instanceof EnumTypeDefinition;
    }

    /**
     * @return the expression as it is written in mspec, apart from spaces.
     */
    static String describe(Term term) {
        if (term instanceof TernaryTerm) {
            TernaryTerm ternary = (TernaryTerm) term;
            return describe(ternary.getA()) + " ? " + describe(ternary.getB()) + " : " + describe(ternary.getC());
        } else if (term instanceof BinaryTerm) {
            BinaryTerm binary = (BinaryTerm) term;
            return describe(binary.getA()) + " " + binary.getOperation() + " " + describe(binary.getB());
        } else if (term instanceof UnaryTerm) {
            UnaryTerm unary = (UnaryTerm) term;
            return "()".equals(unary.getOperation()) ? "(" + describe(unary.getA()) + ")" : unary.getOperation() + describe(unary.getA());
        } else if (term instanceof VariableLiteral) {
            VariableLiteral variable = (VariableLiteral) term;
            return variable.getName() + variable.getArgs().map(arguments -> arguments.stream().map(Expressions::describe).collect(Collectors.joining(", ", "(", ")"))).orElse("")
                + variable.getChild().map(child -> "." + describe(child)).orElse("");
        } else if (term instanceof HexadecimalLiteral) {
            return ((HexadecimalLiteral) term).getHexString();
        } else if (term instanceof NumericLiteral) {
            return ((NumericLiteral) term).getNumber().toString();
        }
        return term instanceof NullLiteral ? "null" : term.stringRepresentation();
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
