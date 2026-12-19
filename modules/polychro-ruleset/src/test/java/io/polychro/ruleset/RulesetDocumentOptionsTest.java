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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A value of {@code functionOptions} written {@code { $document: <path> }} is replaced by the
 * parsed YAML or JSON file, read relative to the ruleset that declares the rule
 * (naftiko/polychro#258).
 */
class RulesetDocumentOptionsTest {

    private final RulesetParser parser = new RulesetParser();

    private static Path write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return file;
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
    void parseShouldReadADocumentOfInlineRulesetContentFromTheWorkingDirectory() throws IOException {
        Path allowed = write(Path.of("target/document-options-test/inline/allowed.yml"), "- amber\n");
        try {
            Ruleset ruleset = parser.parse(ruleWithOptions(
                    "values: { $document: target/document-options-test/inline/allowed.yml }"));

            assertEquals(Map.of("values", List.of("amber")), options(ruleset, "check"));
        } finally {
            Files.delete(allowed);
            Files.deleteIfExists(allowed.getParent());
        }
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
    void parseShouldRefuseADocumentOutsideTheRulesetDirectoryAndTheWorkingDirectory(
            @TempDir Path root) throws IOException {
        write(root.resolve("secret.yml"), "token: abc\n");
        Path rules = write(root.resolve("rules/rules.yml"),
                ruleWithOptions("values: { $document: ../secret.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().contains("outside"), error.getMessage());
    }

    @Test
    void parseShouldRefuseAnAbsoluteDocumentPathOutsideTheAllowedDirectories(@TempDir Path root)
            throws IOException {
        Path secret = write(root.resolve("secret.yml"), "token: abc\n");

        RulesetParseException error = assertThrows(RulesetParseException.class,
                () -> parser.parse(ruleWithOptions("values: { $document: '"
                        + secret.toString().replace('\\', '/') + "' }")));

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
    void parseShouldFailWhenADocumentReferenceHasOtherKeys(@TempDir Path root) throws IOException {
        Path rules = write(root.resolve("a.yml"),
                ruleWithOptions("values: { $document: x.yml, extra: 1 }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("only key"));
    }

    @Test
    void parseShouldFailWhenADocumentReferenceIsNotAPath(@TempDir Path root) throws IOException {
        Path rules = write(root.resolve("b.yml"), ruleWithOptions("values: { $document: 3 }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("file path"));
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
    void parseShouldFailWhenTheDocumentIsADirectory(@TempDir Path root) throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        Path rules = write(root.resolve("rules.yml"),
                ruleWithOptions("values: { $document: contracts }"));

        assertTrue(assertThrows(RulesetParseException.class, () -> parser.parse(rules))
                .getMessage().contains("cannot be read"));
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
    void parseShouldReadADocumentOutsideTheRulesetDirectoryWhenInsideTheWorkingDirectory()
            throws IOException {
        Path shared = write(Path.of("target/document-options-test/outside-ruleset/shared/allowed.yml"), "- jade\n");
        Path rules = write(Path.of("target/document-options-test/outside-ruleset/rules/rules.yml"),
                ruleWithOptions("values: { $document: ../shared/allowed.yml }"));
        try {
            assertEquals(Map.of("values", List.of("jade")), options(parser.parse(rules), "check"));
        } finally {
            Files.delete(shared);
            Files.delete(rules);
            Files.deleteIfExists(shared.getParent());
            Files.deleteIfExists(rules.getParent());
            Files.deleteIfExists(rules.getParent().getParent());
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
    void parseShouldRefuseASymbolicLinkThatPointsOutsideTheAllowedDirectories(@TempDir Path root)
            throws IOException {
        Path secret = write(root.resolve("secret.yml"), "token: abc\n");
        Path rulesDir = Files.createDirectories(root.resolve("rules"));
        try {
            Files.createSymbolicLink(rulesDir.resolve("link.yml"), secret);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("symbolic links cannot be created here: " + e);
        }
        Path rules = write(rulesDir.resolve("rules.yml"),
                ruleWithOptions("values: { $document: link.yml }"));

        RulesetParseException error =
                assertThrows(RulesetParseException.class, () -> parser.parse(rules));

        assertTrue(error.getMessage().contains("outside"), error.getMessage());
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
