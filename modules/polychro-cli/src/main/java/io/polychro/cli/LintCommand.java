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

import io.polychro.core.AgentFormatter;
import io.polychro.core.DiagnosticFormatter;
import io.polychro.core.JsonFormatter;
import io.polychro.core.Linter;
import io.polychro.core.LinterConfig;
import io.polychro.core.SarifFormatter;
import io.polychro.core.TextFormatter;
import io.polychro.spi.Diagnostic;
import io.polychro.spi.Document;
import io.polychro.spi.Severity;
import picocli.CommandLine;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The {@code lint} subcommand — validates one or more files.
 * <p>
 * Exit codes:
 * <ul>
 *   <li>0 — no issues found</li>
 *   <li>1 — warnings only</li>
 *   <li>2 — errors found</li>
 * </ul>
 */
@CommandLine.Command(
        name = "lint",
        mixinStandardHelpOptions = true,
        description = "Lint one or more YAML/JSON/XML/Markdown/HTML files"
)
public class LintCommand implements Runnable {

    @CommandLine.Parameters(
            paramLabel = "FILE",
            description = "Files to lint",
            arity = "1..*"
    )
    List<Path> files;

    @CommandLine.Option(
            names = {"--format", "-f"},
            description = "Output format: text, json, sarif, agent (default: text)",
            defaultValue = "text"
    )
    String format;

    @CommandLine.Option(
            names = {"--validators", "-v"},
            description = "Comma-separated list of validators to enable",
            split = ","
    )
    List<String> validators;

    @CommandLine.Option(
            names = {"--ruleset", "-r"},
            description = "Path to custom ruleset file"
    )
    Path ruleset;

    @CommandLine.Option(
            names = {"--allow-function-jars"},
            description = "Let the ruleset load the Java functions of its functionJars. Their code"
                    + " runs unsandboxed, with your rights: use only rulesets you trust. It covers the"
                    + " rulesets it extends too, and jars anywhere on this computer"
    )
    boolean allowFunctionJars;

    @CommandLine.Option(
            names = {"--allow-working-directory-documents"},
            description = "Let a $document option of the ruleset also read files inside the working"
                    + " directory, outside the ruleset's own directory. Use only rulesets you trust."
                    + " It covers the rulesets it extends too"
    )
    boolean allowWorkingDirectoryDocuments;

    @CommandLine.Option(
            names = {"--schema", "-s"},
            description = "Path to custom schema file"
    )
    Path schema;

    @CommandLine.Option(
            names = {"--default-schema-validator"},
            description = "Default schema-model validator when the document does not declare a $schema "
                    + "(json-schema or json-structure, default: json-schema)",
            defaultValue = "json-schema"
    )
    String defaultSchemaValidator;

    @CommandLine.Option(
            names = {"--config", "-c"},
            description = "Path to .polychro.yml config file"
    )
    Path config;

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    @Override
    public void run() {
        int exitCode = execute();
        throw new ExitException(exitCode);
    }

    int execute() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        Linter linter = buildLinter(err);
        if (linter == null) {
            return 2;
        }

        List<Diagnostic> allDiagnostics = new ArrayList<>();

        for (Path file : files) {
            if (!Files.exists(file)) {
                err.println("Error: file not found: " + file);
                return 2;
            }
            Document doc = loadDocument(file, err);
            if (doc == null) {
                return 2;
            }
            // Each result names its file, as the user gave it (issue #184).
            for (Diagnostic diagnostic : linter.lint(doc)) {
                allDiagnostics.add(diagnostic.withFile(file.toString()));
            }
        }

        DiagnosticFormatter formatter = resolveFormatter(format);
        out.print(formatter.format(allDiagnostics));
        out.flush();

