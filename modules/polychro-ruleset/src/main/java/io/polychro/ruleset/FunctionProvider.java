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

import java.nio.file.Path;
import java.util.List;
import java.util.ServiceLoader;

/**
 * SPI for providing custom rule functions.
 * Implementations are discovered via {@link ServiceLoader}.
 *
 * <h2>Libraries a Java function shares with Polychro</h2>
 *
 * <p>A provider runs on the classpath of the Polychro CLI, so it uses the versions of the libraries
 * Polychro already ships rather than its own. They are managed in the parent pom
 * ({@code io.polychro:polychro-parent}):
 *
 * <ul>
 *   <li>Jackson 2 ({@code com.fasterxml.jackson}), the {@link com.fasterxml.jackson.databind.JsonNode}
 *       a {@link RuleFunction} receives;
 *   <li>Guava, in its {@code -jre} flavor ({@code guava.version});
 *   <li>protobuf-java ({@code protobuf.version}), 4.36 or later, as cel-java needs;
 *   <li>the cel-java compiler, {@code dev.cel:compiler} ({@code cel.version}), the same version
 *       as Ikanos, which the built-in {@code cel} function of {@code polychro-ruleset-cel} uses.
 * </ul>
 *
 * <p>Declare them with the {@code provided} scope, so the jar of a function does not bring a
 * second copy.
 */
public interface FunctionProvider {

    /**
     * Whether this provider's functions are built-ins, that Polychro itself ships.
     *
     * <p>A custom function overrides a built-in of the same name: the registry adds the functions
     * of built-in providers first, then those of the other providers, whatever order
     * {@link ServiceLoader} finds them in. A Java function jar keeps the default, {@code false}.
     *
     * @return {@code true} for a provider Polychro ships, {@code false} for a custom one
     */
    default boolean isBuiltin() {
        return false;
    }

    /**
     * @return the list of rule functions provided by this implementation
     * @deprecated superseded by {@link #functions(Path, List)}, which supplies the ruleset's
     *             {@code functionsDir} and declared function names so providers discovered via
     *             {@link ServiceLoader} (and thus instantiated with a no-arg constructor) can
     *             load functions on demand. Retained for providers that are pre-configured with
     *             their own source and ignore the ruleset context.
     */
    @Deprecated
    default List<RuleFunction> functions() {
        return List.of();
    }

    /**
     * Provide the rule functions declared by a ruleset.
     *
     * <p>Called once per ruleset with the ruleset's {@code functionsDir} (the directory holding
     * custom function source files) and the list of declared {@code functions} names. A provider
     * that has no functions to contribute for this ruleset returns an empty list. The default
     * implementation delegates to the deprecated {@link #functions()} so existing pre-configured
     * providers keep working.
     *
     * @param functionsDir   the ruleset's custom-functions directory, or {@code null} if undeclared
     * @param functionNames  the function names declared by the ruleset (never {@code null}). In a
     *                       ruleset composed through {@code extends}, a function of an extended
     *                       ruleset whose name is taken, or whose ruleset is extended with
     *                       {@code off}, can come as {@code name@<extends ref>}: its
     *                       declared name is the text before the first {@code @}, and the
     *                       {@link RuleFunction} returned for it must be named
     *                       {@code name@<extends ref>} as given, which is what the rules of that
     *                       ruleset call
     * @return the rule functions this provider contributes for the given ruleset
     */
    default List<RuleFunction> functions(Path functionsDir, List<String> functionNames) {
        return functions();
    }

    /**
     * Provide the rule functions declared by a ruleset.
     *
     * <p>The default implementation bridges to {@link #functions(Path, List)} — passing
     * {@code null} for the (now unused) {@code functionsDir} and the function names extracted
     * from {@code functions} — so a provider that only overrides the previous contract keeps
     * contributing functions unchanged. Only a provider that overrides none of the three
     * {@code functions} methods falls through to the deprecated {@link #functions()} default.
     * A {@code null} {@code functions} list is treated the same as an empty one.
     *
     * @param functions   the custom functions, or {@code null} if none were declared
     * @return the rule functions this provider contributes for the given ruleset
     */
    default List<RuleFunction> functions(List<Function> functions) {
        List<String> functionNames = functions == null
                ? List.of()
                : functions.stream().map(Function::functionName).toList();
        return functions(null, functionNames);
    }
}
