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

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * A parsed Spectral-format ruleset.
 *
 * @param extendsRefs           list of base ruleset paths to inherit from
 * @param aliases               global alias map (alias name → JSONPath expression)
 * @param overrides             list of file-scoped rule overrides
 * @param formats               list of document format identifiers this ruleset applies to
 *                              ({@code null} when the {@code formats:} key is entirely omitted —
 *                              distinct from an explicit, non-null empty list. Mirrors
 *                              {@link Rule#formats()}: an omitted top-level {@code formats:}
 *                              leaves every unscoped rule format-agnostic (matches every
 *                              document), while an explicit {@code formats: []} is a deliberate
 *                              restriction that makes every unscoped rule match no document —
 *                              collapsing both to an empty list here would silently run rules
 *                              that Spectral disables)
 * @param functions             list of the custom functions'
 * @param rules                 rule definitions keyed by rule name
 * @param documentationUrl      base URL for rule documentation
 * @param extendsSeverities     ref → severity ({@code off}/{@code recommended}/{@code all}) for
 *                              every {@code extends} entry written in the tuple form
 *                              ({@code ["ref", "severity"]}, naftiko/polychro#84). A ref with no
 *                              entry here was a bare string (or an unrecognized severity marker)
 *                              and carries no explicit severity — mirrors Spectral, where only an
 *                              explicit tuple marker touches the inherited rules' enablement.
 *                              Keyed by the literal ref string (as it appears in
 *                              {@link #extendsRefs()}), not by any resolved path.
 * @param functionJars          absolute paths of the jars whose {@link FunctionProvider}s add Java
 *                              functions ({@code functionJars:}, resolved like
 *                              {@code functionsDir}), with those of the rulesets it extends once
 *                              composed. They load only when the caller allows them (see
 *                              {@link FunctionJars})
 */
public record Ruleset(
        List<String> extendsRefs,
        Map<String, String> aliases,
        List<RulesetOverride> overrides,
        List<String> formats,
        List<Function> functions,
        Map<String, Rule> rules,
        String documentationUrl,
        Map<String, String> extendsSeverities,
        List<Path> functionJars
) {
    public Ruleset {
        extendsRefs = extendsRefs != null ? List.copyOf(extendsRefs) : List.of();
        aliases = aliases != null ? Map.copyOf(aliases) : Map.of();
        overrides = overrides != null ? List.copyOf(overrides) : List.of();
        formats = formats != null ? List.copyOf(formats) : null;
        functions = functions != null ? List.copyOf(functions) : List.of();
        rules = rules != null ? Map.copyOf(rules) : Map.of();
        extendsSeverities = extendsSeverities != null ? Map.copyOf(extendsSeverities) : Map.of();
        functionJars = functionJars != null ? List.copyOf(functionJars) : List.of();
    }

    /**
     * Backward-compatible constructor for callers built before {@code functionJars}
     * (naftiko/polychro#247): equivalent to declaring no jar.
     */
    public Ruleset(List<String> extendsRefs, Map<String, String> aliases, List<RulesetOverride> overrides,
            List<String> formats, List<Function> functions, Map<String, Rule> rules, String documentationUrl,
            Map<String, String> extendsSeverities) {
        this(extendsRefs, aliases, overrides, formats, functions, rules, documentationUrl,
                extendsSeverities, List.of());
    }

    /**
     * Backward-compatible constructor for callers built before {@code extendsSeverities}
     * (naftiko/polychro#84) — equivalent to passing an empty severity map, i.e. every
     * {@code extends} ref behaves as a bare reference with no explicit severity marker.
     */
    public Ruleset(List<String> extendsRefs, Map<String, String> aliases, List<RulesetOverride> overrides,
            List<String> formats, List<Function> functions, Map<String, Rule> rules, String documentationUrl) {
        this(extendsRefs, aliases, overrides, formats, functions, rules, documentationUrl, Map.of(),
                List.of());
    }
}
