// SPDX-License-Identifier: Apache-2.0
package org.connectorio.pdk.codegen;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Command line of the generator.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 4) {
            System.err.println("Usage: <output directory> <package> <class with static functions> <mspec file>...");
            System.exit(2);
        }
        List<Path> files = new ArrayList<>();
        for (int i = 3; i < args.length; i++) {
            files.add(Path.of(args[i]));
        }
        JavaGenerator generator = new JavaGenerator(args[1], args[2]);
        int count = generator.write(generator.generate(files), Path.of(args[0]));
        System.out.println("Generated " + count + " classes in " + args[0]);
    }

}
