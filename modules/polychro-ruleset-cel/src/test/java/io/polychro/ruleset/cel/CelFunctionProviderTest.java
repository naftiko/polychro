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
package io.polychro.ruleset.cel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.polychro.ruleset.Function;
import io.polychro.ruleset.FunctionProvider;
import io.polychro.ruleset.RuleFunction;
import java.util.List;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

class CelFunctionProviderTest {

    private static List<String> names(List<RuleFunction> functions) {
        return functions.stream().map(RuleFunction::name).toList();
    }

    @Test
    void functionsShouldGiveTheCelFunctionToARulesetThatDeclaresNone() {
        assertEquals(List.of("cel"), names(new CelFunctionProvider().functions(List.of())));
    }

    @Test
    void functionsShouldGiveTheCelFunctionWhenAskedWithADirectory() {
        assertEquals(List.of("cel"), names(new CelFunctionProvider().functions(null, List.of())));
    }

    @Test
    void functionsShouldGiveTheCelFunctionWhenTheRulesetDeclaresNothing() {
        assertEquals(List.of("cel"), names(new CelFunctionProvider().functions((List<Function>) null)));
        assertEquals(List.of("cel"), names(new CelFunctionProvider().functions(null, null)));
    }

    @Test
    void functionsShouldLeaveCelToARulesetThatDeclaresItsOwn() {
        assertEquals(List.of(), new CelFunctionProvider()
                .functions(List.of(new Function("cel.js", "cel", "export default () => [];"))));
    }

    @Test
    void functionsShouldLeaveCelToARulesetThatDeclaresItsOwnWhenAskedWithADirectory() {
        assertEquals(List.of(), new CelFunctionProvider().functions(null, List.of("cel")));
    }

    @Test
    void serviceLoaderShouldFindTheProvider() {
        assertTrue(ServiceLoader.load(FunctionProvider.class).stream()
                .anyMatch(provider -> provider.type() == CelFunctionProvider.class));
    }
}
