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

import io.polychro.ruleset.Function;
import io.polychro.ruleset.FunctionProvider;
import io.polychro.ruleset.RuleFunction;
import java.nio.file.Path;
import java.util.List;

/**
 * Contributes the {@code cel} function to every ruleset, as a built-in: a ruleset uses it without
 * declaring it. Discovered through {@link java.util.ServiceLoader} when this module is on the
 * classpath.
 *
 * <p>A custom function named {@code cel} overrides it, whatever order the providers are found in:
 * this provider is a built-in ({@link #isBuiltin()}), so the registry adds its function before
 * those of a Java function jar or of the ruleset's scripts. A ruleset that declares its own
 * {@code cel}, itself or through a ruleset it extends, gets no built-in {@code cel} at all.
 */
public class CelFunctionProvider implements FunctionProvider {

    @Override
    public boolean isBuiltin() {
        return true;
    }

    @Override
    public List<RuleFunction> functions(List<Function> functions) {
        return forRuleset(functions == null
                ? List.of()
                : functions.stream().map(Function::functionName).toList());
    }

    @Override
    public List<RuleFunction> functions(Path functionsDir, List<String> functionNames) {
        return forRuleset(functionNames == null ? List.of() : functionNames);
    }

    /** The {@code cel} function, unless the ruleset declares a function of that name. */
    static List<RuleFunction> forRuleset(List<String> declared) {
        return declared.contains(CelFunction.NAME) ? List.of() : List.of(new CelFunction());
    }
}
