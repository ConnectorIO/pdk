// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import org.connectorio.pdk.buffer.ByteSlice;
import org.connectorio.pdk.buffer.Message;
import org.connectorio.pdk.buffer.ReusableList;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.connectorio.pdk.codegen.Expressions.capitalize;

/**
 * Converts messages to XML and back by introspection of generated classes. Only their public methods are used, so
 * messages are built the same way as by an application.
 */
final class MessageMapper {

    private final Set<String> visited = new TreeSet<>();

    /**
     * Sets all fields given by the element.
     */
    void read(Element element, Object target) {
        for (Element child : children(element)) {
            String name = child.getLocalName();
            String suffix = capitalize(name);
            Method create = find(target.getClass(), "create" + suffix, 0);
            Method set = find(target.getClass(), "set" + suffix, 1);
            Method get = find(target.getClass(), "get" + suffix, 0);
            if (name.equals(suffix)) {
                read(child, invoke(require(find(target.getClass(), "select" + suffix, 0), target, name), target));
            } else if (create != null) {
                read(child, invoke(create, target));
            } else if (set != null) {
                invoke(set, target, value(child.getTextContent().trim(), set.getParameterTypes()[0]));
            } else {
                Object value = invoke(require(get, target, name), target);
                if (value instanceof ByteSlice) {
                    byte[] data = hex(child.getTextContent());
                    ((ByteSlice) value).set(data, 0, data.length);
                } else if (value instanceof ReusableList) {
                    read(child, ((ReusableList<?>) value).add());
                } else if (value instanceof Message) {
                    read(child, value);
                } else {
                    throw new IllegalArgumentException(name + " of " + target.getClass().getSimpleName() + " can't be set");
                }
            }
        }
    }

    /**
     * Appends all fields which can be set to the element.
     *
     * @param path path of the type within the schema
     */
    void write(Object source, Element target, String path) {
        visited.add(path);
        boolean cases = false;
        // The order is the one of mspec. If it was not, the comparison with a valid document would fail.
        for (Field field : source.getClass().getDeclaredFields()) {
            String name = field.getName();
            String suffix = capitalize(name);
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            cases |= name.equals("currentCase");
            Method get = find(source.getClass(), (field.getType() == boolean.class ? "is" : "get") + suffix, 0);
            if (get == null) {
                continue;
            }
            Method has = find(source.getClass(), "has" + suffix, 0);
            boolean settable = find(source.getClass(), "set" + suffix, 1) != null;
            if (has != null && !(boolean) invoke(has, source)) {
                continue;
            }
            Object value = invoke(get, source);
            if (value instanceof ReusableList) {
                ReusableList<?> list = (ReusableList<?>) value;
                for (int i = 0; i < list.size(); i++) {
                    writeType(list.get(i), append(target, name, path));
                }
            } else if (value instanceof ByteSlice) {
                append(target, name, path).setTextContent(((ByteSlice) value).toHexString());
            } else if (value instanceof Message) {
                writeType(value, append(target, name, path));
            } else if (settable) {
                if (value == null) {
                    throw new IllegalArgumentException(name + " of " + source.getClass().getSimpleName() + " is not set");
                }
                append(target, name, path).setTextContent(value instanceof Enum ? ((Enum<?>) value).name() : value.toString());
            }
        }
        if (cases) {
            writeCase(source, target, path);
        }
    }

    private void writeCase(Object source, Element target, String path) {
        for (Method select : source.getClass().getMethods()) {
            if (select.getName().startsWith("select")) {
                String suffix = select.getName().substring("select".length());
                Object value = invoke(find(source.getClass(), "get" + suffix, 0), source);
                if (value != null) {
                    write(value, append(target, suffix, path), path + "/" + suffix);
                    return;
                }
            }
        }
        throw new IllegalArgumentException("No case of " + source.getClass().getSimpleName() + " is selected");
    }

    private void writeType(Object source, Element target) {
        write(source, target, source.getClass().getSimpleName());
    }

    /**
     * @return paths of all types, cases and fields written so far, for example MBusUserData/NoHeader/data.
     */
    Set<String> visited() {
        return visited;
    }

    private Element append(Element parent, String name, String path) {
        visited.add(path + "/" + name);
        Document document = parent.getOwnerDocument();
        return (Element) parent.appendChild(document.createElementNS(parent.getNamespaceURI(), name));
    }

    static List<Element> children(Element element) {
        List<Element> result = new ArrayList<>();
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                result.add((Element) node);
            }
        }
        return result;
    }

    static byte[] hex(String text) {
        String digits = text.replaceAll("\\s", "");
        byte[] result = new byte[digits.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(digits.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }

    private static Object value(String text, Class<?> type) {
        if (type == boolean.class) {
            return text.equals("true") || text.equals("1");
        } else if (type == int.class) {
            return Integer.valueOf(text);
        } else if (type == long.class) {
            return Long.valueOf(text);
        } else if (type == float.class) {
            return Float.valueOf(text);
        } else if (type == double.class) {
            return Double.valueOf(text);
        }
        for (Object constant : type.getEnumConstants()) {
            if (((Enum<?>) constant).name().equals(text)) {
                return constant;
            }
        }
        throw new IllegalArgumentException("Unknown " + type.getSimpleName() + " " + text);
    }

    private static Method find(Class<?> type, String name, int parameters) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameters) {
                return method;
            }
        }
        return null;
    }

    private static Method require(Method method, Object target, String name) {
        if (method == null) {
            throw new IllegalArgumentException(target.getClass().getSimpleName() + " has no " + name);
        }
        return method;
    }

    private static Object invoke(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(method + " failed", e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

}
