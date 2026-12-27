// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.apache.plc4x.plugins.codegenerator.types.definitions.Argument;
import org.apache.plc4x.plugins.codegenerator.types.definitions.ComplexTypeDefinition;
import org.apache.plc4x.plugins.codegenerator.types.definitions.DiscriminatedComplexTypeDefinition;
import org.apache.plc4x.plugins.codegenerator.types.definitions.TypeDefinition;
import org.apache.plc4x.plugins.codegenerator.types.fields.*;
import org.apache.plc4x.plugins.codegenerator.types.references.ComplexTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.NonSimpleTypeReference;
import org.apache.plc4x.plugins.codegenerator.types.references.TypeReference;
import org.apache.plc4x.plugins.codegenerator.types.terms.Term;
import org.apache.plc4x.plugins.codegenerator.types.terms.TernaryTerm;
import org.apache.plc4x.plugins.codegenerator.types.terms.UnaryTerm;
import org.apache.plc4x.plugins.codegenerator.types.terms.VariableLiteral;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.connectorio.pdk.codegen.Expressions.capitalize;
import static org.connectorio.pdk.codegen.Expressions.getter;

/**
 * Generates the class of a single type. Cases of a type switch get a class of their own, which holds the fields of this
 * case only and belongs to an instance of the type with the switch.
 */
final class MessageGenerator {

    private final ComplexTypeDefinition type;
    private final String name;
    private final ComplexTypeDefinition parent;
    private final Expressions expressions;
    private final SourceWriter out;
    private final SwitchField typeSwitch;
    private final List<Argument> arguments;
    // Fields whose position is needed by functions which work with their bytes
    private final Set<String> readStarts = new HashSet<>();
    private final Set<String> readEnds = new HashSet<>();
    private final Set<String> writeStarts = new HashSet<>();
    private final Set<String> writeEnds = new HashSet<>();

    MessageGenerator(ComplexTypeDefinition type, String functions, Map<String, TypeDefinition> types, SourceWriter out) {
        this.type = type;
        this.name = type.getName();
        this.parent = type.getParentType().orElse(null);
        this.expressions = new Expressions(type, functions, types);
        this.out = out;
        this.typeSwitch = type.getSwitchField().orElse(null);
        this.arguments = parent == null ? type.getParserArguments().orElse(List.of()) : List.of();
        if (typeSwitch != null && parent != null) {
            throw new GeneratorException("Nested type switches are not supported");
        }
        for (Field field : type.getFields()) {
            if (field.getEncoding().isPresent()) {
                throw new GeneratorException("Encodings are not supported");
            }
            if (field instanceof ChecksumField) {
                Term expression = ((ChecksumField) field).getChecksumExpression();
                if (addSpans(expression, readStarts, readEnds) + addSpans(expression, writeStarts, writeEnds) == 0) {
                    throw new GeneratorException("The checksum " + fieldName(field) + " needs a STATIC_CALL with fields of its type");
                }
            } else if (field instanceof ImplicitField) {
                addSpans(((ImplicitField) field).getSerializeExpression(), writeStarts, writeEnds);
            } else if (field instanceof ValidationField) {
                addSpans(((ValidationField) field).getValidationExpression(), readStarts, readEnds);
                if (!((ValidationField) field).shouldFail()) {
                    throw new GeneratorException("Validations which do not fail are not supported");
                }
            }
        }
    }

    private int addSpans(Term expression, Set<String> starts, Set<String> ends) {
        List<List<NamedField>> spans = expressions.spans(expression);
        for (List<NamedField> span : spans) {
            starts.add(span.get(0).getName());
            ends.add(span.get(span.size() - 1).getName());
        }
        return spans.size();
    }

    void generate() {
        out.line("import org.connectorio.pdk.buffer.*;").blank();
        out.line("public final class " + name + (parent == null ? " implements Message {" : " {")).blank();
        for (Field field : type.getFields()) {
            if (field instanceof ConstField) {
                ConstField constant = (ConstField) field;
                out.line("public static final " + JavaTypes.name(constant.getType()) + " " + constantName(constant.getName()) + " = "
                    + expressions.translate(constant.getReferenceValue()) + ";").blank();
            }
        }
        if (typeSwitch != null) {
            out.line("public enum Case {");
            out.line(typeSwitch.getCases().stream().map(this::caseConstant).collect(Collectors.joining(", ")));
            out.line("}").blank();
        }
        generateFields();
        type.getFields().forEach(this::generateAccessors);
        if (typeSwitch != null) {
            generateCaseAccessors();
        }
        generateParse();
        generateSerialize();
        generateFindCase();
        generateLength();
        generateCopy();
        generateToString();
        out.line("}");
    }

