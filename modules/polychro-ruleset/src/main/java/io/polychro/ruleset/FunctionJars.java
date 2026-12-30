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

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.jar.JarFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the {@link FunctionProvider}s of the jars a ruleset declares in {@code functionJars}.
 *
 * <p>The code of such a jar runs with the rights of whoever runs Polychro: unlike a JavaScript
 * function, it is not sandboxed. So the jars load only when the caller allows them, with the
 * {@code allowFunctionJars} option of the ruleset validator ({@code --allow-function-jars} on the
 * CLI). A {@code .polychro.yml} can't allow them: whoever controls a repository controls that
 * file too.
 *
 * <p>Each jar gets a class loader of its own, so two jars may hold classes of the same name. Its
 * parent is the loader of Polychro: a jar uses Polychro's own Jackson, Guava, protobuf and
 * cel-java, and the JDK modules of the runtime Polychro ships with. The loader stays open
 * until the JVM exits, as the jar's functions may load a class at any time; it is closed at once
 * when the jar does not load.
 *
 * <p>A failure of a jar's code, when it loads or when one of its functions runs, is reported as a
 * {@link FunctionJarException} that names the jar, Java errors such as a missing class included.
 */
final class FunctionJars {

    private static final Logger LOGGER = LoggerFactory.getLogger(FunctionJars.class);

    private FunctionJars() {
    }

    /**
     * The providers of the given jars, each one guarded so that a failure names its jar.
     *
     * @param jars    the absolute paths of the jars the ruleset declares
     * @param allowed whether the caller allows the ruleset to load Java code
     * @return the providers the jars declare, none when there is no jar
     * @throws RulesetParseException when there are jars and they are not allowed, or when a jar is
     *                               missing, isn't a jar, or declares no provider
     * @throws FunctionJarException  when a provider of a jar does not load
     */
    static List<FunctionProvider> load(List<Path> jars, boolean allowed) {
        if (jars.isEmpty()) {
            return List.of();
        }
        if (!allowed) {
            throw new RulesetParseException("The ruleset declares functionJars " + jars
                    + ": Java code that runs unsandboxed. Load them with --allow-function-jars, or"
                    + " allowFunctionJars: true in the ruleset validator's config when calling"
                    + " Polychro from code. A config file can't allow them");
        }
        List<FunctionProvider> providers = new ArrayList<>();
        for (Path jar : new LinkedHashSet<>(jars)) {
            LOGGER.warn("Loading unsandboxed Java rule functions from {}", jar);
            providers.addAll(load(jar));
        }
        return providers;
    }

    /** The providers of one jar, in a class loader of its own. */
    static List<FunctionProvider> load(Path jar) {
        return load(jar, new URLClassLoader("ruleset-function-jar", new URL[] {url(jar)},
                FunctionJars.class.getClassLoader()));
    }

    /** The providers of one jar, whose loader is closed when they don't load. */
    static List<FunctionProvider> load(Path jar, URLClassLoader loader) {
        try {
            return providers(jar, loader);
        } catch (FunctionJarException | RulesetParseException e) {
            try {
                loader.close();
            } catch (IOException closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    private static List<FunctionProvider> providers(Path jar, URLClassLoader loader) {
        List<FunctionProvider> providers = new ArrayList<>();
        List<String> shadowed = new ArrayList<>();
        try {
            ServiceLoader.load(FunctionProvider.class, loader).stream().forEach(provider -> {
                Class<?> type = provider.type();
                // The parent's providers are found too: keep only the jar's own
                if (type.getClassLoader() == loader) {
                    providers.add(new Guarded(jar, provider.get()));
                } else if (loader.findResource(type.getName().replace('.', '/') + ".class") != null) {
                    shadowed.add(type.getName());
                }
            });
        } catch (ServiceConfigurationError | LinkageError e) {
            throw new FunctionJarException(jar, "a FunctionProvider does not load", e);
        }
        if (providers.isEmpty() && !shadowed.isEmpty()) {
            throw new RulesetParseException("functionJars: " + jar + ": Polychro has a class of the"
                    + " same name as " + String.join(", ", shadowed) + ", and uses its own: give the"
                    + " jar's provider another name");
        }
        if (providers.isEmpty()) {
            throw new RulesetParseException("functionJars: " + jar + " declares no FunctionProvider:"
                    + " a jar lists its providers in META-INF/services/"
                    + FunctionProvider.class.getName());
        }
        return List.copyOf(providers);
    }

    /** The URL of a jar, once it is known to exist and to be a jar. */
    static URL url(Path jar) {
        if (!Files.isRegularFile(jar)) {
            throw new RulesetParseException("functionJars: no such file: " + jar);
        }
        try (JarFile ignored = new JarFile(jar.toFile())) {
            return jar.toUri().toURL();
        } catch (IOException e) {
            throw new RulesetParseException("functionJars: " + jar + " is not a jar: "
                    + e.getMessage());
        }
    }

    /** A jar's provider, whose failures and those of its functions name the jar. */
    record Guarded(Path jar, FunctionProvider provider) implements FunctionProvider {

        @Override
        public List<RuleFunction> functions(List<Function> functions) {
            List<RuleFunction> provided;
            try {
                provided = provider.functions(functions);
            } catch (RuntimeException | LinkageError e) {
                throw new FunctionJarException(jar, provider.getClass().getName() + " fails", e);
            }
            return provided.stream()
                    .map(function -> (RuleFunction) new GuardedFunction(jar, function))
                    .toList();
        }
    }

    /** A jar's function, whose failures name the jar. */
    record GuardedFunction(Path jar, RuleFunction function) implements RuleFunction {

        @Override
        public String name() {
            return function.name();
        }

        @Override
        public List<String> evaluate(JsonNode targetNode, Map<String, Object> options) {
            try {
                return function.evaluate(targetNode, options);
            } catch (RuntimeException | LinkageError e) {
                throw failure(e);
            }
        }

        @Override
        public List<Violation> evaluateViolations(JsonNode targetNode, Map<String, Object> options) {
            try {
                return function.evaluateViolations(targetNode, options);
            } catch (RuntimeException | LinkageError e) {
                throw failure(e);
            }
        }

        private FunctionJarException failure(Throwable e) {
            return new FunctionJarException(jar, "function " + function.name() + " fails", e);
        }
    }
}