        return computeExitCode(allDiagnostics);
    }

    Linter buildLinter(PrintWriter err) {
        Linter.Builder builder = Linter.builder();

        if (config != null) {
            if (!Files.exists(config)) {
                err.println("Error: config file not found: " + config);
                return null;
            }
            LinterConfig loaded = LinterConfig.load(config);
            if (!loaded.validatorConfigs().containsKey("ruleset")) {
                if (allowFunctionJars) {
                    err.println("Warning: --allow-function-jars does nothing: " + config
                            + " has no ruleset config");
                }
                if (allowWorkingDirectoryDocuments) {
                    err.println("Warning: --allow-working-directory-documents does nothing: "
                            + config + " has no ruleset config");
                }
            }
            builder.config(withFlags(loaded));
        } else {
            LinterConfig linterConfig = buildConfigFromFlags();
            builder.config(linterConfig);
        }

        return builder.build();
    }

    /**
     * A config file's settings, with {@code --allow-function-jars} and
     * {@code --allow-working-directory-documents} added to its ruleset: a config file can't allow
     * either by itself (see {@link LinterConfig#ALLOW_FUNCTION_JARS} and
     * {@link LinterConfig#ALLOW_WORKING_DIRECTORY_DOCUMENTS}).
     */
    LinterConfig withFlags(LinterConfig loaded) {
        if (!(allowFunctionJars || allowWorkingDirectoryDocuments)
                || !loaded.validatorConfigs().containsKey("ruleset")) {
            return loaded;
        }
        java.util.Map<String, java.util.Map<String, Object>> configs =
                new java.util.LinkedHashMap<>(loaded.validatorConfigs());
        java.util.Map<String, Object> rulesetConfig = new java.util.LinkedHashMap<>(configs.get("ruleset"));
        if (allowFunctionJars) {
            rulesetConfig.put(LinterConfig.ALLOW_FUNCTION_JARS, true);
        }
        if (allowWorkingDirectoryDocuments) {
            rulesetConfig.put(LinterConfig.ALLOW_WORKING_DIRECTORY_DOCUMENTS, true);
        }
        configs.put("ruleset", rulesetConfig);
        return new LinterConfig(loaded.validators(), configs, loaded.failFast(),
                loaded.defaultSchemaValidator());
    }

    LinterConfig buildConfigFromFlags() {
        List<String> validatorList = validators != null ? validators : List.of();
        java.util.Map<String, java.util.Map<String, Object>> configMap = new java.util.LinkedHashMap<>();

        if (ruleset != null) {
            // RulesetValidatorFactory expects the key 'rulesetPath' (not 'path').
            // See io.polychro.ruleset.RulesetValidatorFactory#loadRuleset. Fixed
            // as part of issue #20: the previous 'path' key was silently ignored,
            // so even when the validator factory was on the classpath it would
            // never see a ruleset and would fail with a missing-config error.
            java.util.Map<String, Object> rulesetConfig = new java.util.LinkedHashMap<>();
            rulesetConfig.put("rulesetPath", ruleset.toString());
            if (allowFunctionJars) {
                rulesetConfig.put(LinterConfig.ALLOW_FUNCTION_JARS, true);
            }
            if (allowWorkingDirectoryDocuments) {
                rulesetConfig.put(LinterConfig.ALLOW_WORKING_DIRECTORY_DOCUMENTS, true);
            }
            configMap.put("ruleset", rulesetConfig);
        }
        if (schema != null) {
            java.util.Map<String, Object> schemaConfig = java.util.Map.of("schemaPath", schema.toString());
            configMap.put("json-schema", schemaConfig);
            configMap.put("json-structure", schemaConfig);
        }

        String resolvedDefault = (defaultSchemaValidator != null && !defaultSchemaValidator.isBlank())
                ? defaultSchemaValidator
                : "json-schema";
        return new LinterConfig(validatorList, configMap, false, resolvedDefault);
    }

    static DiagnosticFormatter resolveFormatter(String format) {
        return switch (format.toLowerCase()) {
            case "json" -> new JsonFormatter();
            case "sarif" -> new SarifFormatter();
            case "agent" -> new AgentFormatter();
            default -> new TextFormatter();
        };
    }

    static Document loadDocument(Path file, PrintWriter err) {
        try {
            // Read the whole file into memory. The lint CLI targets configuration-class
            // documents (OpenAPI / AsyncAPI / JSON-Schema rulesets, etc.) which are
            // typically a few hundred KB at most, so streaming parse is not worth the
            // extra complexity here. Streaming would also break the format auto-detection
            // path which inspects the leading characters of the content.
            return Document.fromString(Files.readString(file), null, file.toString());
        } catch (Exception e) {
            err.println("Error: failed to parse " + file + ": " + e.getMessage());
            return null;
        }
    }

    static int computeExitCode(List<Diagnostic> diagnostics) {
        if (diagnostics.isEmpty()) {
            return 0;
        }
        boolean hasError = diagnostics.stream()
                .anyMatch(d -> d.severity() == Severity.ERROR);
        if (hasError) {
            return 2;
        }
        boolean hasWarning = diagnostics.stream()
                .anyMatch(d -> d.severity() == Severity.WARN);
        if (hasWarning) {
            return 1;
        }
        // Only INFO / HINT diagnostics: nothing actionable, treat as success.
        // See issue #20 — checkov-not-installed surfaces as INFO and should not
        // fail the exit code.
        return 0;
    }
}
