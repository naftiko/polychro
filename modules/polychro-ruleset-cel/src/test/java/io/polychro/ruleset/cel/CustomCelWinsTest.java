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
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.polychro.ruleset.RulesetValidatorFactory;
import io.polychro.spi.Diagnostic;
import io.polychro.spi.Document;
import io.polychro.spi.ValidatorConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A custom {@code cel} always wins over the built-in, wherever it comes from: a Java jar found on
 * the classpath, or a parent ruleset the ruleset extends.
 */
class CustomCelWinsTest {

    private static final Path FIXTURES = Path.of("src/test/resources/fixtures/cel");

    /** Lints the two guards of violation-parse.yml: a custom cel reports once for each. */
    private static List<String> messages(ValidatorConfig config) throws IOException {
        Document document = Document.fromString(
                Files.readString(FIXTURES.resolve("violation-parse.yml")), "yaml");
        return new RulesetValidatorFactory().create(config).validate(document).stream()
                .map(Diagnostic::message)
                .toList();
    }

    private static ValidatorConfig rulesetFile(String name) {
        return new ValidatorConfig(Map.of("rulesetPath",
                FIXTURES.resolve("inherit").resolve(name).toAbsolutePath().toString()));
    }

    @Test
    void aJavaJarCelShouldWinOverTheBuiltIn() throws IOException {
        String ruleset = Files.readString(FIXTURES.resolve("guards-ruleset.yml"));
        JarCelProvider.enabled = true;
        try {
            assertEquals(List.of(JarCelProvider.MESSAGE, JarCelProvider.MESSAGE),
                    messages(new ValidatorConfig(Map.of("rulesetContent", ruleset))));
        } finally {
            JarCelProvider.enabled = false;
        }
    }

    @Test
    void aRulesetsOwnCelShouldWinOverTheBuiltIn() throws IOException {
        assertEquals(List.of(ScriptCelProvider.MESSAGE, ScriptCelProvider.MESSAGE), messages(rulesetFile("parent.yml")));
    }

    @Test
    void aParentRulesetsOwnCelShouldStillWinInTheChild() throws IOException {
        List<String> messages = messages(rulesetFile("child.yml"));

        assertEquals(List.of(ScriptCelProvider.MESSAGE, ScriptCelProvider.MESSAGE), messages);
        assertFalse(messages.stream().anyMatch(m -> m.startsWith("Invalid CEL expression")));
    }

    @Test
    void aChildRuleShouldCallTheParentRulesetsOwnCel() throws IOException {
        List<String> messages = messages(rulesetFile("child-rule.yml"));

        // The parent's rule and the child's both run the parent's cel on each of the two guards.
        assertEquals(List.of(ScriptCelProvider.MESSAGE, ScriptCelProvider.MESSAGE,
                ScriptCelProvider.MESSAGE, ScriptCelProvider.MESSAGE), messages);
    }
}
