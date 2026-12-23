// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.buffer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * List which keeps its elements when it is cleared, so they are used again. It grows up to the largest size ever needed.
 */
public final class ReusableList<T> {

    private final Supplier<T> factory;
    private final List<T> elements = new ArrayList<>();
    private int size;

    public ReusableList(Supplier<T> factory) {
        this.factory = factory;
    }

    /**
     * @return an element to be filled in, it still has its previous content.
     */
    public T add() {
        if (size == elements.size()) {
            elements.add(factory.get());
        }
        return elements.get(size++);
    }

    public T get(int index) {
        if (index >= size) {
            throw new IndexOutOfBoundsException("index " + index + " of " + size);
        }
        return elements.get(index);
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public void clear() {
        size = 0;
    }

    @Override
    public String toString() {
        return elements.subList(0, size).toString();
    }

}
