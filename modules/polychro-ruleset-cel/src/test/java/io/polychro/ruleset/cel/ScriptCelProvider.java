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

import com.fasterxml.jackson.databind.JsonNode;
import io.polychro.ruleset.FunctionProvider;
import io.polychro.ruleset.RuleFunction;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Stands for the script provider ({@code polychro-ruleset-polyglot}): it gives a {@code cel}
 * function only to a ruleset that lists {@code cel} in its {@code functions}.
 */
public class ScriptCelProvider implements FunctionProvider {

    static final String MESSAGE = "the ruleset's own cel ran";

    @Override
    public List<RuleFunction> functions(Path functionsDir, List<String> functionNames) {
        return functionNames != null && functionNames.contains("cel")
                ? List.of(new Marker())
                : List.of();
    }

    private static final class Marker implements RuleFunction {
        @Override
        public String name() {
            return "cel";
        }

        @Override
        public List<String> evaluate(JsonNode targetNode, Map<String, Object> options) {
            return List.of(MESSAGE);
        }
    }
}