    private void generateFields() {
        if (parent != null) {
            out.line("private final " + parent.getName() + " parent;");
        }
        arguments.forEach(argument -> out.line(JavaTypes.name(argument.getType()) + " " + argument.getName() + ";"));
        for (Field field : type.getFields()) {
            if (field instanceof ArrayField) {
                ArrayField array = (ArrayField) field;
                TypeReference element = array.getType().getElementTypeReference();
                if (JavaTypes.isByte(element)) {
                    out.line("private final ByteSlice " + array.getName() + " = new ByteSlice();");
                } else if (JavaTypes.isComplex(element)) {
                    String elementName = JavaTypes.name(element);
                    out.line("private final ReusableList<" + elementName + "> " + array.getName() + " = new ReusableList<>(" + elementName + "::new);");
                } else {
                    throw new GeneratorException("Only arrays of bytes and of complex types are supported: " + array.getName());
                }
            } else if (isStored(field)) {
                TypedField typed = (TypedField) field;
                out.line("private " + JavaTypes.name(typed.getType()) + " " + fieldName(field) + ";");
                if (field instanceof OptionalField) {
                    out.line("private boolean " + present(field) + ";");
                }
            }
        }
        if (typeSwitch != null) {
            out.line("private Case currentCase;");
            typeSwitch.getCases().forEach(option -> out.line("private " + option.getName() + " " + caseField(option) + ";"));
        }
        out.blank();
        if (parent != null) {
            out.line(name + "(" + parent.getName() + " parent) {").line("this.parent = parent;").line("}").blank();
        }
    }

    private static boolean isStored(Field field) {
        if (field instanceof SimpleField || field instanceof ImplicitField || field instanceof DiscriminatorField || field instanceof OptionalField) {
            return true;
        }
        if (field instanceof ConstField || field instanceof ChecksumField || field instanceof VirtualField || field instanceof ReservedField
            || field instanceof ArrayField || field instanceof ValidationField || field instanceof SwitchField) {
            return false;
        }
        throw new GeneratorException("Fields of type " + field.getTypeName() + " are not supported");
    }

    private void generateAccessors(Field field) {
        if (field instanceof VirtualField) {
            VirtualField virtual = (VirtualField) field;
            out.line("public " + JavaTypes.name(virtual.getType()) + " " + getter(virtual) + "() {");
            out.line("return " + expressions.cast(virtual.getValueExpression(), virtual.getType()) + ";").line("}").blank();
        } else if (field instanceof ArrayField) {
            ArrayField array = (ArrayField) field;
            TypeReference element = array.getType().getElementTypeReference();
            out.line("public " + (JavaTypes.isByte(element) ? "ByteSlice" : "ReusableList<" + JavaTypes.name(element) + ">") + " " + getter(array) + "() {");
            out.line("return " + array.getName() + ";").line("}").blank();
        } else if (isStored(field)) {
            generateStoredAccessors((TypedField) field);
        }
    }

    private void generateStoredAccessors(TypedField field) {
        String fieldName = fieldName(field);
        String javaType = JavaTypes.name(field.getType());
        String suffix = capitalize(fieldName);
        boolean complex = JavaTypes.isComplex(field.getType());
        if (field instanceof OptionalField) {
            out.line("public boolean has" + suffix + "() {").line("return " + present(field) + ";").line("}").blank();
            if (complex) {
                out.line("/**").line(" * @return null if the field is not present").line(" */");
                out.line("public " + javaType + " get" + suffix + "() {");
                out.line("return " + present(field) + " ? " + fieldName + " : null;").line("}").blank();
                out.line("/**").line(" * Makes the field present.").line(" */");
                out.line("public " + javaType + " create" + suffix + "() {");
                createInstance(fieldName, javaType);
                out.line(present(field) + " = true;").line("return " + fieldName + ";").line("}").blank();
            } else {
                String absent = JavaTypes.isEnum(field.getType()) ? "null" : JavaTypes.isBit(field.getType()) ? "false" : "0";
                out.line("/**").line(" * @return " + absent + " if the field is not present").line(" */");
                out.line("public " + javaType + " " + getter((NamedField) field) + "() {");
                out.line("return " + present(field) + " ? " + fieldName + " : " + absent + ";").line("}").blank();
                out.line("public void set" + suffix + "(" + javaType + " " + fieldName + ") {");
                out.line("this." + fieldName + " = " + fieldName + ";").line(present(field) + " = true;").line("}").blank();
            }
            out.line("public void clear" + suffix + "() {").line(present(field) + " = false;").line("}").blank();
            return;
        }
        out.line("public " + javaType + " " + getter((NamedField) field) + "() {");
        if (complex) {
            createInstance(fieldName, javaType);
        }
        out.line("return " + fieldName + ";").line("}").blank();
        if (!complex && field instanceof SimpleField) {
            out.line("public void set" + suffix + "(" + javaType + " " + fieldName + ") {");
            out.line("this." + fieldName + " = " + fieldName + ";").line("}").blank();
        }
    }

    private void createInstance(String fieldName, String javaType) {
        out.line("if (" + fieldName + " == null) {").line(fieldName + " = new " + javaType + "();").line("}");
    }

