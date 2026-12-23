// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

/**
 * The mspec is invalid or uses something the generator does not support.
 */
public class GeneratorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GeneratorException(String message) {
        super(message);
    }

    public GeneratorException(String message, Throwable cause) {
        super(message, cause);
    }

}
