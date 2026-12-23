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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;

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
     * name, except one the ruleset declares in its own {@code functions}.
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
        // A function the ruleset declares itself keeps its name: a jar, which may come from a
        // ruleset it extends, doesn't replace it
        Set<String> declaredNames = new HashSet<>();
        declared.forEach(function -> declaredNames.add(function.functionName()));
        for (FunctionProvider provider : jarProviders) {
            for (RuleFunction function : provider.functions(declared)) {
                if (!declaredNames.contains(function.name())) {
                    resolved.put(function.name(), function);
                }
            }
        }
        return new FunctionRegistry(resolved);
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
