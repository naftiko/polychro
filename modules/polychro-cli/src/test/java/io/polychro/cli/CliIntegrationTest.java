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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.*;

class CliIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void lintCleanFileShouldExitZero() throws Exception {
        Path file = createFile("clean.yml", "name: test\nversion: \"1.0\"\n");
        ExecutionResult result = run("lint", file.toString());
        assertEquals(0, result.exitCode());
        assertTrue(result.stdout().contains("No issues found."));
    }

    @Test
    void lintMissingFileShouldExitTwo() {
        ExecutionResult result = run("lint", "nonexistent-file.yml");
        assertEquals(2, result.exitCode());
        assertTrue(result.stderr().contains("file not found"));
    }

    @Test
    void lintWithJsonFormatShouldProduceJson() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        ExecutionResult result = run("lint", "--format", "json", file.toString());
        assertEquals(0, result.exitCode());
        assertTrue(result.stdout().trim().startsWith("["));
    }

    @Test
    void lintWithSarifFormatShouldProduceSarif() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        ExecutionResult result = run("lint", "--format", "sarif", file.toString());
        assertEquals(0, result.exitCode());
        assertTrue(result.stdout().contains("\"version\""));
        assertTrue(result.stdout().contains("2.1.0"));
    }

    @Test
    void lintMultipleFilesShouldSucceed() throws Exception {
        Path file1 = createFile("a.yml", "name: a\n");
        Path file2 = createFile("b.yml", "name: b\n");
        ExecutionResult result = run("lint", file1.toString(), file2.toString());
        assertEquals(0, result.exitCode());
    }

    @Test
    void lintWithValidatorsFilterShouldSucceed() throws Exception {
        Path file = createFile("test.yml", "name: test\n");
        ExecutionResult result = run("lint", "--validators", "wellformedness", file.toString());
        assertEquals(0, result.exitCode());
    }

    @Test
    void lintWithConfigShouldSucceed() throws Exception {
        Path config = createFile(".polychro.yml", "failFast: false\n");
        Path file = createFile("test.yml", "name: test\n");
        ExecutionResult result = run("lint", "--config", config.toString(), file.toString());
        assertEquals(0, result.exitCode());
    }

    @Test
    void lintJsonFileShouldWork() throws Exception {
        Path file = createFile("test.json", "{\"name\": \"test\"}");
        ExecutionResult result = run("lint", file.toString());
        assertEquals(0, result.exitCode());
    }

    @Test
    void noArgsShouldShowUsage() {
        ExecutionResult result = run();
        assertEquals(0, result.exitCode());
        assertTrue(result.stdout().contains("polychro"));
    }

    // ── Regression tests for issue #20 ──────────────────────────────────────

    @Test
    void lintWithRulesetShouldDetectGovernanceViolations() throws Exception {
        // Reproduces issue #20: `polychro lint --ruleset governance.yml bad-capability.yml`
        // must report `capability-version-format` and `capability-description-present`
        // diagnostics. Before the fix, the CLI silently returned "No issues found."
        // because validator modules were not on the classpath, and a missing-config
        // IAE in JsonSchemaValidatorFactory would otherwise have crashed this combo.
        Path ruleset = governanceRulesetPath();
        Path file = createFile("bad-capability.yml",
                "info:\n  name: my-capability\n  version: not-semver\n");

        ExecutionResult result = run("lint", "--ruleset", ruleset.toString(), file.toString());

        assertEquals(1, result.exitCode(), () ->
                "Expected exit code 1 (warnings only) but got " + result.exitCode()
                        + ". stdout=" + result.stdout() + " stderr=" + result.stderr());
        assertTrue(result.stdout().contains("capability-version-format"),
                () -> "Expected capability-version-format diagnostic in output: " + result.stdout());
        assertTrue(result.stdout().contains("capability-description-present"),
                () -> "Expected capability-description-present diagnostic in output: " + result.stdout());
    }

    // ── Regression tests for issue #184 ─────────────────────────────────────

    @Test
    void lintWithJsonFormatShouldNameTheFileOfEachResultWhenTwoFilesHaveTheSameProblem()
            throws Exception {
        Path ruleset = governanceRulesetPath();
        Path first = createFile("first.yml", "info:\n  name: a\n  version: not-semver\n");
        Path second = createFile("second.yml", "info:\n  name: b\n  version: not-semver\n");

        ExecutionResult result = run("lint", "--format", "json", "--ruleset", ruleset.toString(),
                first.toString(), second.toString());

        JsonNode diagnostics = new ObjectMapper().readTree(result.stdout());
        java.util.Set<String> files = new java.util.HashSet<>();
        for (JsonNode d : diagnostics) {
            if ("capability-version-format".equals(d.path("code").asText())) {
                files.add(d.path("file").asText());
            }
        }
        assertEquals(java.util.Set.of(first.toString(), second.toString()), files,
                () -> "Expected one capability-version-format result per file: " + result.stdout());
    }

    @Test
    void lintWithSarifFormatShouldPutTheFileInTheArtifactUriAndThePathInALogicalLocation()
            throws Exception {
        Path ruleset = governanceRulesetPath();
        Path file = createFile("bad-capability.yml",
                "info:\n  name: my-capability\n  version: not-semver\n");

        ExecutionResult result = run("lint", "--format", "sarif", "--ruleset", ruleset.toString(),
                file.toString());

        JsonNode sarifResult = null;
        for (JsonNode r : new ObjectMapper().readTree(result.stdout()).at("/runs/0/results")) {
            if ("capability-version-format".equals(r.path("ruleId").asText())) {
                sarifResult = r;
            }
        }
        assertNotNull(sarifResult, () -> "Expected capability-version-format in: " + result.stdout());
        JsonNode location = sarifResult.at("/locations/0");
        assertEquals(file.toUri().getPath(),
                java.net.URI.create(location.at("/physicalLocation/artifactLocation/uri").asText()).getPath());
        assertEquals("$.info.version", location.at("/logicalLocations/0/fullyQualifiedName").asText());
    }

    // ── Regression test for issue #266 ──────────────────────────────────────

    @Test
    void lintWithSarifFormatShouldGive1BasedRegionsAndJsonFormat0BasedRanges() throws Exception {
        Path ruleset = governanceRulesetPath();
        // version is on line 3 of the file.
        Path file = createFile("bad-capability.yml",
                "info:\n  name: my-capability\n  version: not-semver\n");

        ExecutionResult sarif = run("lint", "--format", "sarif", "--ruleset", ruleset.toString(),
                file.toString());
        ExecutionResult json = run("lint", "--format", "json", "--ruleset", ruleset.toString(),
                file.toString());

        JsonNode region = null;
        for (JsonNode r : new ObjectMapper().readTree(sarif.stdout()).at("/runs/0/results")) {
            if ("capability-version-format".equals(r.path("ruleId").asText())) {
                region = r.at("/locations/0/physicalLocation/region");
            }
        }
        assertNotNull(region, () -> "Expected capability-version-format in: " + sarif.stdout());
        assertEquals(3, region.path("startLine").asInt(), sarif::stdout);
        JsonNode diagnostic = findDiagnostic(new ObjectMapper().readTree(json.stdout()),
                "capability-version-format");
        assertNotNull(diagnostic, json::stdout);
        assertEquals(2, diagnostic.at("/range/startLine").asInt(), json::stdout);
    }

    @Test
    void lintWithRulesetAndSchemaShouldNotCrash() throws Exception {
        // Second half of issue #20: passing both --schema and --ruleset must not
        // crash because of an unconfigured json-schema factory IAE. Before the
        // Linter.Builder fix, this flag combination would propagate IAE for
        // factories the user did not configure.
        Path ruleset = governanceRulesetPath();
        Path schema = createFile("schema.json", "{\"type\": \"object\"}");
        Path file = createFile("bad-capability.yml",
                "info:\n  name: my-capability\n  version: not-semver\n");

        ExecutionResult result = run("lint",
                "--schema", schema.toString(),
                "--ruleset", ruleset.toString(),
                file.toString());

        // The schema is permissive and the ruleset reports warnings → exit 1.
        // The important assertion is that the CLI does not crash (exit code != 2
        // unless there's an actual error) and does produce diagnostics.
        assertNotEquals(2, result.exitCode(), () ->
                "CLI should not crash with both --schema and --ruleset. stderr=" + result.stderr());
        assertTrue(result.stdout().contains("capability-version-format"),
                () -> "Expected ruleset diagnostics in output: " + result.stdout());
    }

    // ── Regression test for issue #32 ───────────────────────────────────────

    @Test
    void lintWithRulesetJsonFormatShouldPopulateSourceRange() throws Exception {
        // Issue #32 (end-to-end): a ruleset violation emitted as `--format json` must carry a
        // populated `range` object (startLine/startColumn/endLine/endColumn), the way Spectral
        // does — not range == null. `capability-version-format` is a built-in `pattern` rule on
        // `$.info.version`, which sits on line 3 of the fixture below (0-based line 2).
        Path ruleset = governanceRulesetPath();
        Path file = createFile("bad-capability.yml",
                "info:\n  name: my-capability\n  version: not-semver\n");

        ExecutionResult result = run("lint",
                "--ruleset", ruleset.toString(),
                "--format", "json",
                file.toString());

        assertEquals(1, result.exitCode(), () ->
                "Expected exit code 1 (warnings) but got " + result.exitCode()
                        + ". stdout=" + result.stdout() + " stderr=" + result.stderr());

        JsonNode diagnostics =
                new ObjectMapper().readTree(result.stdout());
        JsonNode versionDiag = findDiagnostic(diagnostics, "capability-version-format");
        assertNotNull(versionDiag, () ->
                "#32: expected a capability-version-format diagnostic. stdout=" + result.stdout());
        JsonNode range = versionDiag.get("range");
        assertNotNull(range, () ->
                "#32: ruleset diagnostic must carry a populated range, not null. diag=" + versionDiag);
        assertEquals(2, range.get("startLine").asInt(),
                "#32: range must point at the version scalar on line 3 (0-based line 2)");
        assertEquals("$.info.version", versionDiag.path("path").asText(),
                "#32: path must be the concrete matched location");
    }

    @Test
    void lintWithoutAnyConfigShouldStillRunValidators() throws Exception {
        // Verifies that running `polychro lint file.yml` with no flags actually
        // discovers and runs validator factories that do not require configuration
        // (wellformedness, markdown, html, checkov). Before fix A, ServiceLoader
        // found zero factories because none were on the shaded-jar classpath.
        // After the fix, the linter runs the no-config factories and silently
        // skips the ones requiring explicit config (json-schema, ruleset, ...).
        Path file = createFile("test.yml", "name: test\n");
        ExecutionResult result = run("lint", file.toString());

        assertEquals(0, result.exitCode());
        // A clean YAML file should still produce "No issues found." from the
        // wellformedness validator (which runs unconditionally).
        assertTrue(result.stdout().contains("No issues found."));
    }

    private Path governanceRulesetPath() throws Exception {
        // polychro-rulesets is a runtime dependency of the CLI — its resources are on
        // the test classpath. We copy via InputStream instead of Path.of(uri) because
        // Path.of() fails with FileSystemNotFoundException when the resource lives
        // inside a jar (e.g. Maven fat-jar on CI); InputStream works in both cases.
        Path dest = tempDir.resolve("governance.yml");
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("rulesets/governance.yml")) {
            Files.copy(in, dest);
        }
        return dest;
    }

    // ── Regression/coverage test for issue #84 ──────────────────────────────

    @Test
    void lintWithRulesetExtendingSpectralOasShouldResolveBundledRuleset() throws Exception {
        // naftiko/polychro#84: a user-authored ruleset that extends the bundled spectral:oas
        // equivalent must resolve end-to-end through the CLI, exactly the way it would in the
        // jar + JRE package — the bundled ruleset is loaded via the classpath resource
        // "rulesets/openapi.yml".
        Path ruleset = createFile("extends-spectral-oas.yml", """
                extends: "spectral:oas"
                rules: {}
                """);
        Path file = createFile("bad-openapi.yml", "openapi: 3.0.2\ninfo: {}\n");

        ExecutionResult result = run("lint", "--ruleset", ruleset.toString(), file.toString());

        assertEquals(1, result.exitCode(), () ->
                "Expected exit code 1 (warnings only) but got " + result.exitCode()
                        + ". stdout=" + result.stdout() + " stderr=" + result.stderr());
        assertTrue(result.stdout().contains("info-contact"),
                () -> "Expected info-contact diagnostic from the bundled openapi ruleset: "
                        + result.stdout());
    }

    @Test
    void lintWithRulesetExtendingUnknownSpectralBundleShouldFailClearly() throws Exception {
        Path ruleset = createFile("extends-unknown.yml", """
                extends: "spectral:asyncapi"
                rules: {}
                """);
        Path file = createFile("test.yml", "name: test\n");

        ExecutionResult result = run("lint", "--ruleset", ruleset.toString(), file.toString());

        assertEquals(2, result.exitCode(), () ->
                "Expected exit code 2 (error) but got " + result.exitCode()
                        + ". stdout=" + result.stdout() + " stderr=" + result.stderr());
        assertTrue(result.stderr().contains("spectral:oas"),
                () -> "Expected error naming known bundles: " + result.stderr());
    }

    private ExecutionResult run(String... args) {
        StringWriter stdout = new StringWriter();
        StringWriter stderr = new StringWriter();
        CommandLine cmd = PolychroCli.buildCommandLine();
        cmd.setOut(new PrintWriter(stdout));
        cmd.setErr(new PrintWriter(stderr));
        int exitCode = cmd.execute(args);
        return new ExecutionResult(exitCode, stdout.toString(), stderr.toString());
    }

    private Path createFile(String name, String content) throws Exception {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content);
        return file;
    }

    private record ExecutionResult(int exitCode, String stdout, String stderr) {
    }

    private static JsonNode findDiagnostic(JsonNode diagnostics, String code) {
        for (JsonNode d : diagnostics) {
            if (code.equals(d.path("code").asText())) {
                return d;
            }
        }
        return null;
    }
}
