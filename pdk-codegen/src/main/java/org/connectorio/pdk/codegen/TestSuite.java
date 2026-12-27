// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.Message;
import org.connectorio.pdk.buffer.ReadBuffer;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Verifies generated classes with messages given in both forms, as bytes and as XML. The structure of XML files is
 * defined by testsuite.xsd, the one of messages by the output of {@link SchemaGenerator}.
 *
 * <p>Bytes are parsed and compared with the XML, and a message is built from the XML and compared with the bytes. Both
 * are needed: a mistake made when reading as well as when writing would remain unnoticed otherwise.</p>
 */
public final class TestSuite {

    private static final String SCHEMA_NAMESPACE = XMLConstants.W3C_XML_SCHEMA_NS_URI;

    private final MessageMapper mapper = new MessageMapper();
    private final String packageName;
    private final ClassLoader loader;
    private final Path protocolSchema;
    private final Schema schema;

    /**
     * @param packageName package of the generated classes
     * @param protocolSchema output of {@link SchemaGenerator}
     */
    public TestSuite(String packageName, ClassLoader loader, Path protocolSchema) throws SAXException {
        this.packageName = packageName;
        this.loader = loader;
        this.protocolSchema = protocolSchema;
        SchemaFactory factory = SchemaFactory.newInstance(SCHEMA_NAMESPACE);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        schema = factory.newSchema(new Source[]{
            new StreamSource(TestSuite.class.getResource("testsuite.xsd").toString()),
            new StreamSource(protocolSchema.toUri().toString())});
    }

    /**
     * Reads test cases of a file, they are not run yet.
     *
     * @throws SAXException if the file does not match the schemas
     */
    public List<TestCase> load(Path file) throws IOException, SAXException {
        List<TestCase> result = new ArrayList<>();
        for (Element element : MessageMapper.children(parse(file, schema).getDocumentElement())) {
            result.add(new TestCase(element));
        }
        return result;
    }

    /**
     * @return types, cases and fields of the schema which were not part of any test case run so far.
     */
    public Set<String> getUntested() throws IOException, SAXException {
        Set<String> result = new TreeSet<>();
        NodeList types = parse(protocolSchema, null).getElementsByTagNameNS(SCHEMA_NAMESPACE, "complexType");
        for (int i = 0; i < types.getLength(); i++) {
            Element type = (Element) types.item(i);
            if (type.hasAttribute("name")) {
                collect(type, type.getAttribute("name"), result);
            }
        }
        result.removeAll(mapper.visited());
        return result;
    }

    private static void collect(Element element, String path, Set<String> result) {
        for (Element child : MessageMapper.children(element)) {
            String childPath = path;
            if (child.getLocalName().equals("element")) {
                childPath += "/" + child.getAttribute("name");
                result.add(childPath);
            }
            collect(child, childPath, result);
        }
    }

    private static Document parse(Path file, Schema schema) throws IOException, SAXException {
        DocumentBuilder builder = builder(schema);
        builder.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) throws SAXException {
                throw describe(exception);
            }

            @Override
            public void error(SAXParseException exception) throws SAXException {
                throw describe(exception);
            }

            @Override
            public void fatalError(SAXParseException exception) throws SAXException {
                throw describe(exception);
            }

