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
package io.polychro.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.polychro.core.JsonFormatter;
import io.polychro.core.SarifFormatter;
import io.polychro.core.TextFormatter;
import io.polychro.core.LinterConfig;
import io.polychro.spi.Diagnostic;
import io.polychro.spi.Document;
import io.polychro.spi.Severity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LintCommandTest {

    @TempDir
    Path tempDir;

    @Test
    void lintShouldReturnZeroForCleanFile() throws Exception {
        Path file = createFile("clean.yml", "name: test\nversion: \"1.0\"\n");
        int exitCode = executeLint(file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldReturnTwoForFileNotFound() {
        int exitCode = executeLint("nonexistent.yml");
        assertEquals(2, exitCode);
    }

    @Test
    void lintShouldReturnZeroForValidJsonFile() throws Exception {
        Path file = createFile("test.json", "{\"name\": \"test\"}");
        int exitCode = executeLint(file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldReturnZeroForValidXmlFile() throws Exception {
        Path file = createFile("test.xml", "<root><name>test</name></root>");
        int exitCode = executeLint(file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldReturnZeroForValidMarkdownFile() throws Exception {
        Path file = createFile("test.md", "# Heading\n\nParagraph\n");
        int exitCode = executeLint(file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void loadDocumentShouldProjectMarkdownStructureWhenEnricherIsOnClasspath() throws Exception {
        // polychro-cli has polychro-markdown as a compile dependency, so
        // MarkdownDocumentEnricher IS registered via ServiceLoader and always projects
        // real structure (issues #36/#37) — Document.fromString only falls back to a raw
        // TextNode when no enricher is registered for the format, which is never the case
        // here. Asserting isTextual()/asText() (the pre-enricher behavior) is therefore
        // stale; assert the projected $.document.blocks shape instead.
        Path file = createFile("notes.md", "# Heading\n");

        Document doc = LintCommand.loadDocument(file, new java.io.PrintWriter(java.io.Writer.nullWriter()));

        assertNotNull(doc);
        assertEquals("markdown", doc.format());
        assertFalse(doc.root().isTextual());
        assertTrue(doc.root().at("/document/blocks").isArray());
        assertEquals("heading", doc.root().at("/document/blocks/0/type").asText());
    }

    @Test
    void loadDocumentShouldProjectHtmlStructureWhenEnricherIsOnClasspath() throws Exception {
        // Same reasoning as above for polychro-html's HtmlDocumentEnricher, projecting
        // into $.document.nodes.
        Path file = createFile("index.html", "<html><body>Hello</body></html>");

        Document doc = LintCommand.loadDocument(file, new java.io.PrintWriter(java.io.Writer.nullWriter()));

        assertNotNull(doc);
        assertEquals("html", doc.format());
        assertFalse(doc.root().isTextual());
        assertTrue(doc.root().at("/document/nodes").isArray());
        assertEquals("html", doc.root().at("/document/nodes/0/tag").asText());
    }

    @Test
    void lintShouldSupportTextFormat() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--format", "text", file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldSupportJsonFormat() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--format", "json", file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldSupportSarifFormat() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--format", "sarif", file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldSupportValidatorsFlag() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--validators", "wellformedness", file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldSupportMultipleFiles() throws Exception {
        Path file1 = createFile("a.yml", "name: a\n");
        Path file2 = createFile("b.yml", "name: b\n");
        int exitCode = executeLint(file1.toString(), file2.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldSupportConfigFlag() throws Exception {
        Path configFile = createFile(".polychro.yml", "failFast: false\n");
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--config", configFile.toString(), file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldReturnTwoForMissingConfigFile() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--config", tempDir.resolve("missing.yml").toString(), file.toString());
        assertEquals(2, exitCode);
    }

    @Test
    void lintShouldSupportRulesetFlag() throws Exception {
        // With validator modules now on the classpath (issue #20), the ruleset
        // factory is actually instantiated when --ruleset is provided, so the
        // referenced file must exist and contain a valid ruleset.
        Path rules = createFile("custom-rules.yml", """
                rules:
                  always-pass:
                    message: "info.name is present"
                    severity: info
                    given: "$"
                    then:
                      field: "name"
                      function: defined
                """);
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--ruleset", rules.toString(), file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldSupportSchemaFlag() throws Exception {
        // With validator modules now on the classpath (issue #20), the json-schema
        // factory is actually instantiated when --schema is provided, so the
        // referenced file must exist and contain a valid schema.
        Path schemaFile = createFile("custom-schema.json", "{\"type\": \"object\"}");
        Path file = createFile("test.yml", "name: test\n");
        int exitCode = executeLint("--schema", schemaFile.toString(), file.toString());
        assertEquals(0, exitCode);
    }

    @Test
    void lintShouldResolveConfigSchemaPathRelativeToConfigFileDirectoryNotProcessCwd() throws Exception {
        // Regression test: reproduces the bug reported where
        // `polychro lint --config files/.polychro.yml files/step-4-openapi.yml` fails with
        // "Error: Schema not found on filesystem or classpath: openapi-schema.json" when run
        // from a directory other than the one containing `.polychro.yml` — even though the
        // schema file sits right next to the config. The process CWD during this JUnit run is
        // the polychro-cli module root, i.e. NOT `filesDir` below, so this only passes once
        // `schemaPath` is resolved against the config file's own directory.
        Path filesDir = tempDir.resolve("files");
        Files.createDirectories(filesDir);
        Files.writeString(filesDir.resolve("openapi-schema.json"), """
                {
                  "$schema": "https://json-schema.org/draft/2020-12/schema",
                  "type": "object",
                  "required": ["openapi", "info", "paths"],
                  "properties": {
                    "openapi": { "type": "string", "pattern": "^3\\\\." },
                    "info": { "type": "object" },
                    "paths": { "type": "object" }
                  }
                }
                """);
        Files.writeString(filesDir.resolve(".polychro.yml"), """
                validators: []
                config:
                  json-schema:
                    schemaPath: openapi-schema.json
                """);
        Files.writeString(filesDir.resolve("step-4-openapi.yml"), """
                openapi: 3.0.3
                info:
                  title: Modern Maritime Registry API
                  version: "1.0"
                paths: {}
                """);

        int exitCode = executeLint(
                "--config", filesDir.resolve(".polychro.yml").toString(),
                filesDir.resolve("step-4-openapi.yml").toString());

        assertEquals(0, exitCode);
    }

    @Test
    void buildConfigFromFlagsShouldConfigureBothSchemaModels() {
        LintCommand command = new LintCommand();
        command.schema = Path.of("custom-schema.json");

        LinterConfig config = command.buildConfigFromFlags();

        assertEquals("custom-schema.json", config.validatorConfigs().get("json-schema").get("schemaPath"));
        assertEquals("custom-schema.json",
                config.validatorConfigs().get("json-structure").get("schemaPath"));
    }

    @Test
    void buildConfigFromFlagsShouldAllowFunctionJarsWhenTheFlagIsSet() {
        LintCommand command = new LintCommand();
        command.ruleset = Path.of("rules.yml");
        command.allowFunctionJars = true;

        LinterConfig config = command.buildConfigFromFlags();

        assertEquals(true, config.validatorConfigs().get("ruleset").get("allowFunctionJars"));
    }

    @Test
    void buildConfigFromFlagsShouldPassTheWorkingDirectoryDocumentsFlag() {
        LintCommand command = new LintCommand();
        command.ruleset = Path.of("rules.yml");
        command.allowWorkingDirectoryDocuments = true;

        LinterConfig config = command.buildConfigFromFlags();

        assertEquals(true,
                config.validatorConfigs().get("ruleset").get("allowWorkingDirectoryDocuments"));
    }

    @Test
    void buildConfigFromFlagsShouldLeaveWorkingDirectoryDocumentsOffWithoutTheFlag() {
        LintCommand command = new LintCommand();
        command.ruleset = Path.of("rules.yml");

        LinterConfig config = command.buildConfigFromFlags();

        assertFalse(config.validatorConfigs().get("ruleset")
                .containsKey("allowWorkingDirectoryDocuments"));
    }

    @Test
    void buildConfigFromFlagsShouldLeaveFunctionJarsOffWithoutTheFlag() {
        LintCommand command = new LintCommand();
        command.ruleset = Path.of("rules.yml");

        LinterConfig config = command.buildConfigFromFlags();

        assertFalse(config.validatorConfigs().get("ruleset").containsKey("allowFunctionJars"));
    }

    @Test
    void lintShouldRefuseARulesetWithFunctionJarsWithoutTheFlag() throws Exception {
        Path rules = createFile("rules.yml", "functionJars:\n  - rules.jar\nrules: {}\n");
        Path file = createFile("doc.yml", "name: x\n");
        java.io.StringWriter err = new java.io.StringWriter();
        picocli.CommandLine cli = PolychroCli.buildCommandLine();
        cli.setErr(new java.io.PrintWriter(err));

        int exitCode = cli.execute("lint", "--ruleset", rules.toString(), file.toString());

        assertEquals(2, exitCode);
        assertTrue(err.toString().contains("--allow-function-jars"), err.toString());
    }

    @Test
    void withFlagsShouldAddAllowFunctionJarsToTheRulesetOfAConfigFile() {
        LintCommand command = new LintCommand();
        command.allowFunctionJars = true;
        LinterConfig loaded = new LinterConfig(List.of(), java.util.Map.of("ruleset",
                java.util.Map.of("rulesetPath", "rules.yml")), true, "json-structure");

        LinterConfig config = command.withFlags(loaded);

        assertEquals(java.util.Map.of("rulesetPath", "rules.yml", "allowFunctionJars", true),
                config.validatorConfigs().get("ruleset"));
        assertTrue(config.failFast());
        assertEquals("json-structure", config.defaultSchemaValidator());
    }

    @Test
    void withFlagsShouldLeaveAConfigFileWithoutARulesetAsItIs() {
        LintCommand command = new LintCommand();
        command.allowFunctionJars = true;
        LinterConfig loaded = new LinterConfig(List.of(), java.util.Map.of(), false, "json-schema");

        assertSame(loaded, command.withFlags(loaded));
    }

    @Test
    void withFlagsShouldLeaveAConfigFileAsItIsWithoutTheFlag() {
        LinterConfig loaded = new LinterConfig(List.of(), java.util.Map.of("ruleset",
                java.util.Map.of("rulesetPath", "rules.yml")), false, "json-schema");

        assertSame(loaded, new LintCommand().withFlags(loaded));
    }

    @Test
    void lintShouldRefuseFunctionJarsAConfigFileTriesToAllow() throws Exception {
        Path rules = createFile("rules.yml", "functionJars:\n  - rules.jar\nrules: {}\n");
        Path config = createFile("polychro.yml", "config:\n  ruleset:\n    rulesetPath: "
                + rules + "\n    allowFunctionJars: true\n");
        Path file = createFile("doc.yml", "name: x\n");
        java.io.StringWriter err = new java.io.StringWriter();
        picocli.CommandLine cli = PolychroCli.buildCommandLine();
        cli.setErr(new java.io.PrintWriter(err));

        int exitCode = cli.execute("lint", "--config", config.toString(), file.toString());

        assertEquals(2, exitCode);
        assertTrue(err.toString().contains("--allow-function-jars"), err.toString());
    }

    @Test
    void lintShouldLoadTheFunctionJarsOfAConfigFileWithTheFlag() throws Exception {
        Path rules = createFile("rules.yml", "functionJars:\n  - missing.jar\nrules: {}\n");
        Path config = createFile("polychro.yml", "config:\n  ruleset:\n    rulesetPath: " + rules + "\n");
        Path file = createFile("doc.yml", "name: x\n");
        java.io.StringWriter err = new java.io.StringWriter();
        picocli.CommandLine cli = PolychroCli.buildCommandLine();
        cli.setErr(new java.io.PrintWriter(err));

        int exitCode = cli.execute("lint", "--allow-function-jars", "--config", config.toString(),
                file.toString());

        assertEquals(2, exitCode);
        assertTrue(err.toString().contains("functionJars: no such file"), err.toString());
        assertFalse(err.toString().contains("does nothing"), err.toString());
    }

    @Test
    void withFlagsShouldAddAllowWorkingDirectoryDocumentsToTheRulesetOfAConfigFile() {
        LintCommand command = new LintCommand();
        command.allowWorkingDirectoryDocuments = true;
        LinterConfig loaded = new LinterConfig(List.of(), java.util.Map.of("ruleset",
                java.util.Map.of("rulesetPath", "rules.yml")), false, "json-schema");

        LinterConfig config = command.withFlags(loaded);

        assertEquals(java.util.Map.of("rulesetPath", "rules.yml",
                "allowWorkingDirectoryDocuments", true), config.validatorConfigs().get("ruleset"));
    }

    @Test
    void withFlagsShouldAddBothFlagsToTheRulesetOfAConfigFile() {
        LintCommand command = new LintCommand();
        command.allowFunctionJars = true;
        command.allowWorkingDirectoryDocuments = true;
        LinterConfig loaded = new LinterConfig(List.of(), java.util.Map.of("ruleset",
                java.util.Map.of("rulesetPath", "rules.yml")), false, "json-schema");

        LinterConfig config = command.withFlags(loaded);

        assertEquals(java.util.Map.of("rulesetPath", "rules.yml", "allowFunctionJars", true,
                "allowWorkingDirectoryDocuments", true), config.validatorConfigs().get("ruleset"));
    }

    @Test
    void withFlagsShouldLeaveAConfigFileWithoutARulesetAsItIsForWorkingDirectoryDocuments() {
        LintCommand command = new LintCommand();
        command.allowWorkingDirectoryDocuments = true;
        LinterConfig loaded = new LinterConfig(List.of(), java.util.Map.of(), false, "json-schema");

        assertSame(loaded, command.withFlags(loaded));
    }

    @Test
    void lintShouldWarnWhenAConfigFileHasNoRulesetForTheWorkingDirectoryDocumentsFlag()
            throws Exception {
        Path config = createFile("polychro.yml", "validators: []\n");
        Path file = createFile("doc.yml", "name: x\n");
        java.io.StringWriter err = new java.io.StringWriter();
        picocli.CommandLine cli = PolychroCli.buildCommandLine();
        cli.setErr(new java.io.PrintWriter(err));

        cli.execute("lint", "--allow-working-directory-documents", "--config", config.toString(),
                file.toString());

        assertTrue(err.toString().contains("--allow-working-directory-documents does nothing"),
                err.toString());
        assertFalse(err.toString().contains("--allow-function-jars"), err.toString());
    }

    @Test
    void lintShouldWarnWhenAConfigFileHasNoRulesetForTheFlag() throws Exception {
        Path config = createFile("polychro.yml", "validators: []\n");
        Path file = createFile("doc.yml", "name: x\n");
        java.io.StringWriter err = new java.io.StringWriter();
        picocli.CommandLine cli = PolychroCli.buildCommandLine();
        cli.setErr(new java.io.PrintWriter(err));

        cli.execute("lint", "--allow-function-jars", "--config", config.toString(), file.toString());

        assertTrue(err.toString().contains("--allow-function-jars does nothing"), err.toString());
    }

    @Test
    void buildConfigFromFlagsShouldDefaultToJsonSchemaWhenFlagNotProvided() {
        LintCommand command = new LintCommand();

        LinterConfig config = command.buildConfigFromFlags();

        assertEquals("json-schema", config.defaultSchemaValidator());
    }

    @Test
    void buildConfigFromFlagsShouldRespectDefaultSchemaValidatorFlag() {
        LintCommand command = new LintCommand();
        command.defaultSchemaValidator = "json-structure";

        LinterConfig config = command.buildConfigFromFlags();

        assertEquals("json-structure", config.defaultSchemaValidator());
    }

    @Test
    void buildConfigFromFlagsShouldFallBackToJsonSchemaWhenFlagIsBlank() {
        LintCommand command = new LintCommand();
        command.defaultSchemaValidator = "  ";

        LinterConfig config = command.buildConfigFromFlags();

        assertEquals("json-schema", config.defaultSchemaValidator());
    }

    @Test
    void lintShouldReturnTwoForUnparsableFile() throws Exception {
        Path file = createFile("bad.json", "{invalid json content!!!");
        int exitCode = executeLint(file.toString());
        assertEquals(2, exitCode);
    }

    @Test
    void computeExitCodeShouldReturnZeroForEmpty() {
        assertEquals(0, LintCommand.computeExitCode(List.of()));
    }

    @Test
    void computeExitCodeShouldReturnOneForWarningsOnly() {
        Diagnostic warn = new Diagnostic(Severity.WARN, "c", "msg", null, null);
        assertEquals(1, LintCommand.computeExitCode(List.of(warn)));
    }

    @Test
    void computeExitCodeShouldReturnTwoForErrors() {
        Diagnostic error = new Diagnostic(Severity.ERROR, "c", "msg", null, null);
        assertEquals(2, LintCommand.computeExitCode(List.of(error)));
    }

    @Test
    void computeExitCodeShouldReturnZeroForInfoOnly() {
        // Issue #20: INFO/HINT diagnostics should not drive a non-zero exit code,
        // otherwise advisory output (e.g. checkov-not-installed) breaks CI when
        // there is nothing actually wrong with the document.
        Diagnostic info = new Diagnostic(Severity.INFO, "c", "msg", null, null);
        assertEquals(0, LintCommand.computeExitCode(List.of(info)));
    }

    @Test
    void computeExitCodeShouldReturnZeroForHintOnly() {
        Diagnostic hint = new Diagnostic(Severity.HINT, "c", "msg", null, null);
        assertEquals(0, LintCommand.computeExitCode(List.of(hint)));
    }

    @Test
    void resolveFormatterShouldReturnTextByDefault() {
        assertInstanceOf(TextFormatter.class, LintCommand.resolveFormatter("text"));
    }

    @Test
    void resolveFormatterShouldReturnJson() {
        assertInstanceOf(JsonFormatter.class, LintCommand.resolveFormatter("json"));
    }

    @Test
    void resolveFormatterShouldReturnSarif() {
        assertInstanceOf(SarifFormatter.class, LintCommand.resolveFormatter("sarif"));
    }

    @Test
    void resolveFormatterShouldReturnTextForUnknown() {
        assertInstanceOf(TextFormatter.class, LintCommand.resolveFormatter("unknown"));
    }

    private int executeLint(String... args) {
        String[] fullArgs = new String[args.length + 1];
        fullArgs[0] = "lint";
        System.arraycopy(args, 0, fullArgs, 1, args.length);
        return PolychroCli.execute(fullArgs);
    }

    private Path createFile(String name, String content) throws Exception {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content);
        return file;
    }
}
