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
package io.polychro.ruleset.polyglot;

import io.polychro.ruleset.RulesetValidatorFactory;
import io.polychro.spi.Diagnostic;
import io.polychro.spi.Document;
import io.polychro.spi.ValidatorConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A ruleset that extends another one keeps the custom functions of the ruleset it extends, so the
 * inherited rules that call them run (naftiko/polychro#257). Each ruleset resolves its functions
 * against its own {@code functionsDir}, wherever the extending ruleset lives.
 */
class ExtendsInheritsFunctionsTest {

    /** Reports the document's `name`, so a finding shows which function ran. */
    private static final String REPORT_NAME = """
            export default function reportName(targetVal) {
              return [{ message: "parent function saw " + targetVal.name }];
            }
            """;

    private static final String CHILD_REPORT_NAME = """
            export default function reportName(targetVal) {
              return [{ message: "child function saw " + targetVal.name }];
            }
            """;

    private static final String REPORT_KIND = """
            export default function reportKind(targetVal) {
              return [{ message: "parent kind check saw " + targetVal.name }];
            }
            """;

    private static final String PARENT_RULESET = """
            functionsDir: ./functions
            functions:
              - report-name
              - report-kind
            rules:
              parent-report-name:
                severity: error
                message: "{{error}}"
                given: $
                then:
                  function: report-name
              parent-report-kind:
                severity: error
                message: "{{error}}"
                given: $
                then:
                  function: report-kind
            """;

    private static final Document DOCUMENT = Document.fromString("{\"name\": \"cart\"}", "json");

    /** Writes a parent ruleset and its function in {@code <root>/parent}. */
    private static Path writeParent(Path root) throws IOException {
        Path functions = root.resolve("parent/functions");
        Files.createDirectories(functions);
        Files.writeString(functions.resolve("report-name.js"), REPORT_NAME);
        Files.writeString(functions.resolve("report-kind.js"), REPORT_KIND);
        Path parent = root.resolve("parent/parent-ruleset.yml");
        Files.writeString(parent, PARENT_RULESET);
        return parent;
    }

    private static List<String> lint(Path ruleset) {
        List<Diagnostic> diagnostics = new RulesetValidatorFactory()
                .create(new ValidatorConfig(Map.of("rulesetPath", ruleset.toString())))
                .validate(DOCUMENT);
        return diagnostics.stream().map(d -> d.code() + ": " + d.message()).sorted().toList();
    }

    @Test
    void validateShouldRunTheParentFunctionWhenTheRuleIsInherited(@TempDir Path root) throws Exception {
        writeParent(root);
        Path child = root.resolve("project/child-ruleset.yml");
        Files.createDirectories(child.getParent());
        Files.writeString(child, "extends: [../parent/parent-ruleset.yml]\n");

        assertEquals(List.of("parent-report-kind: parent kind check saw cart",
                "parent-report-name: parent function saw cart"), lint(child));
    }

    @Test
    void validateShouldRunTheParentFunctionWhenAChildRuleCallsIt(@TempDir Path root) throws Exception {
        writeParent(root);
        Path child = root.resolve("project/child-ruleset.yml");
        Files.createDirectories(child.getParent());
        Files.writeString(child, """
                extends: [../parent/parent-ruleset.yml]
                rules:
                  parent-report-name:
                    severity: off
                  child-report-name:
                    severity: warn
                    message: "{{error}}"
                    given: $
                    then:
                      function: report-name
                """);

        assertEquals(List.of("child-report-name: parent function saw cart",
                "parent-report-kind: parent kind check saw cart"), lint(child));
    }

    @Test
    void validateShouldRunTheChildFunctionWhenTheChildDeclaresTheSameName(@TempDir Path root)
            throws Exception {
        writeParent(root);
        Path functions = root.resolve("project/functions");
        Files.createDirectories(functions);
        Files.writeString(functions.resolve("report-name.js"), CHILD_REPORT_NAME);
        Path child = root.resolve("project/child-ruleset.yml");
        Files.writeString(child, """
                extends: [../parent/parent-ruleset.yml]
                functionsDir: ./functions
                functions:
                  - report-name
                """);

        assertEquals(List.of("parent-report-kind: parent kind check saw cart",
                "parent-report-name: child function saw cart"), lint(child),
                "the child's report-name replaces the parent's, and only that one");
    }

    @Test
    void validateShouldRunAGrandparentFunctionWhenTheRuleIsTwoLevelsUp(@TempDir Path root)
            throws Exception {
        writeParent(root);
        Path middle = root.resolve("middle/middle-ruleset.yml");
        Files.createDirectories(middle.getParent());
        Files.writeString(middle, "extends: [../parent/parent-ruleset.yml]\n");
        Path child = root.resolve("project/child-ruleset.yml");
        Files.createDirectories(child.getParent());
        Files.writeString(child, "extends: [../middle/middle-ruleset.yml]\n");

        assertEquals(List.of("parent-report-kind: parent kind check saw cart",
                "parent-report-name: parent function saw cart"), lint(child));
    }

    @Test
    void validateShouldRunEachParentsOwnFunctionWhenTwoShareAName(@TempDir Path root)
            throws Exception {
        for (String side : List.of("a", "b")) {
            Path functions = root.resolve(side + "/functions");
            Files.createDirectories(functions);
            Files.writeString(functions.resolve("check.js"), """
                    export default function check(targetVal) {
                      return [{ message: "%s checked " + targetVal.name }];
                    }
                    """.formatted(side));
            Files.writeString(root.resolve(side + "/" + side + ".yml"), """
                    functionsDir: ./functions
                    functions: [check]
                    rules:
                      %s-rule:
                        severity: error
                        message: "{{error}}"
                        given: $
                        then:
                          function: check
                    """.formatted(side));
        }
        Path child = root.resolve("project/child-ruleset.yml");
        Files.createDirectories(child.getParent());
        Files.writeString(child, "extends: [../a/a.yml, ../b/b.yml]\n");

        assertEquals(List.of("a-rule: a checked cart", "b-rule: b checked cart"), lint(child));
    }

    @Test
    void validateShouldRunTheParentFunctionForEveryRuleWhenItShadowsABuiltin(@TempDir Path root)
            throws Exception {
        Path functions = root.resolve("parent/functions");
        Files.createDirectories(functions);
        Files.writeString(functions.resolve("truthy.js"), """
                export default function truthy(targetVal) {
                  return [{ message: "custom truthy ran" }];
                }
                """);
        Files.writeString(root.resolve("parent/parent.yml"), """
                functionsDir: ./functions
                functions: [truthy]
                rules:
                  parent-rule:
                    severity: error
                    message: "{{error}}"
                    given: $
                    then:
                      function: truthy
                """);
        Path child = root.resolve("project/child-ruleset.yml");
        Files.createDirectories(child.getParent());
        Files.writeString(child, """
                extends: [../parent/parent.yml]
                rules:
                  child-rule:
                    severity: error
                    message: "name is present"
                    given: $
                    then:
                      field: name
                      function: truthy
                """);

        assertEquals(List.of("child-rule: name is present", "parent-rule: custom truthy ran"),
                lint(child), "the parent's truthy overrides the built-in for the child's rule too");
    }
}
