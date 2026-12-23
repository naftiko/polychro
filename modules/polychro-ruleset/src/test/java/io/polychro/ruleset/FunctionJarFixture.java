/**
 * Copyright 2026 Naftiko
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */
package io.polychro.ruleset;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.core.TreeNode;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * Builds function jars for tests, compiled from source when the test runs, so that no binary is
 * kept in the repository. Each provider is {@code demo.<ClassName>} and gives one function.
 */
final class FunctionJarFixture {

    /** The body of an evaluate that reports a value containing TODO. */
    static final String REPORTS_TODO = """
            return node != null && node.asText().contains("TODO")
                    ? List.of("Remove the TODO") : List.of();
            """;

    private FunctionJarFixture() {
    }

    /** A jar whose {@code demo.NoTodoProvider} gives a {@code no-todo} function. */
    static Path noTodoJar(Path dir) throws IOException {
        return jar(dir, "no-todo.jar", provider("NoTodoProvider", "no-todo", REPORTS_TODO),
                "NoTodoProvider", true, false);
    }

    /** The source of {@code demo.<className>}, giving one function with the given evaluate body. */
    static String provider(String className, String functionName, String evaluateBody) {
        return providerWithFunctions(className, """
                return List.of(new RuleFunction() {
                    @Override
                    public String name() {
                        return "%s";
                    }

                    @Override
                    public List<String> evaluate(JsonNode node, Map<String, Object> options) {
                        %s
                    }
                });
                """.formatted(functionName, evaluateBody));
    }

    /** The source of {@code demo.<className>}, whose functions() has the given body. */
    static String providerWithFunctions(String className, String functionsBody) {
        return """
                package demo;

                import com.fasterxml.jackson.databind.JsonNode;
                import io.polychro.ruleset.Function;
                import io.polychro.ruleset.FunctionProvider;
                import io.polychro.ruleset.RuleFunction;
                import java.util.List;
                import java.util.Map;

                public class %s implements FunctionProvider {
                    @Override
                    public List<RuleFunction> functions(List<Function> functions) {
                        %s
                    }
                }
                """.formatted(className, functionsBody);
    }

    /**
     * A jar holding {@code demo.<className>} compiled from {@code source}, declared as a
     * {@link FunctionProvider} when {@code declared}, with a class file of a Java newer than any
     * runtime when {@code newerJava}.
     */
    static Path jar(Path dir, String name, String source, String className, boolean declared,
            boolean newerJava) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null, "a JDK compiles the test jars, not a JRE");
        Path sources = Files.createDirectories(dir.resolve(name + "-src/demo"));
        Path classes = Files.createDirectories(dir.resolve(name + "-classes"));
        Path file = Files.writeString(sources.resolve(className + ".java"), source);
        String classpath = String.join(File.pathSeparator, location(FunctionProvider.class),
                location(JsonNode.class), location(TreeNode.class));
        int status = compiler.run(null, null, null, "-cp", classpath, "-d", classes.toString(),
                file.toString());
        if (status != 0) {
            throw new IllegalStateException("The test provider does not compile");
        }
        Path jar = dir.resolve(name);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar));
                Stream<Path> compiled = Files.walk(classes)) {
            for (Path classFile : compiled.filter(Files::isRegularFile).toList()) {
                byte[] bytes = Files.readAllBytes(classFile);
                if (newerJava) {
                    bytes[6] = 0; // major version, bytes 6 and 7 of a class file: 120 is Java 76
                    bytes[7] = 120;
                }
                put(out, classes.relativize(classFile).toString().replace(File.separatorChar, '/'),
                        bytes);
            }
            if (declared) {
                put(out, "META-INF/services/" + FunctionProvider.class.getName(),
                        ("demo." + className + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }
        return jar;
    }

    private static void put(JarOutputStream out, String entry, byte[] bytes) throws IOException {
        out.putNextEntry(new JarEntry(entry));
        out.write(bytes);
        out.closeEntry();
    }

    private static String location(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