    private void generateCaseAccessors() {
        out.line("public Case getCase() {").line("return currentCase;").line("}").blank();
        for (DiscriminatedComplexTypeDefinition option : typeSwitch.getCases()) {
            String field = caseField(option);
            String suffix = capitalize(caseSuffix(option));
            out.line("/**").line(" * @return null if this is not the current case").line(" */");
            out.line("public " + option.getName() + " get" + suffix + "() {");
            out.line("return currentCase == Case." + caseConstant(option) + " ? " + field + " : null;").line("}").blank();
            out.line("/**").line(" * Changes the case, the fields have to be set afterwards.").line(" */");
            out.line("public " + option.getName() + " select" + suffix + "() {");
            for (int i = 0; i < option.getDiscriminatorValueTerms().size(); i++) {
                Term value = option.getDiscriminatorValueTerms().get(i);
                VariableLiteral discriminator = typeSwitch.getDiscriminatorExpressions().get(i);
                NamedField target = discriminator.getChild().isPresent() ? null : Expressions.findField(type, discriminator.getName()).orElse(null);
                if (!(isWildcard(value)) && (target instanceof SimpleField || target instanceof DiscriminatorField)) {
                    out.line(target.getName() + " = " + discriminatorValue(((TypedField) target).getType(), value) + ";");
                }
            }
            out.line("return " + prepare(option) + "();").line("}").blank();
            out.line("private " + option.getName() + " " + prepare(option) + "() {");
            out.line("if (" + field + " == null) {").line(field + " = new " + option.getName() + "(this);").line("}");
            out.line("currentCase = Case." + caseConstant(option) + ";").line("return " + field + ";").line("}").blank();
        }
    }

    private void generateParse() {
        expressions.whileReading(this::generateParseMethod);
    }

    /**
     * @return true if curPos is used by this type or, if it has cases, by one of them.
     */
    private static boolean usesPosition(ComplexTypeDefinition type) {
        return type.getFields().stream().anyMatch(field -> usesPosition(field)
            || field instanceof SwitchField && ((SwitchField) field).getCases().stream().anyMatch(MessageGenerator::usesPosition));
    }

    private static boolean usesPosition(Field field) {
        List<Term> terms = new ArrayList<>();
        if (field instanceof OptionalField) {
            ((OptionalField) field).getConditionExpression().ifPresent(terms::add);
        } else if (field instanceof ValidationField) {
            terms.add(((ValidationField) field).getValidationExpression());
        } else if (field instanceof ArrayField) {
            terms.add(((ArrayField) field).getLoopExpression());
        }
        if (field instanceof TypedField) {
            TypeReference reference = field instanceof ArrayField ? ((ArrayField) field).getType().getElementTypeReference() : ((TypedField) field).getType();
            terms.addAll(parameterTerms(reference));
        }
        return usesPosition(terms);
    }

    private static boolean usesPosition(List<Term> terms) {
        return terms.stream().anyMatch(term -> Expressions.uses(term, "curPos"));
    }

    private static List<Term> parameterTerms(TypeReference reference) {
        return reference instanceof NonSimpleTypeReference ? ((NonSimpleTypeReference) reference).getParams().orElse(List.of()) : List.of();
    }

    private void updatePosition() {
        out.line("curPos = buffer.bytePosition() - startPosition;");
    }

    private void generateParseMethod() {
        String parameters = "ReadBuffer buffer" + arguments.stream()
            .map(argument -> ", " + JavaTypes.name(argument.getType()) + " " + argument.getName()).collect(Collectors.joining());
        boolean position = usesPosition(type);
        if (parent != null && position) {
            parameters += ", int startPosition";
        }
        out.line((parent == null ? "public " : "") + "void parse(" + parameters + ") throws ParseException {");
        arguments.forEach(argument -> out.line("this." + argument.getName() + " = " + argument.getName() + ";"));
        boolean recursive = parent == null && references(type, type, new HashSet<>());
        if (recursive) {
            out.line("buffer.enter();");
        }
        if (parent == null && position) {
            out.line("int startPosition = buffer.bytePosition();");
        }
        if (type.getFields().stream().anyMatch(MessageGenerator::usesPosition)) {
            out.line("int curPos;");
        }
        beginByteOrder();
        for (Field field : type.getFields()) {
            markPosition(field, readStarts, "Start", "arrayPosition");
            withByteOrder(field, () -> parseField(field));
            markPosition(field, readEnds, "End", "arrayPosition");
        }
        endByteOrder();
        if (recursive) {
            out.line("buffer.leave();");
        }
        out.line("}").blank();
    }

    private void markPosition(Field field, Set<String> marked, String suffix, String position) {
        if (field instanceof NamedField && marked.contains(fieldName(field))) {
            out.line("int " + fieldName(field) + suffix + " = buffer." + position + "();");
        }
    }

