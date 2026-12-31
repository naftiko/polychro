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

import io.polychro.spi.Document;
import io.polychro.spi.Validator;
import io.polychro.spi.ValidatorConfig;
import io.polychro.spi.ValidatorFactory;

import java.nio.file.Path;
import java.util.Set;

/**
 * Factory for creating {@link RulesetValidator} instances.
 * <p>
 * Discovered via {@link java.util.ServiceLoader} registration.
 * Configuration accepts:
 * <ul>
 *   <li>{@code rulesetPath} — file path to the Spectral-format YAML ruleset</li>
 *   <li>{@code rulesetContent} — inline YAML content (alternative to path)</li>
 *   <li>{@code rulesetBaseDir} — the directory inline {@code rulesetContent} reads its
 *       {@code $document} options and {@code extends} from, as if it were a ruleset file there.
 *       Without it, a file-system {@code $document} in inline content fails.</li>
 *   <li>{@code allowWorkingDirectoryDocuments} — whether a {@code $document} option may also read
 *       a file inside the working directory, outside the ruleset's directory (default: false).
 *       A {@code .polychro.yml} can't set it: only the caller can, such as the CLI's
 *       {@code --allow-working-directory-documents}.</li>
 *   <li>{@code includeNonRecommended} — whether to enable non-recommended rules (default: false)</li>
 * </ul>
 */
public class RulesetValidatorFactory implements ValidatorFactory {

    /**
     * Formats this factory advertises as supported.
     *
     * <p>{@code json}, {@code yaml} and {@code xml} are parsed into a Jackson tree directly by
     * {@code polychro-api}, and JSONPath {@code given} expressions (e.g. {@code $.info.name}) are
     * evaluated against that tree.
     *
     * <p>{@code markdown} and {@code html} are projected into a structured tree by a
     * {@link io.polychro.spi.DocumentEnricher} registered by the {@code polychro-markdown} /
     * {@code polychro-html} modules (discovered via {@link java.util.ServiceLoader} in
     * {@link Document#fromString(String, String, String)}). When the corresponding module is on
     * the classpath, JSONPath {@code given} expressions traverse the projected structure
     * (e.g. {@code $.document.blocks[*]} for Markdown, {@code $.document.nodes[*]} for html) and
     * carry a resolved {@link io.polychro.spi.SourceRange}. Absent that module, the document falls
     * back to a raw {@code TextNode} and a ruleset scoped to those formats produces no matches —
     * a graceful degradation, not an error.
     */
    private static final Set<String> SUPPORTED_FORMATS = Set.of(
            "json", "yaml", "xml", "markdown", "html");
    private static final RulesetParser PARSER = new RulesetParser();
    private static final RulesetComposer COMPOSER = new RulesetComposer(PARSER);

    @Override
    public String name() {
        return "ruleset";
    }

    @Override
    public Set<String> supportedFormats() {
        return SUPPORTED_FORMATS;
    }

    @Override
    public Validator create(ValidatorConfig config) {
        boolean includeNonRecommended = config.get("includeNonRecommended", Boolean.class)
                .orElse(false);

        // Off unless asked for: a ruleset's functionJars run Java code unsandboxed
        boolean allowFunctionJars = config.get("allowFunctionJars", Boolean.class).orElse(false);

        Ruleset ruleset = loadRuleset(config);
        return new RulesetValidator(ruleset, includeNonRecommended, allowFunctionJars);
    }

    private Ruleset loadRuleset(ValidatorConfig config) {
        boolean workingDirectoryDocuments = config.get("allowWorkingDirectoryDocuments", Boolean.class)
                .orElse(false);
        RulesetParser parser = workingDirectoryDocuments
                ? PARSER.withWorkingDirectoryDocuments(true) : PARSER;
        RulesetComposer composer = workingDirectoryDocuments ? new RulesetComposer(parser) : COMPOSER;

        var pathOpt = config.get("rulesetPath", String.class);
        if (pathOpt.isPresent()) {
            Path rulesetPath = Path.of(pathOpt.get());
            Ruleset ruleset = parser.parse(rulesetPath);
            Path baseDir = rulesetPath.toAbsolutePath().getParent();
            return composer.compose(ruleset, baseDir, rulesetPath.normalize().toString());
        }

        var contentOpt = config.get("rulesetContent", String.class);
        if (contentOpt.isPresent()) {
            var baseDirOpt = config.get("rulesetBaseDir", String.class);
            if (baseDirOpt.isPresent()) {
                Path baseDir = Path.of(baseDirOpt.get()).toAbsolutePath().normalize();
                return composer.compose(parser.parse(contentOpt.get(), baseDir), baseDir);
            }
            return composer.compose(parser.parse(contentOpt.get()));
        }

        var ruleset = config.get("ruleset", Ruleset.class);
        if (ruleset.isPresent()) {
            return COMPOSER.compose(ruleset.get());
        }

        // Use IllegalArgumentException (consistent with JsonSchemaValidatorFactory and
        // JsonStructureValidatorFactory) so the Linter.Builder can recognize this as
        // a "missing-config" signal and silently skip the factory when it was
        // auto-discovered without user-supplied configuration. See issue #20.
        throw new IllegalArgumentException(
                "RulesetValidatorFactory requires either 'rulesetPath', 'rulesetContent' or 'ruleset' in config");
    }
}