            private SAXException describe(SAXParseException exception) {
                return new SAXException(file + ", line " + exception.getLineNumber() + ": " + exception.getMessage(), exception);
            }
        });
        return builder.parse(file.toFile());
    }

    private static DocumentBuilder builder(Schema schema) {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setSchema(schema);
        try {
            // There are neither DTDs nor external entities without it
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder();
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A message as bytes and as XML.
     */
    public final class TestCase {

        private final String name;
        private final String argument;
        private final byte[] data;
        private final Element message;
        private final Element content;

        private TestCase(Element element) {
            List<Element> children = MessageMapper.children(element);
            name = element.getAttribute("name");
            argument = element.getAttribute("argument");
            data = MessageMapper.hex(children.get(0).getTextContent());
            message = children.get(1);
            content = children.size() > 2 ? children.get(2) : null;
        }

        public String getName() {
            return name;
        }

        /**
         * @throws AssertionError if bytes and XML do not match
         */
        public void run() {
            verify(message, argument, data);
            if (content != null) {
                Element type = MessageMapper.children(content).get(0);
                byte[] part = build(type).toByteArray();
                if (!containsBytes(message, new ByteSlice(part).toHexString())) {
                    throw new AssertionError(name + ": the message has no field with the bytes of its content, " + new ByteSlice(part).toHexString());
                }
                verify(type, content.getAttribute("argument"), part);
            }
        }

        private void verify(Element expected, String argument, byte[] data) {
            Message parsed = parseMessage(expected, argument, data);
            Element actual = builder(null).newDocument().createElementNS(expected.getNamespaceURI(), expected.getLocalName());
            mapper.write(parsed, actual, expected.getLocalName());
            String difference = compare(expected, actual, expected.getLocalName());
            if (difference != null) {
                throw new AssertionError(name + ": parsed message differs from XML at " + difference + "\nParsed message:\n" + print(actual, ""));
            }
            verifyBytes("message built from XML", data, build(expected));
            verifyBytes("parsed message", data, parsed);
        }

        private void verifyBytes(String description, byte[] expected, Message message) {
            String expectedText = new ByteSlice(expected).toHexString();
            String actualText = new ByteSlice(message.toByteArray()).toHexString();
            if (!expectedText.equals(actualText)) {
                throw new AssertionError(name + ": bytes of the " + description + " differ\nExpected: " + expectedText + "\nActual:   " + actualText);
            }
            if (message.lengthInBytes() != expected.length) {
                throw new AssertionError(name + ": length of the " + description + " is " + message.lengthInBytes() + " instead of " + expected.length);
            }
        }

        private Message build(Element element) {
            Message result = create(element);
            mapper.read(element, result);
            return result;
        }

        private Message create(Element element) {
            try {
                return (Message) loader.loadClass(packageName + "." + element.getLocalName()).getConstructor().newInstance();
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(name + ": unable to create " + element.getLocalName(), e);
            }
        }

        private Message parseMessage(Element type, String argument, byte[] data) {
            Message result = create(type);
            ReadBuffer buffer = new ReadBuffer(data);
            try {
                for (Method method : result.getClass().getMethods()) {
                    if (method.getName().equals("parse")) {
                        if (method.getParameterCount() > 2 || method.getParameterCount() == 1 && !argument.isEmpty()) {
                            throw new AssertionError(name + ": attribute argument does not match the arguments of " + type.getLocalName());
                        }
                        if (method.getParameterCount() == 1) {
                            method.invoke(result, buffer);
                        } else {
                            method.invoke(result, buffer, argument.isEmpty() ? data.length : Integer.parseInt(argument));
                        }
                    }
                }
            } catch (InvocationTargetException e) {
                throw new AssertionError(name + ": " + type.getLocalName() + " can't be parsed: " + e.getCause(), e.getCause());
            } catch (IllegalAccessException e) {
                throw new AssertionError(name, e);
            }
            if (buffer.remainingBits() != 0) {
                throw new AssertionError(name + ": " + buffer.remainingBits() + " bits remain after " + type.getLocalName());
            }
            return result;
        }

        @Override
        public String toString() {
            return name;
        }

    }

    /**
     * @return description of the first difference, null if there is none.
     */
    private static String compare(Element expected, Element actual, String path) {
        List<Element> expectedChildren = MessageMapper.children(expected);
        List<Element> actualChildren = MessageMapper.children(actual);
        for (int i = 0; i < Math.max(expectedChildren.size(), actualChildren.size()); i++) {
            String expectedName = i < expectedChildren.size() ? expectedChildren.get(i).getLocalName() : "nothing";
            String actualName = i < actualChildren.size() ? actualChildren.get(i).getLocalName() : "nothing";
            if (!expectedName.equals(actualName)) {
                return path + ": expected " + expectedName + ", got " + actualName;
            }
            String difference = compare(expectedChildren.get(i), actualChildren.get(i), path + "/" + expectedName);
            if (difference != null) {
                return difference;
            }
        }
        if (expectedChildren.isEmpty()) {
            String expectedText = normalize(expected);
            String actualText = normalize(actual);
            if (!expectedText.equals(actualText)) {
                return path + ": expected " + expectedText + ", got " + actualText;
            }
        }
        return null;
    }

    private static String normalize(Element element) {
        String text = element.getTextContent().trim();
        // Hexadecimal digits in lower case, there is no other text with a difference in case only
        return text.toUpperCase();
    }

    private static boolean containsBytes(Element element, String text) {
        List<Element> children = MessageMapper.children(element);
        return children.isEmpty() ? normalize(element).equals(text) : children.stream().anyMatch(child -> containsBytes(child, text));
    }

    private static String print(Element element, String indent) {
        List<Element> children = MessageMapper.children(element);
        String name = element.getLocalName();
        if (children.isEmpty()) {
            String text = element.getTextContent();
            return indent + (text.isEmpty() ? "<" + name + "/>\n" : "<" + name + ">" + text + "</" + name + ">\n");
        }
        StringBuilder result = new StringBuilder(indent).append('<').append(name).append(">\n");
        children.forEach(child -> result.append(print(child, indent + "  ")));
        return result.append(indent).append("</").append(name).append(">\n").toString();
    }

}
