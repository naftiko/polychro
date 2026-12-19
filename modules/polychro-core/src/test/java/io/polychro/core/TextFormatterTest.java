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
package io.polychro.core;

import io.polychro.spi.Diagnostic;
import io.polychro.spi.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TextFormatterTest {

    private final TextFormatter formatter = new TextFormatter();

    @Test
    void formatShouldReturnNoIssuesForNull() {
        String result = formatter.format(null);
        assertEquals("No issues found.\n", result);
    }

    @Test
    void formatShouldReturnNoIssuesForEmptyList() {
        String result = formatter.format(List.of());
        assertEquals("No issues found.\n", result);
    }

    @Test
    void formatShouldIncludeSeverityAndMessage() {
        Diagnostic d = new Diagnostic(Severity.ERROR, null, "something broke", null, null);
        String result = formatter.format(List.of(d));
        assertTrue(result.contains("ERROR"));
        assertTrue(result.contains("something broke"));
        assertTrue(result.contains("1 issue(s) found."));
    }

    @Test
    void formatShouldIncludePathWhenPresent() {
        Diagnostic d = new Diagnostic(Severity.WARN, null, "msg", "$.root.field", null);
        String result = formatter.format(List.of(d));
        assertTrue(result.contains("at $.root.field"));
    }

    @Test
    void formatShouldIncludeCodeWhenPresent() {
        Diagnostic d = new Diagnostic(Severity.INFO, "rule-name", "msg", null, null);
        String result = formatter.format(List.of(d));
        assertTrue(result.contains("[rule-name]"));
    }

    @Test
    void formatShouldHandleAllSeverities() {
        Diagnostic error = new Diagnostic(Severity.ERROR, null, "e", null, null);
        Diagnostic warn = new Diagnostic(Severity.WARN, null, "w", null, null);
        Diagnostic info = new Diagnostic(Severity.INFO, null, "i", null, null);
        Diagnostic hint = new Diagnostic(Severity.HINT, null, "h", null, null);
        String result = formatter.format(List.of(error, warn, info, hint));
        assertTrue(result.contains("ERROR"));
        assertTrue(result.contains("WARN"));
        assertTrue(result.contains("INFO"));
        assertTrue(result.contains("HINT"));
        assertTrue(result.contains("4 issue(s) found."));
    }

    @Test
    void formatShouldShowFullLineForDiagnosticWithAllFields() {
        Diagnostic d = new Diagnostic(Severity.ERROR, "my-rule", "broken", "$.x", null);
        String result = formatter.format(List.of(d));
        assertTrue(result.contains("ERROR at $.x [my-rule]: broken"));
    }

    @Test
    void formatShouldPrefixEachLineWithItsFileWhenTheDiagnosticNamesOne() {
        Diagnostic first = new Diagnostic(Severity.WARN, "r", "same", "$.x", null).withFile("a.yml");
        Diagnostic second = new Diagnostic(Severity.WARN, "r", "same", "$.x", null).withFile("b.yml");
        String result = formatter.format(List.of(first, second));
        assertTrue(result.contains("a.yml: WARN at $.x [r]: same\n"), result);
        assertTrue(result.contains("b.yml: WARN at $.x [r]: same\n"), result);
    }
}