    /**
     * @return true if the type contains the target, directly or through other types.
     */
    private static boolean references(ComplexTypeDefinition type, ComplexTypeDefinition target, Set<String> visited) {
        for (Field field : type.getFields()) {
            if (field instanceof SwitchField) {
                for (DiscriminatedComplexTypeDefinition option : ((SwitchField) field).getCases()) {
                    if (references(option, target, visited)) {
                        return true;
                    }
                }
            } else if (field instanceof TypedField && !(field instanceof VirtualField)) {
                TypeReference reference = field instanceof ArrayField ? ((ArrayField) field).getType().getElementTypeReference() : ((TypedField) field).getType();
                if (JavaTypes.isComplex(reference)) {
                    ComplexTypeDefinition definition = ((ComplexTypeReference) reference).getTypeDefinition();
                    if (definition == target || visited.add(definition.getName()) && references(definition, target, visited)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void parseField(Field field) {
        // The one of array elements changes from one to the next
        if (field instanceof ArrayField ? usesPosition(List.of(((ArrayField) field).getLoopExpression())) : usesPosition(field)) {
            updatePosition();
        }
        if (field instanceof ConstField) {
            ConstField constant = (ConstField) field;
            mismatch(JavaTypes.read(constant.getType()) + " != " + constantName(constant.getName()), "CONSTANT_MISMATCH");
        } else if (field instanceof ChecksumField) {
            ChecksumField checksum = (ChecksumField) field;
            mismatch("buffer.readUnsigned(" + JavaTypes.bits(checksum.getType()) + ") != " + withBytes(checksum.getChecksumExpression()), "CHECKSUM_MISMATCH");
        } else if (field instanceof ValidationField) {
            mismatch(expressions.withBytesOfFields(() -> expressions.negate(((ValidationField) field).getValidationExpression())), "VALIDATION_FAILED");
        } else if (field instanceof ReservedField) {
            out.line("buffer.skip(" + JavaTypes.bits(((ReservedField) field).getType()) + ");");
        } else if (field instanceof ArrayField) {
            parseArray((ArrayField) field);
        } else if (field instanceof OptionalField) {
            OptionalField optional = (OptionalField) field;
            String condition = optional.getConditionExpression().map(expressions::translate)
                .orElseThrow(() -> new GeneratorException("Optional field without a condition: " + optional.getName()));
            // Not present while it is being parsed, conditions could refer to it
            out.line(present(field) + " = false;").line("if (" + condition + ") {");
            if (JavaTypes.isComplex(optional.getType())) {
                createInstance(fieldName(field), JavaTypes.name(optional.getType()));
            }
            parseValue(optional, fieldName(field));
            out.line(present(field) + " = true;").line("}");
        } else if (field instanceof SwitchField) {
            parseSwitch();
        } else if (!(field instanceof VirtualField)) {
            parseValue((TypedField) field, JavaTypes.isComplex(((TypedField) field).getType()) ? getter((NamedField) field) + "()" : fieldName(field));
        }
    }

    private void parseValue(TypedField field, String target) {
        TypeReference reference = field.getType();
        if (JavaTypes.isComplex(reference)) {
            out.line(target + ".parse(buffer" + parameters(reference) + ");");
        } else if (JavaTypes.isEnum(reference)) {
            String base = JavaTypes.bits(reference) <= 31 ? "(int) " : "";
            out.line(target + " = " + JavaTypes.name(reference) + ".of(" + base + "buffer.readUnsigned(" + JavaTypes.bits(reference) + "));");
            mismatch(target + " == null", "UNKNOWN_VALUE");
        } else {
            out.line(target + " = " + JavaTypes.read(reference) + ";");
        }
    }

    private String parameters(TypeReference reference) {
        List<Term> values = parameterTerms(reference);
        List<Argument> targets = ((NonSimpleTypeReference) reference).getTypeDefinition().getParserArguments().orElse(List.of());
        if (values.size() != targets.size()) {
            throw new GeneratorException(JavaTypes.name(reference) + " needs " + targets.size() + " arguments");
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            result.append(", ").append(expressions.cast(values.get(i), targets.get(i).getType()));
        }
        return result.toString();
    }

    private void parseArray(ArrayField array) {
        TypeReference element = array.getType().getElementTypeReference();
        String field = array.getName();
        if (JavaTypes.isByte(element)) {
            if (array.getLoopType() == ArrayField.LoopType.TERMINATED) {
                throw new GeneratorException("Terminated arrays of bytes are not supported: " + field);
            }
            out.line("buffer.readBytes(" + expressions.toInt(array.getLoopExpression()) + ", " + field + ");");
            return;
        }
        out.line(field + ".clear();");
        switch (array.getLoopType()) {
            case COUNT:
                out.line("for (int i = " + expressions.toInt(array.getLoopExpression()) + "; i > 0; i--) {");
                break;
            case LENGTH:
                out.line("int " + field + "Limit = buffer.bitPosition() + 8 * (" + expressions.toInt(array.getLoopExpression()) + ");");
                out.line("while (buffer.bitPosition() < " + field + "Limit) {");
                break;
            default:
                out.line("while (!" + expressions.nested(array.getLoopExpression()) + ") {");
                break;
        }
        if (usesPosition(parameterTerms(element))) {
            updatePosition();
        }
        out.line(field + ".add().parse(buffer" + parameters(element) + ");").line("}");
    }

    private void parseSwitch() {
        boolean first = true;
        boolean complete = false;
        for (DiscriminatedComplexTypeDefinition option : typeSwitch.getCases()) {
            List<String> conditions = conditions(option);
            if (complete) {
                throw new GeneratorException("The default case has to be the last one");
            }
            complete = conditions.isEmpty();
            String head = complete ? "" : "if (" + String.join(" && ", conditions) + ") ";
            out.line((first ? "" : "} else ") + head + "{");
            out.line(prepare(option) + "().parse(buffer" + (usesPosition(option) ? ", startPosition" : "") + ");");
            first = false;
        }
        if (!complete) {
            out.line("} else {").line("throw ParseException.Reason.UNKNOWN_VALUE.exception();");
        }
        out.line("}");
    }

    private List<String> conditions(DiscriminatedComplexTypeDefinition option) {
        List<String> conditions = new ArrayList<>();
        for (int i = 0; i < option.getDiscriminatorValueTerms().size(); i++) {
            Term value = option.getDiscriminatorValueTerms().get(i);
            if (!(isWildcard(value))) {
                VariableLiteral discriminator = typeSwitch.getDiscriminatorExpressions().get(i);
                conditions.add(expressions.translate(discriminator) + " == " + discriminatorValue(discriminatorType(discriminator), value));
            }
        }
        return conditions;
    }

    private TypeReference discriminatorType(VariableLiteral discriminator) {
        VariableLiteral last = discriminator;
        while (last.getChild().isPresent()) {
            last = last.getChild().get();
        }
        if (last == discriminator) {
            Optional<TypeReference> argument = arguments.stream()
                .filter(candidate -> candidate.getName().equals(discriminator.getName()))
                .map(Argument::getType).findFirst();
            if (argument.isPresent()) {
                return argument.get();
            }
            return ((TypedField) Expressions.findField(type, discriminator.getName())
                .orElseThrow(() -> new GeneratorException("Unknown discriminator " + discriminator.getName()))).getType();
        }
        return last.getTypeReference();
    }

    private String discriminatorValue(TypeReference reference, Term value) {
        if (JavaTypes.isEnum(reference)) {
            return JavaTypes.name(reference) + "." + (value instanceof VariableLiteral ? ((VariableLiteral) value).getName() : unquote(value));
        }
        return expressions.translate(value);
    }

    private static boolean isWildcard(Term value) {
        // There is another class of the same name in the parser which does not implement the interface of the model
        return "WildcardTerm".equals(value.getClass().getSimpleName());
    }

    private static String unquote(Term value) {
        return value.stringRepresentation().replace("\"", "").replace("'", "");
    }

    private void generateSerialize() {
        if (parent == null) {
            out.line("@Override").line("public void serialize(WriteBuffer buffer) {");
        } else {
            out.line("void serialize(WriteBuffer buffer) {");
        }
        beginByteOrder();
        for (Field field : type.getFields()) {
            markPosition(field, writeStarts, "Start", "bytePosition");
            verifyField(field);
            if (isWrittenLater(field)) {
                out.line("int " + fieldName(field) + "Position = buffer.bitPosition();");
                out.line("buffer.writeUnsigned(" + JavaTypes.bits(((ImplicitField) field).getType()) + ", 0);");
            } else {
                withByteOrder(field, () -> serializeField(field));
            }
            markPosition(field, writeEnds, "End", "bytePosition");
            type.getFields().stream().filter(candidate -> isWrittenLater(candidate) && lastOf(candidate) == field).forEach(this::fillIn);
        }
        endByteOrder();
        out.line("}").blank();
    }

    /**
     * @return true for a checksum in front of the bytes it is calculated from
     */
    private boolean isWrittenLater(Field field) {
        return field instanceof ImplicitField && lastOf(field) != null && type.getFields().indexOf(lastOf(field)) > type.getFields().indexOf(field);
    }

    private Field lastOf(Field field) {
        if (!(field instanceof ImplicitField)) {
            return null;
        }
        Field last = null;
        for (List<NamedField> span : expressions.spans(((ImplicitField) field).getSerializeExpression())) {
            Field candidate = (Field) span.get(span.size() - 1);
            if (span.contains(field)) {
                throw new GeneratorException(fieldName(field) + " can't be calculated from itself");
            }
            if (last == null || type.getFields().indexOf(candidate) > type.getFields().indexOf(last)) {
                last = candidate;
            }
        }
        return last;
    }

    private void fillIn(Field field) {
        String name = fieldName(field);
        out.line("int " + name + "Continue = buffer.bitPosition();");
        out.line("buffer.bitPosition(" + name + "Position);");
        withByteOrder(field, () -> serializeField(field));
        out.line("buffer.bitPosition(" + name + "Continue);");
    }

    private String withBytes(Term expression) {
        return expressions.withBytesOfFields(() -> expressions.translate(expression));
    }

    /**
     * Verifies what is known about a field, so that an application is not able to write contradicting ones.
     */
    private void verifyField(Field field) {
        if (field instanceof OptionalField) {
            Term condition = ((OptionalField) field).getConditionExpression().orElseThrow();
            if (expressions.isKnownWhenWriting(condition)) {
                reject(present(field) + " != " + expressions.nested(condition), fieldName(field), "has to be present if, and only if, " + text(condition));
            }
            if (!JavaTypes.isComplex(((OptionalField) field).getType())) {
                verifyValue((TypedField) field, present(field) + " && ");
            }
        } else if (field instanceof SimpleField && !JavaTypes.isComplex(((SimpleField) field).getType())) {
            verifyValue((TypedField) field, "");
        } else if (field instanceof ArrayField && ((ArrayField) field).getLoopType() == ArrayField.LoopType.COUNT) {
            verifySize((ArrayField) field, ((ArrayField) field).getLoopExpression(), "");
        } else if (field instanceof ValidationField) {
            ValidationField validation = (ValidationField) field;
            Term expression = validation.getValidationExpression();
            // Bytes are available while reading only, the ones which are written here have just been calculated
            if (expressions.isKnownWhenWriting(expression) && expressions.spans(expression).isEmpty()) {
                reject(expressions.negate(expression), null, validation.getDescription().map(description -> description.replace("\"", "") + ", ").orElse("")
                    + "expected " + text(expression));
            }
        }
    }

    private void verifyValue(TypedField field, String guard) {
        String name = fieldName(field);
        if (JavaTypes.isEnum(field.getType())) {
            reject(guard + name + " == null", name, "is not set");
        } else {
            outOfRange(field.getType(), name).ifPresent(condition -> reject(guard.isEmpty() ? condition : guard + "(" + condition + ")", name, "does not fit into " + JavaTypes.bits(field.getType()) + " bits"));
        }
    }

    /**
     * @return condition for a value which is lost when it is written, empty if all of its type can be written.
     */
    private static Optional<String> outOfRange(TypeReference reference, String value) {
        int bits = JavaTypes.bits(reference);
        String javaType = JavaTypes.name(reference);
        if (!"int".equals(javaType) && !"long".equals(javaType) || bits == ("int".equals(javaType) ? 32 : 64)) {
            return Optional.empty();
        }
        boolean signed = JavaTypes.isSigned(reference);
        long maximum = (1L << (signed ? bits - 1 : bits)) - 1;
        long minimum = signed ? -maximum - 1 : 0;
        String suffix = "long".equals(javaType) ? "L" : "";
        return Optional.of(value + " < " + minimum + (signed ? suffix : "") + " || " + value + " > " + maximum + suffix);
    }

    /**
     * @param guard conditions under which this expression is the size
     */
    private void verifySize(ArrayField array, Term expression, String guard) {
        if (expression instanceof UnaryTerm && "()".equals(((UnaryTerm) expression).getOperation())) {
            verifySize(array, ((UnaryTerm) expression).getA(), guard);
        } else if (expressions.isKnownWhenWriting(expression)) {
            boolean bytes = JavaTypes.isByte(array.getType().getElementTypeReference());
            reject(guard + array.getName() + (bytes ? ".length()" : ".size()") + " != " + expressions.nested(expression), array.getName(),
                "has the wrong size, expected " + text(array.getLoopExpression()));
        } else if (expression instanceof TernaryTerm && expressions.isKnownWhenWriting(((TernaryTerm) expression).getA())) {
            // One of the branches could be known, for example that there are no bytes at all
            TernaryTerm ternary = (TernaryTerm) expression;
            String condition = expressions.nested(ternary.getA());
            verifySize(array, ternary.getB(), guard + condition + " && ");
            verifySize(array, ternary.getC(), guard + "!" + condition + " && ");
        }
    }

    private void reject(String condition, String field, String message) {
        String text = name + (field == null ? "" : "." + field) + ": " + message;
        out.line("if (" + condition + ") {").line("throw new IllegalStateException(\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\");").line("}");
    }

    private static String text(Term term) {
        return Expressions.describe(term);
    }

    /**
     * A default case is the last one, as verified for the parser.
     */
    private void generateFindCase() {
        if (typeSwitch == null || !hasKnownCase()) {
            return;
        }
        out.line("/**").line(" * @return case which belongs to the fields, null if there is none").line(" */");
        out.line("private Case findCase() {");
        boolean complete = false;
        for (DiscriminatedComplexTypeDefinition option : typeSwitch.getCases()) {
            List<String> conditions = conditions(option);
            complete = conditions.isEmpty();
            if (complete) {
                out.line("return Case." + caseConstant(option) + ";");
            } else {
                out.line("if (" + String.join(" && ", conditions) + ") {").line("return Case." + caseConstant(option) + ";").line("}");
            }
        }
        if (!complete) {
            out.line("return null;");
        }
        out.line("}").blank();
    }

    private boolean hasKnownCase() {
        return typeSwitch.getDiscriminatorExpressions().stream().allMatch(expressions::isKnownWhenWriting);
    }

    private void verifyCase() {
        if (hasKnownCase()) {
            String discriminators = typeSwitch.getDiscriminatorExpressions().stream().map(MessageGenerator::text).collect(Collectors.joining(", "));
            out.line("if (currentCase != findCase()) {");
            out.line("throw new IllegalStateException(\"" + name + ": \" + currentCase + \" does not match " + discriminators + "\");").line("}");
        }
    }

    private void serializeField(Field field) {
        if (field instanceof ConstField) {
            out.line(JavaTypes.write(((ConstField) field).getType(), constantName(((ConstField) field).getName())));
        } else if (field instanceof ChecksumField) {
            out.line(JavaTypes.write(((ChecksumField) field).getType(), withBytes(((ChecksumField) field).getChecksumExpression())));
        } else if (field instanceof ImplicitField) {
            TypeReference reference = ((ImplicitField) field).getType();
            Term expression = ((ImplicitField) field).getSerializeExpression();
            // Functions are expected to return what fits, other results like a length can be larger than the field
            Optional<String> outOfRange = expressions.spans(expression).isEmpty() ? outOfRange(reference, fieldName(field) + "Value") : Optional.empty();
            if (outOfRange.isPresent()) {
                String value = fieldName(field) + "Value";
                out.line(JavaTypes.name(reference) + " " + value + " = " + withBytes(expression) + ";");
                reject(outOfRange.get(), fieldName(field), "does not fit into " + JavaTypes.bits(reference) + " bits");
                out.line(JavaTypes.write(reference, value));
            } else {
                out.line(JavaTypes.write(reference, withBytes(expression)));
            }
        } else if (field instanceof ReservedField) {
            out.line(JavaTypes.write(((ReservedField) field).getType(), String.valueOf(((ReservedField) field).getReferenceValue())));
        } else if (field instanceof ArrayField) {
            String array = ((ArrayField) field).getName();
            if (JavaTypes.isByte(((ArrayField) field).getType().getElementTypeReference())) {
                out.line("buffer.writeBytes(" + array + ");");
            } else {
                out.line("for (int i = 0; i < " + array + ".size(); i++) {").line(array + ".get(i).serialize(buffer);").line("}");
            }
        } else if (field instanceof OptionalField) {
            out.line("if (" + present(field) + ") {");
            serializeValue((TypedField) field, fieldName(field));
            out.line("}");
        } else if (field instanceof SwitchField) {
            reject("currentCase == null", null, "no case is selected");
            verifyCase();
            out.line("switch (currentCase) {");
            for (DiscriminatedComplexTypeDefinition option : typeSwitch.getCases()) {
                out.line("case " + caseConstant(option) + ":").line("    " + caseField(option) + ".serialize(buffer);").line("    break;");
            }
            out.line("}");
        } else if (isStored(field)) {
            serializeValue((TypedField) field, JavaTypes.isComplex(((TypedField) field).getType()) ? getter((NamedField) field) + "()" : fieldName(field));
        }
    }

    private void serializeValue(TypedField field, String value) {
        out.line(JavaTypes.isComplex(field.getType()) ? value + ".serialize(buffer);" : JavaTypes.write(field.getType(), value));
    }

    private void generateLength() {
        if (parent == null) {
            out.line("@Override").line("public int lengthInBits() {");
        } else {
            out.line("int lengthInBits() {");
        }
        int fixed = 0;
        List<String> dynamic = new ArrayList<>();
        for (Field field : type.getFields()) {
            if (field instanceof ArrayField) {
                String array = ((ArrayField) field).getName();
                if (JavaTypes.isByte(((ArrayField) field).getType().getElementTypeReference())) {
                    dynamic.add("result += 8 * " + array + ".length();");
                } else {
                    dynamic.add("for (int i = 0; i < " + array + ".size(); i++) {");
                    dynamic.add("result += " + array + ".get(i).lengthInBits();");
                    dynamic.add("}");
                }
            } else if (field instanceof SwitchField) {
                dynamic.add("if (currentCase == null) {");
                dynamic.add("throw new IllegalStateException(\"" + name + ": no case is selected\");");
                dynamic.add("}");
                dynamic.add("switch (currentCase) {");
                for (DiscriminatedComplexTypeDefinition option : typeSwitch.getCases()) {
                    dynamic.add("case " + caseConstant(option) + ":");
                    dynamic.add("    result += " + caseField(option) + ".lengthInBits();");
                    dynamic.add("    break;");
                }
                dynamic.add("}");
            } else if (field instanceof OptionalField) {
                TypeReference reference = ((OptionalField) field).getType();
                dynamic.add("if (" + present(field) + ") {");
                dynamic.add("result += " + (JavaTypes.isComplex(reference) ? fieldName(field) + ".lengthInBits()" : JavaTypes.bits(reference)) + ";");
                dynamic.add("}");
            } else if (field instanceof TypedField && !(field instanceof VirtualField)) {
                TypeReference reference = ((TypedField) field).getType();
                if (JavaTypes.isComplex(reference)) {
                    dynamic.add("result += " + getter((NamedField) field) + "().lengthInBits();");
                } else {
                    fixed += JavaTypes.bits(reference);
                }
            }
        }
        if (dynamic.isEmpty()) {
            out.line("return " + fixed + ";");
        } else {
            out.line("int result = " + fixed + ";");
            dynamic.forEach(out::line);
            out.line("return result;");
        }
        out.line("}").blank();
    }

    private void generateCopy() {
        if (parent == null) {
            out.line("/**").line(" * @return independent copy of the content, including the data byte arrays refer to.").line(" */");
            out.line("public " + name + " copy() {").line(name + " copy = new " + name + "();").line("copy.copyFrom(this);").line("return copy;").line("}").blank();
        }
        out.line("void copyFrom(" + name + " other) {");
        arguments.forEach(argument -> out.line(argument.getName() + " = other." + argument.getName() + ";"));
        for (Field field : type.getFields()) {
            if (field instanceof ArrayField) {
                String array = ((ArrayField) field).getName();
                if (JavaTypes.isByte(((ArrayField) field).getType().getElementTypeReference())) {
                    out.line(array + ".copyFrom(other." + array + ");");
                } else {
                    out.line(array + ".clear();").line("for (int i = 0; i < other." + array + ".size(); i++) {");
                    out.line(array + ".add().copyFrom(other." + array + ".get(i));").line("}");
                }
            } else if (field instanceof SwitchField) {
                out.line("currentCase = other.currentCase;").line("if (currentCase != null) {").line("switch (currentCase) {");
                for (DiscriminatedComplexTypeDefinition option : typeSwitch.getCases()) {
                    out.line("case " + caseConstant(option) + ":").line("    " + prepare(option) + "().copyFrom(other." + caseField(option) + ");").line("    break;");
                }
                out.line("}").line("}");
            } else if (isStored(field)) {
                String stored = fieldName(field);
                boolean complex = JavaTypes.isComplex(((TypedField) field).getType());
                if (field instanceof OptionalField) {
                    out.line(present(field) + " = other." + present(field) + ";").line("if (" + present(field) + ") {");
                    out.line(complex ? "create" + capitalize(stored) + "().copyFrom(other." + stored + ");" : stored + " = other." + stored + ";").line("}");
                } else {
                    String get = getter((NamedField) field) + "()";
                    out.line(complex ? get + ".copyFrom(other." + get + ");" : stored + " = other." + stored + ";");
                }
            }
        }
        out.line("}").blank();
    }

    private void generateToString() {
        List<String> parts = new ArrayList<>();
        for (Field field : type.getFields()) {
            if (field instanceof SwitchField) {
                String value = "null";
                for (DiscriminatedComplexTypeDefinition option : typeSwitch.getCases()) {
                    value = "currentCase == Case." + caseConstant(option) + " ? " + caseField(option) + " : " + value;
                }
                parts.add("\"content=\" + (" + value + ")");
            } else if (field instanceof ArrayField || field instanceof VirtualField || isStored(field)) {
                parts.add("\"" + ((NamedField) field).getName() + "=\" + " + getter((NamedField) field) + "()");
            }
        }
        out.line("@Override").line("public String toString() {");
        out.line("return \"" + name + "{\"" + (parts.isEmpty() ? "" : " + " + String.join(" + \", \" + ", parts)) + " + \"}\";");
        out.line("}").blank();
    }

    private void beginByteOrder() {
        byteOrder().ifPresent(order -> out.line("ByteOrder outerByteOrder = buffer.byteOrder();").line("buffer.byteOrder(ByteOrder." + order + ");"));
    }

    private void endByteOrder() {
        byteOrder().ifPresent(order -> out.line("buffer.byteOrder(outerByteOrder);"));
    }

    /**
     * A field can have another order than its type. The parser hands the one of the type down to all fields.
     */
    private void withByteOrder(Field field, Runnable generator) {
        Optional<String> order = field.getAttribute("byteOrder").map(MessageGenerator::unquote);
        Optional<String> typeOrder = (parent == null ? type : parent).getByteOrder().map(MessageGenerator::unquote);
        if (order.isEmpty() || order.equals(typeOrder)) {
            generator.run();
            return;
        }
        if (!(field instanceof NamedField)) {
            throw new GeneratorException("Byte order is supported for fields with a name only");
        }
        String previous = ((NamedField) field).getName() + "OuterByteOrder";
        out.line("ByteOrder " + previous + " = buffer.byteOrder();");
        out.line("buffer.byteOrder(ByteOrder." + order.get() + ");");
        generator.run();
        out.line("buffer.byteOrder(" + previous + ");");
    }

    private Optional<String> byteOrder() {
        // The order set by the parent applies to its cases
        return parent != null ? Optional.empty() : type.getByteOrder().map(term -> ((VariableLiteral) term).getName());
    }

    private void mismatch(String condition, String reason) {
        out.line("if (" + condition + ") {").line("throw ParseException.Reason." + reason + ".exception();").line("}");
    }

    static String fieldName(Field field) {
        return ((NamedField) field).getName();
    }

    private static String present(Field field) {
        return "has" + capitalize(fieldName(field));
    }

    private String caseSuffix(DiscriminatedComplexTypeDefinition option) {
        return caseSuffix(name, option);
    }

    static String caseSuffix(String type, DiscriminatedComplexTypeDefinition option) {
        return option.getName().startsWith(type) ? option.getName().substring(type.length()) : option.getName();
    }

    private String caseField(DiscriminatedComplexTypeDefinition option) {
        String suffix = caseSuffix(option);
        return Character.toLowerCase(suffix.charAt(0)) + suffix.substring(1) + "Case";
    }

    private String prepare(DiscriminatedComplexTypeDefinition option) {
        return "prepare" + capitalize(caseSuffix(option));
    }

    private String caseConstant(DiscriminatedComplexTypeDefinition option) {
        return constantName(caseSuffix(option));
    }

    static String constantName(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase();
    }

}
