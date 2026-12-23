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
 * A ruleset uses {@code cel} without declaring it, through the public validator API: the
 * function is found on the classpath, as {@code polychro lint} finds it.
 */
class CelRulesetEndToEndTest {

    private static final Path FIXTURES = Path.of("src/test/resources/fixtures/cel");

    private static List<Diagnostic> lint(String fixture) throws IOException {
        String ruleset = Files.readString(FIXTURES.resolve("guards-ruleset.yml"));
        return new RulesetValidatorFactory()
                .create(new ValidatorConfig(Map.of("rulesetContent", ruleset)))
                .validate(Document.fromString(Files.readString(FIXTURES.resolve(fixture)), "yaml"));
    }

    @Test
    void aRulesetShouldUseCelWithoutDeclaringIt() throws IOException {
        assertEquals(List.of(), lint("compliant.yml"));
    }

    @Test
    void aGuardThatDoesNotParseShouldGiveOneDiagnosticAtItsPath() throws IOException {
        List<Diagnostic> diagnostics = lint("violation-parse.yml");

        assertEquals(1, diagnostics.size());
        Diagnostic diagnostic = diagnostics.get(0);
        assertEquals("guards-are-cel", diagnostic.code());
        assertEquals("$.steps[1].onlyIf", diagnostic.path());
        assertEquals(2, diagnostic.range().startLine()); // 0-based: the third line of the file
        assertTrue(diagnostic.message().startsWith("Invalid CEL expression at line 1, column 15: "),
                diagnostic.message());
    }

    @Test
    void aGuardThatReadsAnUndeclaredVariableShouldGiveOneDiagnostic() throws IOException {
        List<Diagnostic> diagnostics = lint("violation-undeclared.yml");

        assertEquals(1, diagnostics.size());
        assertTrue(diagnostics.get(0).message().contains("undeclared reference to 'user'"),
                diagnostics.get(0).message());
    }
}
