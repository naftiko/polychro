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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Per-ruleset registry resolving a function name to its {@link RuleFunction}.
 *
 * <p>It layers two sources: the built-in functions (always available) and the custom functions
 * declared by the ruleset, the latter discovered via the {@link FunctionProvider} SPI. Custom
 * functions are resolved <em>with the ruleset context</em> ({@code functionsDir} and the declared
 * {@code functions} names) so a provider discovered through {@link ServiceLoader} — and therefore
 * instantiated with a no-arg constructor — can load the right scripts for this ruleset (issue #32,
 * Layer 1). A custom function may override a built-in of the same name.
 */
class FunctionRegistry {

    private static final Logger LOGGER = LoggerFactory.getLogger(FunctionRegistry.class);

    private final Map<String, RuleFunction> functions;

    private FunctionRegistry(Map<String, RuleFunction> functions) {
        this.functions = functions;
    }

    /**
     * Build a registry for a ruleset.
     *
     * @param functions  the ruleset's custom-functions.
     * @return a registry combining built-ins with the ruleset's custom functions
     */
    static FunctionRegistry forRuleset(List<Function> functions) {
        return forRuleset(functions, ServiceLoader.load(FunctionProvider.class));
    }

    /**
     * Build a registry for a ruleset whose {@code functionJars} brought providers of their own.
     * Their functions come last, so they override a built-in or a classpath function of the same
     * name, except a JavaScript one that the ruleset, or one it extends, declares in its
     * {@code functions}: unsandboxed Java never replaces it. When two jars have a function of the
     * same name, the last jar's is used.
     *
     * @param functions     the ruleset's custom functions
     * @param jarProviders  the providers of the ruleset's {@code functionJars} (see {@link FunctionJars})
     * @return a registry combining built-ins, the classpath's providers and the jars'
     */
    static FunctionRegistry withFunctionJars(List<Function> functions,
            List<FunctionProvider> jarProviders) {
        return forRuleset(functions, ServiceLoader.load(FunctionProvider.class), jarProviders);
    }

    /**
     * Build a registry for a ruleset from the given providers. Built-in providers
     * ({@link FunctionProvider#isBuiltin()}) are added first, so a custom function of the same
     * name wins over a built-in whatever order the providers come in.
     *
     * @param functions  the ruleset's custom-functions.
     * @param providers  the function providers, in the order {@link ServiceLoader} finds them
     * @return a registry combining built-ins with the ruleset's custom functions
     */
    static FunctionRegistry forRuleset(List<Function> functions, Iterable<FunctionProvider> providers) {
        return forRuleset(functions, providers, List.of());
    }

    private static FunctionRegistry forRuleset(List<Function> functions,
            Iterable<FunctionProvider> providers, List<FunctionProvider> jarProviders) {
        List<Function> declared = functions != null ? functions : List.of();
        Map<String, RuleFunction> resolved = new LinkedHashMap<>();
        for (String name : BuiltinFunctions.names()) {
            BuiltinFunctions.get(name).ifPresent(fn -> resolved.put(fn.name(), fn));
        }

        List<FunctionProvider> custom = new ArrayList<>();
        for (FunctionProvider provider : providers) {
            if (provider.isBuiltin()) {
                add(resolved, provider, declared);
            } else {
                custom.add(provider);
            }
        }
        for (FunctionProvider provider : custom) {
            add(resolved, provider, declared);
        }
        // A function declared in functions, by the ruleset or one it extends, keeps its name: a
        // jar's, which runs unsandboxed, doesn't replace it
        Set<String> declaredNames = new HashSet<>();
        declared.forEach(function -> declaredNames.add(function.functionName()));
        for (FunctionProvider provider : jarProviders) {
            for (RuleFunction function : provider.functions(declared)) {
                if (declaredNames.contains(function.name())) {
                    LOGGER.warn("The ruleset declares {} in its functions: the function of the same"
                            + " name of a function jar is not used", function.name());
                    continue;
                }
                RuleFunction replaced = resolved.put(function.name(), function);
                if (function instanceof FunctionJars.GuardedFunction last
                        && replaced instanceof FunctionJars.GuardedFunction first) {
                    LOGGER.warn("Two function jars have a function {}: the one of {} is used, not the"
                            + " one of {}", function.name(), last.jar(), first.jar());
                }
            }
        }
        return new FunctionRegistry(resolved);
    }

    /**
     * The names of the built-in functions: the core ones and those of the built-in providers
     * ({@link FunctionProvider#isBuiltin()}), such as {@code cel}.
     *
     * @param providers  the function providers, as {@link ServiceLoader} finds them
     * @return the names a ruleset's function replaces when it takes one of them
     */
    static Set<String> builtinNames(Iterable<FunctionProvider> providers) {
        Set<String> names = new LinkedHashSet<>(BuiltinFunctions.names());
        for (FunctionProvider provider : providers) {
            if (provider.isBuiltin()) {
                provider.functions(List.of()).forEach(function -> names.add(function.name()));
            }
        }
        return names;
    }

    private static void add(Map<String, RuleFunction> resolved, FunctionProvider provider,
            List<Function> declared) {
        for (RuleFunction function : provider.functions(declared)) {
            resolved.put(function.name(), function);
        }
    }

    /**
     * Look up a function by name.
     *
     * @param name the function name (case-sensitive)
     * @return the function, or empty if neither a built-in nor a declared custom function
     */
    Optional<RuleFunction> get(String name) {
        return Optional.ofNullable(functions.get(name));
    }
}
