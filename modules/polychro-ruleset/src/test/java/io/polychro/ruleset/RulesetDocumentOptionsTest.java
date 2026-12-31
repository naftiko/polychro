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

import io.polychro.spi.Diagnostic;
import io.polychro.spi.Document;
import io.polychro.spi.ValidatorConfig;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A value of {@code functionOptions} written {@code { $document: <path> }} is replaced by the
 * parsed YAML or JSON file, read relative to the ruleset that declares the rule
 * (naftiko/polychro#258).
 */
class RulesetDocumentOptionsTest {

    private final RulesetParser parser = new RulesetParser();
    /** A parser that also lets a {@code $document} read from the working directory. */
    private final RulesetParser workingDirectoryParser = parser.withWorkingDirectoryDocuments(true);

    private static Path write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return file;
    }

    /**
     * A refusal by {@link #workingDirectoryParser} needs a directory outside the working
     * directory, which that parser allows: a temporary directory under it (as with
     * {@code -Djava.io.tmpdir=target/tmp}) would let the file be read, and the test pass or fail
     * for the wrong reason. The default parser needs no such precondition.
     */
    private static void assumeOutsideWorkingDirectory(Path root) throws IOException {
        Assumptions.assumeFalse(root.toRealPath().startsWith(Path.of("").toRealPath()),
                "the temporary directory is inside the working directory");
    }

    /** A fresh directory inside the working directory, whichever directory the tests run from. */
    private static Path workingDirectoryFolder() throws IOException {
        return Files.createTempDirectory(Path.of("").toAbsolutePath(), "document-options-test-");
    }

    private static void deleteTree(Path dir) throws IOException {
        try (var paths = Files.walk(dir)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private static Map<String, Object> options(Ruleset ruleset, String rule) {
        return ruleset.rules().get(rule).then().get(0).functionOptions();
    }

    private static String ruleWithOptions(String options) {
        return """
                rules:
                  check:
                    given: $
                    then:
                      function: enumeration
                      functionOptions:
                %s""".formatted(options.indent(8));
    }

    @Test
    void parseShouldReplaceADocumentReferenceWithTheParsedYamlFile(@TempDir Path root)
            throws IOException {
        write(root.resolve("contracts/allowed.yml"), "- red\n- green\n");
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: ./contracts/allowed.yml }"));

        Ruleset ruleset = parser.parse(rules);

        assertEquals(Map.of("values", List.of("red", "green")), options(ruleset, "check"));
    }

    @Test
    void parseShouldReplaceADocumentReferenceWithTheParsedJsonFile(@TempDir Path root)
            throws IOException {
        write(root.resolve("contract.json"), "{\"aggregates\": [{\"namespace\": \"cart\"}]}");
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("contracts: { $document: contract.json }"));

        Ruleset ruleset = parser.parse(rules);

        assertEquals(Map.of("contracts", Map.of("aggregates", List.of(Map.of("namespace", "cart")))),
                options(ruleset, "check"));
    }

    @Test
    void parseShouldReplaceADocumentReferenceNestedInListsAndObjects(@TempDir Path root)
            throws IOException {
        write(root.resolve("a.yml"), "x: 1\n");
        Path rules = write(root.resolve("rules.yml"), ruleWithOptions("""
                sources:
                  - name: first
                    content: { $document: a.yml }
                  - plain"""));

        Ruleset ruleset = parser.parse(rules);

        assertEquals(Map.of("sources", List.of(Map.of("name", "first", "content", Map.of("x", 1)),
                "plain")), options(ruleset, "check"));
    }

    @Test
    void composeShouldReadTheDocumentOfAnExtendedRulesetRelativeToThatRuleset(@TempDir Path root)
            throws IOException {
        write(root.resolve("parent/allowed.yml"), "- red\n");
        write(root.resolve("parent/parent.yml"),
                ruleWithOptions("values: { $document: allowed.yml }"));
        Path child = write(root.resolve("project/child.yml"), "extends: [../parent/parent.yml]\n");

        Ruleset composed = new RulesetComposer(parser)
                .compose(parser.parse(child), child.getParent(), child.toString());

        assertEquals(Map.of("values", List.of("red")), options(composed, "check"));
    }

    @Test
    void parseShouldReplaceADocumentReferenceInAnOverridesRule(@TempDir Path root)
            throws IOException {
        write(root.resolve("allowed.yml"), "- blue\n");
        Path rules = write(root.resolve("rules.yml"), """
                overrides:
                  - files: ["**/*.yml"]
                    rules:
                      check:
                        given: $
                        then:
                          function: enumeration
                          functionOptions:
                            values: { $document: allowed.yml }
                """);

        Ruleset ruleset = parser.parse(rules);

        assertEquals(Map.of("values", List.of("blue")),
                ruleset.overrides().get(0).rules().get("check").then().get(0).functionOptions());
    }

    @Test
    void composeShouldReadADocumentOfABundledRulesetFromTheClasspath(@TempDir Path root)
            throws IOException {
        Path child = write(root.resolve("child.yml"), "extends: [polychro:with-document]\n");

        Ruleset composed = new RulesetComposer(parser)
                .compose(parser.parse(child), child.getParent(), child.toString());

        assertEquals(Map.of("values", List.of("bundled")), options(composed, "bundled-check"));
    }

    @Test
    void parseShouldFailOnADocumentOfInlineRulesetContentWithoutABaseDirectory() throws IOException {
        Path dir = workingDirectoryFolder();
        try {
            write(dir.resolve("inline/allowed.yml"), "- amber\n");
            String relative = Path.of("").toAbsolutePath().relativize(dir.resolve("inline/allowed.yml"))
                    .toString().replace('\\', '/');
            String yaml = ruleWithOptions("values: { $document: " + relative + " }");

            for (RulesetParser each : List.of(parser, workingDirectoryParser)) {
                RulesetParseException error =
                        assertThrows(RulesetParseException.class, () -> each.parse(yaml));
                assertTrue(error.getMessage().endsWith("can't be read: inline ruleset content has no"
                        + " directory, so a file-system $document needs an explicit base directory"),
                        error.getMessage());
            }
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    void parseShouldReadInlineRulesetContentWithoutADocumentAndNoBaseDirectory() {
        assertEquals(Map.of("values", List.of("red")),
                options(parser.parse(ruleWithOptions("values: [red]")), "check"));
    }

    @Test
    void parseShouldReadADocumentOfInlineRulesetContentFromTheGivenBaseDirectory(@TempDir Path root)
            throws IOException {
        write(root.resolve("contracts/allowed.yml"), "- amber\n");

        Ruleset ruleset = parser.parse(
                ruleWithOptions("values: { $document: contracts/allowed.yml }"), root);

        assertEquals(Map.of("values", List.of("amber")), options(ruleset, "check"));
    }

    @Test
    void parseShouldRefuseADocumentOfInlineRulesetContentOutsideTheGivenBaseDirectory(
            @TempDir Path root) throws IOException {
        write(root.resolve("secret.yml"), "token: abc\n");
        Path base = Files.createDirectories(root.resolve("base"));

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> parser.parse(ruleWithOptions("values: { $document: ../secret.yml }"), base));

        assertTrue(error.getMessage().endsWith("is outside the ruleset's directory"),
                error.getMessage());
    }

    @Test
    void withWorkingDirectoryDocumentsShouldReturnAParserWithThatSettingOnly() {
        assertFalse(parser.allowsWorkingDirectoryDocuments());
        assertTrue(workingDirectoryParser.allowsWorkingDirectoryDocuments());
        assertFalse(workingDirectoryParser.withWorkingDirectoryDocuments(false)
                .allowsWorkingDirectoryDocuments());
        assertFalse(parser.allowsWorkingDirectoryDocuments(), "the original parser is unchanged");
    }

    @Test
    void composeShouldReadADocumentRelativeToTheChildWhenTheChildRedefinesAParentRule(
            @TempDir Path root) throws IOException {
        write(root.resolve("parent/allowed.yml"), "- red\n");
        write(root.resolve("parent/parent.yml"),
                ruleWithOptions("values: { $document: allowed.yml }"));
        write(root.resolve("project/allowed.yml"), "- teal\n");
        Path child = write(root.resolve("project/child.yml"),
                "extends: [../parent/parent.yml]\n"
                        + ruleWithOptions("values: { $document: allowed.yml }"));

        Ruleset composed = new RulesetComposer(parser)
                .compose(parser.parse(child), child.getParent(), child.toString());

        assertEquals(Map.of("values", List.of("teal")), options(composed, "check"));
    }

    @Test
    void parseShouldReadATabIndentedJsonFile(@TempDir Path root) throws IOException {
        write(root.resolve("allowed.json"), "[\n\t\"red\"\n]");
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: allowed.json }"));

        assertEquals(Map.of("values", List.of("red")), options(parser.parse(rules), "check"));
    }

    @Test
    void parseShouldReadTheWholeFunctionOptionsFromAFile(@TempDir Path root) throws IOException {
        write(root.resolve("options.yml"), "values: [red]\n");
        Path rules = write(root.resolve("rules.yml"), """
                rules:
                  check:
                    given: $
                    then:
                      function: enumeration
                      functionOptions: { $document: options.yml }
                """);

        assertEquals(Map.of("values", List.of("red")), options(parser.parse(rules), "check"));
    }

    @Test
    void parseShouldFailWhenTheWholeFunctionOptionsFileIsNotAMapping(@TempDir Path root)
            throws IOException {
        write(root.resolve("list.yml"), "- red\n");
        Path rules = write(root.resolve("rules.yml"), """
                rules:
                  check:
                    given: $
                    then:
                      function: enumeration
                      functionOptions: { $document: list.yml }
                """);

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().contains("mapping"), error.getMessage());
        assertTrue(error.getMessage().contains("list.yml"), error.getMessage());
    }

    @Test
    void parseShouldFailWhenTheDocumentIsEmpty(@TempDir Path root) throws IOException {
        write(root.resolve("empty.yml"), "");
        write(root.resolve("null.yml"), "~\n");
        Path empty = write(root.resolve("a.yml"), ruleWithOptions("values: { $document: empty.yml }"));
        Path tilde = write(root.resolve("b.yml"), ruleWithOptions("values: { $document: null.yml }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(empty))
                .getMessage().contains("is empty"));
        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(tilde))
                .getMessage().contains("is empty"));
    }

    @Test
    void parseShouldFailWhenAJsonDocumentIsEmpty(@TempDir Path root) throws IOException {
        write(root.resolve("empty.json"), "");
        Path rules = write(root.resolve("rules.yml"), ruleWithOptions("values: { $document: empty.json }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("is empty"));
    }

    @Test
    void parseShouldRefuseADocumentOutsideTheRulesetDirectory(@TempDir Path root)
            throws IOException {
        write(root.resolve("secret.yml"), "token: abc\n");
        Path rules = write(root.resolve("rules/rules.yml"),
                ruleWithOptions("values: { $document: ../secret.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().endsWith("is outside the ruleset's directory"),
                error.getMessage());
    }

    @Test
    void parseShouldRefuseADocumentOutsideTheRulesetDirectoryAndTheAllowedWorkingDirectory(
            @TempDir Path root) throws IOException {
        assumeOutsideWorkingDirectory(root);
        write(root.resolve("secret.yml"), "token: abc\n");
        Path rules = write(root.resolve("rules/rules.yml"),
                ruleWithOptions("values: { $document: ../secret.yml }"));

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> workingDirectoryParser.parse(rules));

        assertTrue(error.getMessage().endsWith(
                "is outside the ruleset's directory and the working directory"), error.getMessage());
    }

    @Test
    void parseShouldRefuseAnAbsoluteDocumentPathOutsideTheBaseDirectory(@TempDir Path root)
            throws IOException {
        Path secret = write(root.resolve("secret.yml"), "token: abc\n");
        Path base = Files.createDirectories(root.resolve("base"));

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> parser.parse(ruleWithOptions("values: { $document: '"
                        + secret.toString().replace('\\', '/') + "' }"), base));

        assertTrue(error.getMessage().contains("outside"), error.getMessage());
    }

    @Test
    void parseShouldSendAnEscapedDocumentKeyAsWritten(@TempDir Path root) throws IOException {
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("schema: { $$document: not-a-reference.yml }"));

        Ruleset ruleset = parser.parse(rules);

        assertEquals(Map.of("schema", Map.of("$document", "not-a-reference.yml")),
                options(ruleset, "check"));
    }

    @Test
    void parseShouldFailWithTheRuleOptionAndFileWhenTheDocumentIsMissing(@TempDir Path root)
            throws IOException {
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: missing.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().contains("'check'"), error.getMessage());
        assertTrue(error.getMessage().contains("values"), error.getMessage());
        assertTrue(error.getMessage().contains("missing.yml"), error.getMessage());
        assertTrue(error.getMessage().contains("not found"), error.getMessage());
    }

    @Test
    void parseShouldFailWithoutTheFileContentWhenTheDocumentIsNotYamlOrJson(@TempDir Path root)
            throws IOException {
        write(root.resolve("broken.yml"), "token: s3cr3t-value: [unclosed\n");
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: broken.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().contains("broken.yml"), error.getMessage());
        assertTrue(error.getMessage().contains("line"), error.getMessage());
        assertTrue(!error.getMessage().contains("s3cr3t-value"),
                "a parse error must not echo the file's content: " + error.getMessage());
    }

    @Test
    void parseShouldSendADocumentKeyAmongOtherKeysAsWritten(@TempDir Path root) throws IOException {
        Path rules = write(root.resolve("a.yml"),
                ruleWithOptions("example: { $document: x.yml, name: y }"));

        assertEquals(Map.of("example", Map.of("$document", "x.yml", "name", "y")),
                options(parser.parse(rules), "check"),
                "an existing ruleset whose options carry a $document key keeps their meaning");
    }

    @Test
    void parseShouldSendADocumentKeyWithAValueOtherThanAPathAsWritten(@TempDir Path root)
            throws IOException {
        Path rules = write(root.resolve("b.yml"), ruleWithOptions("values: { $document: 3 }"));

        assertEquals(Map.of("values", Map.of("$document", 3)), options(parser.parse(rules), "check"));
    }

    @Test
    void parseShouldSendAnEscapedKeyAmongOtherKeysAsWritten(@TempDir Path root) throws IOException {
        Path rules = write(root.resolve("c.yml"),
                ruleWithOptions("example: { $$document: x.yml, name: y }"));

        assertEquals(Map.of("example", Map.of("$$document", "x.yml", "name", "y")),
                options(parser.parse(rules), "check"));
    }

    @Test
    void parseShouldFailWhenAYamlDocumentHoldsSeveralDocuments(@TempDir Path root)
            throws IOException {
        write(root.resolve("allowed.yml"), "- red\n---\n- green\n");
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: allowed.yml }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("holds more than one YAML document"));
    }

    @Test
    void parseShouldFailWhenTheDocumentIsLargerThanTheLimit(@TempDir Path root) throws IOException {
        Files.write(root.resolve("big.yml"), new byte[RulesetParser.MAX_DOCUMENT_BYTES + 1]);
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: big.yml }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("is larger than 8 MiB"));
    }

    @Test
    void classpathResourceShouldStayInsideTheRulesetClasspathDirectory() {
        assertEquals("/rulesets/x.yml", RulesetParser.classpathResource("/rulesets", "../rulesets/./x.yml"));
        assertEquals("/a/b.yml", RulesetParser.classpathResource("", "a/b.yml"));
        assertNull(RulesetParser.classpathResource("/rulesets", "../../application.yml"),
                "climbs above the classpath root");
        assertNull(RulesetParser.classpathResource("/rulesets", "../META-INF/app.yml"),
                "another directory of the classpath");
        assertNull(RulesetParser.classpathResource("/../rulesets", "x.yml"));
    }

    @Test
    void composeShouldRefuseADocumentOfABundledRulesetOutsideItsClasspathDirectory(
            @TempDir Path root) throws IOException {
        Path child = write(root.resolve("child.yml"), "extends: [polychro:with-escaping-document]\n");
        Ruleset parsed = parser.parse(child);
        RulesetComposer composer = new RulesetComposer(parser);

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> composer.compose(parsed, child.getParent(), child.toString()));

        assertTrue(error.getMessage().contains("outside the ruleset's classpath directory"),
                error.getMessage());
    }

    @Test
    void parseShouldFailWithPermissionDeniedWhenTheDocumentIsNotReadable(@TempDir Path root)
            throws IOException {
        Path allowed = write(root.resolve("allowed.yml"), "- red\n");
        Assumptions.assumeTrue(allowed.toFile().setReadable(false) && !Files.isReadable(allowed),
                "the file can't be made unreadable here (Windows, or running as root)");
        try {
            Path rules = write(root.resolve("rules.yml"),
                    ruleWithOptions("values: { $document: allowed.yml }"));

            assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                    .getMessage().contains("is not readable (permission denied)"));
        } finally {
            allowed.toFile().setReadable(true);
        }
    }

    @Test
    void parseFailureShouldNameTheExceptionWhenItIsNotAParseError() {
        assertEquals("is not valid YAML or JSON (IOException)",
                RulesetParser.parseFailure(new IOException("secret content")));
    }

    @Test
    void readFailureShouldNameTheCauseOfAReadError() {
        assertEquals("is not readable (permission denied)",
                RulesetParser.readFailure(new java.nio.file.AccessDeniedException("x")));
        assertEquals("is not found (deleted while being read)",
                RulesetParser.readFailure(new java.nio.file.NoSuchFileException("x")));
        assertEquals("cannot be read (IOException)", RulesetParser.readFailure(new IOException("x")));
    }

    @Test
    void validateShouldUseTheValuesOfADocumentReference(@TempDir Path root) throws IOException {
        write(root.resolve("allowed.yml"), "- red\n- green\n");
        Path rules = write(root.resolve("rules.yml"), """
                rules:
                  color-allowed:
                    severity: error
                    given: $.color
                    then:
                      function: enumeration
                      functionOptions:
                        values: { $document: allowed.yml }
                """);
        RulesetValidator validator = (RulesetValidator) new RulesetValidatorFactory()
                .create(new ValidatorConfig(Map.of("rulesetPath", rules.toString())));

        List<Diagnostic> blue = validator.validate(Document.fromString("{\"color\": \"blue\"}", "json"));
        List<Diagnostic> red = validator.validate(Document.fromString("{\"color\": \"red\"}", "json"));

        assertEquals(List.of("color-allowed"), blue.stream().map(Diagnostic::code).toList());
        assertEquals(List.of(), red);
    }

    @Test
    void validatorFactoryShouldReadADocumentOfInlineContentFromTheRulesetBaseDir(@TempDir Path root)
            throws IOException {
        write(root.resolve("allowed.yml"), "- red\n");
        String content = """
                rules:
                  color-allowed:
                    severity: error
                    given: $.color
                    then:
                      function: enumeration
                      functionOptions:
                        values: { $document: allowed.yml }
                """;
        RulesetValidatorFactory factory = new RulesetValidatorFactory();

        RulesetValidator validator = (RulesetValidator) factory.create(new ValidatorConfig(
                Map.of("rulesetContent", content, "rulesetBaseDir", root.toString())));
        assertEquals(List.of("color-allowed"), validator
                .validate(Document.fromString("{\"color\": \"blue\"}", "json")).stream()
                .map(Diagnostic::code).toList());

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> factory.create(new ValidatorConfig(Map.of("rulesetContent", content))));
        assertTrue(error.getMessage().contains("needs an explicit base directory"),
                error.getMessage());
    }

    @Test
    void validatorFactoryShouldAllowTheWorkingDirectoryOnlyWhenConfigured() throws IOException {
        Path dir = workingDirectoryFolder();
        try {
            write(dir.resolve("shared/allowed.yml"), "- red\n");
            Path rules = write(dir.resolve("rules/rules.yml"),
                    ruleWithOptions("values: { $document: ../shared/allowed.yml }"));
            RulesetValidatorFactory factory = new RulesetValidatorFactory();

            factory.create(new ValidatorConfig(Map.of("rulesetPath", rules.toString(),
                    "allowWorkingDirectoryDocuments", true)));
            assertThrows(RulesetParseException.class, () -> factory.create(new ValidatorConfig(
                    Map.of("rulesetPath", rules.toString()))));
            assertThrows(RulesetParseException.class, () -> factory.create(new ValidatorConfig(
                    Map.of("rulesetPath", rules.toString(), "allowWorkingDirectoryDocuments", false))));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    void composeShouldKeepABundledRulesetInsideItsClasspathDirectoryWhenTheWorkingDirectoryIsAllowed(
            @TempDir Path root) throws IOException {
        Path child = write(root.resolve("child.yml"), "extends: [polychro:with-escaping-document]\n");
        Ruleset parsed = workingDirectoryParser.parse(child);
        RulesetComposer composer = new RulesetComposer(workingDirectoryParser);

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> composer.compose(parsed, child.getParent(), child.toString()));

        assertTrue(error.getMessage().contains("outside the ruleset's classpath directory"),
                error.getMessage());
    }

    @Test
    void parseShouldFailWhenTheDocumentIsADirectory(@TempDir Path root) throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: contracts }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("is not a regular file"));
    }

    @Test
    void parseShouldFailWhenTheDocumentPathIsInvalid(@TempDir Path root) throws IOException {
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: \"bad\\0name.yml\" }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("not a valid path"));
    }

    @Test
    void composeShouldFailWhenTheDocumentOfABundledRulesetIsMissing(@TempDir Path root)
            throws IOException {
        Path child = write(root.resolve("child.yml"), "extends: [polychro:with-missing-document]\n");
        Ruleset parsed = parser.parse(child);
        RulesetComposer composer = new RulesetComposer(parser);

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> composer.compose(parsed, child.getParent(), child.toString()));

        assertTrue(error.getMessage().contains("not found on the classpath"), error.getMessage());
    }

    @Test
    void parseShouldReadADocumentInsideTheWorkingDirectoryWhenItIsAllowed() throws IOException {
        Path dir = workingDirectoryFolder();
        try {
            write(dir.resolve("shared/allowed.yml"), "- jade\n");
            Path rules = write(dir.resolve("rules/rules.yml"),
                    ruleWithOptions("values: { $document: ../shared/allowed.yml }"));

            assertEquals(Map.of("values", List.of("jade")),
                    options(workingDirectoryParser.parse(rules), "check"));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    void parseShouldRefuseADocumentInsideTheWorkingDirectoryButOutsideTheRulesetDirectoryByDefault()
            throws IOException {
        Path dir = workingDirectoryFolder();
        try {
            write(dir.resolve("shared/allowed.yml"), "- jade\n");
            Path rules = write(dir.resolve("rules/rules.yml"),
                    ruleWithOptions("values: { $document: ../shared/allowed.yml }"));

            RulesetParseException error =
                    assertThrows(RulesetParseException.class, () -> parser.parse(rules));

            assertTrue(error.getMessage().endsWith("is outside the ruleset's directory"),
                    error.getMessage());
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    void composeShouldLetAnExtendedRulesetReadTheWorkingDirectoryWhenItIsAllowed()
            throws IOException {
        Path dir = workingDirectoryFolder();
        try {
            write(dir.resolve("shared/allowed.yml"), "- teal\n");
            write(dir.resolve("parent/parent.yml"),
                    ruleWithOptions("values: { $document: ../shared/allowed.yml }"));
            Path child = write(dir.resolve("child/child.yml"), "extends: [../parent/parent.yml]\n");

            Ruleset composed = new RulesetComposer(workingDirectoryParser).compose(
                    workingDirectoryParser.parse(child), child.getParent(), child.toString());
            assertEquals(Map.of("values", List.of("teal")), options(composed, "check"));

            RulesetParseException error = assertThrows(RulesetParseException.class,
                    () -> new RulesetComposer(parser)
                            .compose(parser.parse(child), child.getParent(), child.toString()));
            assertTrue(error.getMessage().endsWith("is outside the ruleset's directory"),
                    error.getMessage());
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    void parseShouldFailWithoutCrashingWhenTheDocumentIsNestedTooDeep(@TempDir Path root)
            throws IOException {
        write(root.resolve("deep.json"), "[".repeat(1001) + "]".repeat(1001));
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: deep.json }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("is not valid YAML or JSON"));
    }

    @Test
    void parseShouldRefuseAMissingPathOutsideTheAllowedDirectoriesBeforeLookingForIt(
            @TempDir Path root) throws IOException {
        Path rules = write(root.resolve("rules/rules.yml"),
                ruleWithOptions("values: { $document: ../no-such-file.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().contains("outside"),
                "a path outside the allowed directories is refused before any lookup: "
                        + error.getMessage());
    }

    @Test
    void parseShouldRefuseASymbolicLinkThatPointsOutsideTheRulesetDirectory(@TempDir Path root)
            throws IOException {
        Path secret = write(root.resolve("secret.yml"), "token: abc\n");
        Path rulesDir = Files.createDirectories(root.resolve("rules"));
        link(rulesDir.resolve("link.yml"), secret);
        Path rules = write(rulesDir.resolve("rules.yml"),
                ruleWithOptions("values: { $document: link.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().endsWith("is not found in the ruleset's directory"),
                error.getMessage());
    }

    @Test
    void parseShouldRefuseASymbolicLinkThatPointsOutsideTheAllowedDirectories(@TempDir Path root)
            throws IOException {
        assumeOutsideWorkingDirectory(root);
        Path secret = write(root.resolve("secret.yml"), "token: abc\n");
        Path rulesDir = Files.createDirectories(root.resolve("rules"));
        link(rulesDir.resolve("link.yml"), secret);
        Path rules = write(rulesDir.resolve("rules.yml"),
                ruleWithOptions("values: { $document: link.yml }"));

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> workingDirectoryParser.parse(rules));

        assertTrue(error.getMessage().endsWith(
                "is not found in the ruleset's directory or the working directory"), error.getMessage());
    }

    @Test
    void parseShouldGiveTheSameErrorForALinkToAMissingOrAnExistingOutsideFile(@TempDir Path root)
            throws IOException {
        Path secret = write(root.resolve("secret.yml"), "token: abc\n");
        Path rulesDir = Files.createDirectories(root.resolve("rules"));
        link(rulesDir.resolve("existing.yml"), secret);
        link(rulesDir.resolve("missing.yml"), root.resolve("no-such-file.yml"));
        Path toExisting = write(rulesDir.resolve("a.yml"),
                ruleWithOptions("values: { $document: existing.yml }"));
        Path toMissing = write(rulesDir.resolve("b.yml"),
                ruleWithOptions("values: { $document: missing.yml }"));

        String existing = assertThrows(RulesetParseException.class, () -> parser.parse(toExisting))
                .getMessage();
        String missing = assertThrows(RulesetParseException.class, () -> parser.parse(toMissing))
                .getMessage();

        assertEquals(existing.replace("existing.yml", "X"), missing.replace("missing.yml", "X"),
                "a ruleset must not learn whether a file outside the allowed directories exists");
    }

    private static void link(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("symbolic links cannot be created here: " + e);
        }
    }

    @Test
    void parseShouldReadAJsonFileWithAByteOrderMarkAndAnUppercaseExtension(@TempDir Path root)
            throws IOException {
        Files.write(root.resolve("allowed.JSON"),
                ("\uFEFF[\n\t\"red\"\n]").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: allowed.JSON }"));

        assertEquals(Map.of("values", List.of("red")), options(parser.parse(rules), "check"));
    }

    @Test
    void parseShouldFailWhenTheDocumentIsNotValidUtf8(@TempDir Path root) throws IOException {
        Files.write(root.resolve("latin.yml"), new byte[] {'-', ' ', (byte) 0xC3, (byte) 0x28, '\n'});
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: latin.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().contains("latin.yml"), error.getMessage());
        assertTrue(error.getMessage().contains("not UTF-8"), error.getMessage());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void parseShouldFailWhenTheDocumentIsOnAnUnmappedDrive(@TempDir Path root) throws IOException {
        Assumptions.assumeFalse(Files.exists(Path.of("Q:\\")), "drive Q: is mapped here");
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: 'Q:no-such-drive.yml' }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("not a valid path"));
    }

    @Test
    void parseShouldFailWhenAJsonDocumentHasTrailingData(@TempDir Path root) throws IOException {
        write(root.resolve("allowed.json"), "[\"red\"] trailing");
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: allowed.json }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("is not valid YAML or JSON"));
    }
}
