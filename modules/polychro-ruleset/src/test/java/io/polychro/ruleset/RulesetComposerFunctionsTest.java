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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The composed ruleset carries the custom functions of every ruleset it extends, not only the
 * extending ruleset's own (naftiko/polychro#257).
 */
class RulesetComposerFunctionsTest {

    private final RulesetParser parser = new RulesetParser();
    private final RulesetComposer composer = new RulesetComposer(parser);

    private static Path ruleset(Path dir, String name, String yaml, String... functions)
            throws IOException {
        Files.createDirectories(dir.resolve("functions"));
        for (String function : functions) {
            Files.writeString(dir.resolve("functions/" + function + ".js"),
                    "export default function f() { return []; } // " + dir.getFileName() + "\n");
        }
        Path file = dir.resolve(name);
        Files.writeString(file, yaml);
        return file;
    }

    private Ruleset compose(Path file) {
        return composer.compose(parser.parse(file), file.getParent(), file.toString());
    }

    @Test
    void composeShouldKeepTheFunctionsOfAParentWhenTheChildOnlyExtendsIt(@TempDir Path root) throws IOException {
        ruleset(root.resolve("parent"), "parent.yml", """
                functionsDir: ./functions
                functions: [first, second]
                """, "first", "second");
        Path child = ruleset(root.resolve("child"), "child.yml",
                "extends: [../parent/parent.yml]\n");

        Ruleset composed = compose(child);

        assertEquals(List.of("first", "second"),
                composed.functions().stream().map(Function::functionName).toList());
    }

    @Test
    void composeShouldUseTheChildFunctionWhenAParentDeclaresOneOfTheSameName(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("parent"), "parent.yml", """
                functionsDir: ./functions
                functions: [shared, parent-only]
                """, "shared", "parent-only");
        Path child = ruleset(root.resolve("child"), "child.yml", """
                extends: [../parent/parent.yml]
                functionsDir: ./functions
                functions: [shared]
                """, "shared");

        Ruleset composed = compose(child);

