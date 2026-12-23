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
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionRegistryTest {

    @Test
    void shouldResolveBuiltinFunctions() {
        FunctionRegistry registry = FunctionRegistry.forRuleset(List.of());
        assertTrue(registry.get("truthy").isPresent());
        assertTrue(registry.get("pattern").isPresent());
    }

    @Test
    void shouldDiscoverCustomFunctionsViaServiceLoader() {
        FunctionRegistry registry = FunctionRegistry.forRuleset(List.of());
        Optional<RuleFunction> fn = registry.get("testCustomFunction");
        assertTrue(fn.isPresent());
    }

    @Test
    void shouldTreatNullFunctionNamesAsEmpty() {
        // Exercises the null-guard on the declared function names.
        FunctionRegistry registry = FunctionRegistry.forRuleset(null);
        assertTrue(registry.get("truthy").isPresent());
    }

    @Test
    void shouldReturnEmptyForUnknownFunction() {
        FunctionRegistry registry = FunctionRegistry.forRuleset(List.of());
        assertFalse(registry.get("nonexistent").isPresent());
    }

    /** A provider giving one function named {@code shared} that reports {@code message}. */
    private static FunctionProvider provider(boolean builtin, String message) {
        return new FunctionProvider() {
            @Override
            public boolean isBuiltin() {
                return builtin;
            }

            @Override
            public List<RuleFunction> functions(Path functionsDir, List<String> functionNames) {
                return List.of(new RuleFunction() {
                    @Override
                    public String name() {
                        return "shared";
                    }

                    @Override
                    public List<String> evaluate(JsonNode targetNode, Map<String, Object> options) {
                        return List.of(message);
                    }
                });
            }
        };
    }

    private static List<String> sharedResult(List<FunctionProvider> providers) {
        return FunctionRegistry.forRuleset(List.of(), providers).get("shared").orElseThrow()
                .evaluate(null, Map.of());
    }

    @Test
    void aCustomFunctionShouldWinOverABuiltInFoundAfterIt() {
        assertEquals(List.of("custom"),
                sharedResult(List.of(provider(false, "custom"), provider(true, "built-in"))));
    }

    @Test
    void aCustomFunctionShouldWinOverABuiltInFoundBeforeIt() {
        assertEquals(List.of("custom"),
                sharedResult(List.of(provider(true, "built-in"), provider(false, "custom"))));
    }

    @Test
    void aProviderShouldNotBeBuiltInByDefault() {
        assertFalse(new FunctionProvider() {
        }.isBuiltin());
    }

    @Test
    @SuppressWarnings("deprecation") // intentionally exercises the deprecated functions() default
    void functionProviderDefaultsToNoFunctions() {
        // A provider that implements neither method relies on the deprecated default functions()
        // (and the context-aware default delegating to it), contributing nothing.
        FunctionProvider bare = new FunctionProvider() {
        };
        assertTrue(bare.functions().isEmpty());
        assertTrue(bare.functions(null, List.of()).isEmpty());
    }
}