        assertEquals(List.of("shared", "parent-only"),
                composed.functions().stream().map(Function::functionName).toList());
        assertEquals("export default function f() { return []; } // child\n",
                composed.functions().get(0).sourceCode());
    }

    @Test
    void composeShouldKeepEveryParentsFunctionsInOrderWhenTheirNamesDiffer(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("a"), "a.yml", """
                functionsDir: ./functions
                functions: [from-a]
                """, "from-a");
        ruleset(root.resolve("b"), "b.yml", """
                functionsDir: ./functions
                functions: [from-b]
                """, "from-b");
        Path child = ruleset(root.resolve("child"), "child.yml",
                "extends: [../a/a.yml, ../b/b.yml]\n");

        Ruleset composed = compose(child);

        assertEquals(List.of("from-a", "from-b"),
                composed.functions().stream().map(Function::functionName).toList());
    }

    private static final String RULE_USING_SHARED = """
            functionsDir: ./functions
            functions: [shared]
            rules:
              %s:
                given: $
                then:
                  function: shared
            """;

    private static String functionOf(Ruleset composed, String rule) {
        return composed.rules().get(rule).then().get(0).functionName();
    }

    private static String sourceOf(Ruleset composed, String function) {
        return composed.functions().stream().filter(f -> f.functionName().equals(function))
                .findFirst().orElseThrow().sourceCode();
    }

    @Test
    void composeShouldQualifyTheLaterFunctionWhenTwoParentsShareAName(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("a"), "a.yml", RULE_USING_SHARED.formatted("a-rule"), "shared");
        ruleset(root.resolve("b"), "b.yml", RULE_USING_SHARED.formatted("b-rule"), "shared");
        Path child = ruleset(root.resolve("child"), "child.yml",
                "extends: [../a/a.yml, ../b/b.yml]\n");

        Ruleset composed = compose(child);

        assertEquals("shared", functionOf(composed, "a-rule"));
        assertTrue(sourceOf(composed, "shared").endsWith("// a\n"));
        String qualified = functionOf(composed, "b-rule");
        assertEquals("shared@../b/b.yml", qualified,
                "the qualified name carries the extends reference as written, not a local path");
        assertTrue(sourceOf(composed, qualified).endsWith("// b\n"),
                "b's rule must keep running b's function");
    }

    @Test
    void composeShouldKeepOneFunctionWhenTwoParentsReachTheSameBase(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("base"), "base.yml", RULE_USING_SHARED.formatted("base-rule"),
                "shared");
        ruleset(root.resolve("a"), "a.yml", "extends: [../base/base.yml]\n");
        ruleset(root.resolve("b"), "b.yml", "extends: [../base/base.yml]\n");
        Path child = ruleset(root.resolve("child"), "child.yml",
                "extends: [../a/a.yml, ../b/b.yml]\n");

        Ruleset composed = compose(child);

        assertEquals(List.of("shared"),
                composed.functions().stream().map(Function::functionName).toList());
        assertEquals("shared", functionOf(composed, "base-rule"));
    }

    @Test
    void composeShouldKeepTheBuiltinForOtherRulesWhenAParentShadowsIt(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("parent"), "parent.yml", """
                functionsDir: ./functions
                functions: [truthy]
                rules:
                  parent-rule:
                    given: $
                    then:
                      function: truthy
                """, "truthy");
        Path child = ruleset(root.resolve("child"), "child.yml", """
                extends: [../parent/parent.yml]
                rules:
                  child-rule:
                    given: $
                    then:
                      function: truthy
                """);

        Ruleset composed = compose(child);

        assertEquals("truthy", functionOf(composed, "child-rule"),
                "the child's rule must keep the built-in");
        String qualified = functionOf(composed, "parent-rule");
        assertTrue(qualified.startsWith("truthy@"), qualified);
        assertTrue(sourceOf(composed, qualified).endsWith("// parent\n"));
    }

    @Test
    void composeShouldUseTheChildFunctionForEveryParentWhenTheyShareAName(
            @TempDir Path root) throws IOException {
        ruleset(root.resolve("a"), "a.yml", RULE_USING_SHARED.formatted("a-rule"), "shared");
        ruleset(root.resolve("b"), "b.yml", RULE_USING_SHARED.formatted("b-rule"), "shared");
        Path child = ruleset(root.resolve("child"), "child.yml", """
                extends: [../a/a.yml, ../b/b.yml]
                functionsDir: ./functions
                functions: [shared]
                """, "shared");

        Ruleset composed = compose(child);

        assertEquals(List.of("shared"),
                composed.functions().stream().map(Function::functionName).toList());
        assertTrue(sourceOf(composed, "shared").endsWith("// child\n"));
        assertEquals("shared", functionOf(composed, "a-rule"));
        assertEquals("shared", functionOf(composed, "b-rule"));
    }

    @Test
    void composeShouldKeepTheFunctionsOfABundledParentWhenTheChildExtendsIt(@TempDir Path root)
            throws IOException {
        Path child = ruleset(root.resolve("child"), "child.yml",
                "extends: [polychro:with-functions]\n");

        Ruleset composed = compose(child);

        assertEquals("stub-check", functionOf(composed, "stub-rule"));
        // strip(): the checked-out stub ends with CRLF under core.autocrlf on Windows
        assertTrue(sourceOf(composed, "stub-check").strip().endsWith("// bundled"));
    }

    @Test
    void composeShouldUseTheChildFunctionForEveryAncestorWhenAMiddleRulesetQualifiedIt(
            @TempDir Path root) throws IOException {
        ruleset(root.resolve("g1"), "g1.yml", RULE_USING_SHARED.formatted("g1-rule"), "shared");
        ruleset(root.resolve("g2"), "g2.yml", RULE_USING_SHARED.formatted("g2-rule"), "shared");
        ruleset(root.resolve("middle"), "middle.yml", "extends: [../g1/g1.yml, ../g2/g2.yml]\n");
        Path child = ruleset(root.resolve("child"), "child.yml", """
                extends: [../middle/middle.yml]
                functionsDir: ./functions
                functions: [shared]
                """, "shared");

        Ruleset composed = compose(child);

        assertEquals(List.of("shared"),
                composed.functions().stream().map(Function::functionName).toList());
        assertEquals("shared", functionOf(composed, "g1-rule"));
        assertEquals("shared", functionOf(composed, "g2-rule"));
        assertTrue(sourceOf(composed, "shared").endsWith("// child\n"));
    }

    @Test
    void composeShouldUseTheChildFunctionForAGrandparentRuleWhenBothShadowABuiltin(
            @TempDir Path root) throws IOException {
        ruleset(root.resolve("grand"), "grand.yml", """
                functionsDir: ./functions
                functions: [truthy]
                rules:
                  grand-rule:
                    given: $
                    then:
                      function: truthy
                """, "truthy");
        ruleset(root.resolve("middle"), "middle.yml", "extends: [../grand/grand.yml]\n");
        Path child = ruleset(root.resolve("child"), "child.yml", """
                extends: [../middle/middle.yml]
                functionsDir: ./functions
                functions: [truthy]
                """, "truthy");

        Ruleset composed = compose(child);

        assertEquals("truthy", functionOf(composed, "grand-rule"));
        assertTrue(sourceOf(composed, "truthy").endsWith("// child\n"));
    }

    @Test
    void parseShouldRefuseAFunctionNameWithAnAtSign(@TempDir Path root) throws IOException {
        Path file = ruleset(root.resolve("r"), "r.yml", """
                functionsDir: ./functions
                functions: [check@v2]
                """, "check@v2");

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(file));
        assertTrue(error.getMessage().contains("check@v2"), error.getMessage());
    }

    @Test
    void composeShouldNumberAQualifiedNameWhenTwoParentsAreWrittenAlike(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("a"), "a.yml", RULE_USING_SHARED.formatted("a-rule"), "shared");
        ruleset(root.resolve("b"), "b.yml", RULE_USING_SHARED.formatted("b-rule"), "shared");
        ruleset(root.resolve("p1"), "p1.yml", "extends: [../a/a.yml, ../b/b.yml]\n");
        // Another b.yml, reached from the child by the same text "../b/b.yml" as p1 reaches its own.
        Path otherB = root.resolve("x/b");
        Files.createDirectories(otherB.resolve("functions"));
        Files.writeString(otherB.resolve("functions/shared.js"),
                "export default function f() { return []; } // other-b\n");
        Files.writeString(otherB.resolve("b.yml"), RULE_USING_SHARED.formatted("other-b-rule"));
        Path child = ruleset(root.resolve("x/c"), "child.yml",
                "extends: [../../p1/p1.yml, ../b/b.yml]\n");

        Ruleset composed = compose(child);

        assertEquals("shared@../b/b.yml", functionOf(composed, "b-rule"));
        assertTrue(sourceOf(composed, "shared@../b/b.yml").endsWith("// b\n"));
        assertEquals("shared@../b/b.yml#2", functionOf(composed, "other-b-rule"));
        assertTrue(sourceOf(composed, "shared@../b/b.yml#2").endsWith("// other-b\n"));
    }

    @Test
    void composeShouldReuseTheQualifiedFunctionWhenTheChildListsAParentTwice(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("a"), "a.yml", RULE_USING_SHARED.formatted("a-rule"), "shared");
        ruleset(root.resolve("b"), "b.yml", RULE_USING_SHARED.formatted("b-rule"), "shared");
        Path child = ruleset(root.resolve("child"), "child.yml",
                "extends: [../a/a.yml, ../b/b.yml, ../b/b.yml]\n");

        Ruleset composed = compose(child);

        assertEquals(List.of("shared", "shared@../b/b.yml"),
                composed.functions().stream().map(Function::functionName).toList());
        assertEquals("shared@../b/b.yml", functionOf(composed, "b-rule"));
    }

    @Test
    void composeShouldQualifyAFunctionWhenTheSameSourceIsInAnotherLanguage(@TempDir Path root)
            throws IOException {
        ruleset(root.resolve("a"), "a.yml", RULE_USING_SHARED.formatted("a-rule"), "shared");
        Path b = root.resolve("b");
        Files.createDirectories(b.resolve("functions"));
        Files.writeString(b.resolve("functions/shared.py"),
                "export default function f() { return []; } // a\n");
        Files.writeString(b.resolve("b.yml"), RULE_USING_SHARED.formatted("b-rule"));
        Path child = ruleset(root.resolve("child"), "child.yml",
                "extends: [../a/a.yml, ../b/b.yml]\n");

        Ruleset composed = compose(child);

        assertEquals("shared@../b/b.yml", functionOf(composed, "b-rule"),
                "a Python function is not the JavaScript one, even with the same text");
    }
}
