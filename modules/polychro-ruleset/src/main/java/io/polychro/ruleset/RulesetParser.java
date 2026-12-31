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

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.polychro.ruleset.utils.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOError;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Parses Spectral-format ruleset YAML files into {@link Ruleset} records.
 *
 * <p>A value of {@code functionOptions} written {@code { $document: <path> }} is replaced by the
 * parsed YAML or JSON file it names (naftiko/polychro#258). Where that file may be:
 * <ul>
 *   <li>A ruleset file reads from its own directory, also when reached through {@code extends}.
 *       The file must stay inside that directory once symbolic links are resolved.</li>
 *   <li>A bundled ruleset reads from its own classpath directory.</li>
 *   <li>Inline ruleset content has no directory: it reads a file only from a base directory
 *       passed to {@link #parse(String, Path)}. {@link #parse(String)} fails on a file-system
 *       {@code $document}.</li>
 *   <li>The working directory is allowed too only on a parser made with
 *       {@link #withWorkingDirectoryDocuments(boolean) withWorkingDirectoryDocuments(true)}.</li>
 * </ul>
 */
public class RulesetParser {

    private static final Logger LOGGER = LoggerFactory.getLogger(RulesetParser.class);
    private static final ObjectMapper YAML_MAPPER = new ObjectMapper(new YAMLFactory());
    private static final ObjectMapper JSON_MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public static final List<String> SUPPORTED_SCRIPT_EXTENSIONS = List.of(".js", ".py", ".groovy");

    public enum RulesetSource {
        FILE_SYSTEM, CLASSPATH
    }

    private final boolean workingDirectoryDocuments;

    /**
     * Creates a parser that reads a file-system {@code $document} only from the declaring
     * ruleset's own directory (or the base directory given to {@link #parse(String, Path)}).
     */
    public RulesetParser() {
        this(false);
    }

    private RulesetParser(boolean workingDirectoryDocuments) {
        this.workingDirectoryDocuments = workingDirectoryDocuments;
    }

    /**
     * Returns a parser that also lets a file-system {@code $document} read a file inside the
     * working directory, outside the declaring ruleset's directory. Off by default: any YAML or
     * JSON file under the working directory could then end up in a rule's options, and in the
     * diagnostics that echo them. Turn it on only for rulesets you trust.
     *
     * <p>Inline content read with {@link #parse(String)} still needs a base directory.
     *
     * @param allow whether the working directory is allowed
     * @return a parser with that setting; this parser is unchanged
     */
    public RulesetParser withWorkingDirectoryDocuments(boolean allow) {
        return new RulesetParser(allow);
    }

    /** @return whether a file-system {@code $document} may read from the working directory */
    public boolean allowsWorkingDirectoryDocuments() {
        return workingDirectoryDocuments;
    }

    /**
     * Parse a ruleset from a file path.
     *
     * @param path the path to the ruleset YAML
     * @return the parsed Ruleset
     * @throws UncheckedIOException if the file cannot be read or parsed
     * @throws RulesetParseException if the content is not a valid ruleset
     */
    public Ruleset parse(Path path) {
        try {
            String content = FileUtils.getFileContentFromFileSystem(path);
            JsonNode root = YAML_MAPPER.readTree(content);
            String baseDir = resolveBaseDir(path).toString();
            return parseNode(root, baseDir, RulesetSource.FILE_SYSTEM, baseDir);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read ruleset: " + path, e);
        }
    }

    /**
     * Resolves the directory to use as the base for locating a ruleset's custom function scripts.
     *
     * <p>Normally this is the ruleset file's parent directory. A bare relative filename (e.g.
     * {@code ruleset.yml}, the shape typed on {@code --ruleset ruleset.yml}) resolves safely via
     * {@link Path#toAbsolutePath()} — its parent becomes the current working directory. The only
     * case with no parent is a path that already denotes a filesystem root (e.g. {@code /});
     * {@link Path#getParent()} then returns {@code null}, so this falls back to the root itself
     * rather than letting the caller's {@code .toString()} throw a {@link NullPointerException}
     * (PR #128 review, finding #1).
     *
     * @param path the ruleset file path (relative or absolute)
     * @return the resolved absolute base directory, never {@code null}
     */
    static Path resolveBaseDir(Path path) {
        Path absolute = path.toAbsolutePath();
        Path parent = absolute.getParent();
        return parent != null ? parent : absolute;
    }

    /**
     * Parse a ruleset from a YAML string.
     *
     * <p>The content has no directory, so a file-system {@code $document} in it fails: use
     * {@link #parse(String, Path)} to read such files from a base directory.
     *
     * @param yaml the ruleset YAML content
     * @return the parsed Ruleset
     * @throws RulesetParseException if the content is not a valid ruleset, or holds a
     *                               {@code $document} option read from the file system
     */
    public Ruleset parse(String yaml) {
        return parseInline(yaml, null);
    }

    /**
     * Parse a ruleset from a YAML string whose {@code $document} options are read from
     * {@code documentBaseDir}, as if the content were a ruleset file in that directory: a file
     * must stay inside it (or inside the working directory, on a parser made with
     * {@link #withWorkingDirectoryDocuments(boolean) withWorkingDirectoryDocuments(true)}).
     *
     * @param yaml            the ruleset YAML content
     * @param documentBaseDir the directory a {@code $document} path is resolved from
     * @return the parsed Ruleset
     * @throws RulesetParseException if the content is not a valid ruleset
     */
    public Ruleset parse(String yaml, Path documentBaseDir) {
        Objects.requireNonNull(documentBaseDir, "documentBaseDir");
        return parseInline(yaml, documentBaseDir.toAbsolutePath().normalize().toString());
    }

    private Ruleset parseInline(String yaml, String documentBase) {
        try {
            JsonNode root = YAML_MAPPER.readTree(yaml);
            return parseNode(root, ".", RulesetSource.FILE_SYSTEM, documentBase);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to parse ruleset YAML", e);
        }
    }

    /**
     * A ruleset parsing method capable of parsing functions from both the file system and classpath.
     * @param rulesetPath           the ruleset's path.
     * @param functionsBasePath     the functions' base path.
     * @param rulesetSource         the parsing mode.
     * @return                      the parsed ruleset.
     * @throws UncheckedIOException in case an error occurs while reading the ruleset's content.
     */
    public Ruleset parse(String rulesetPath, String functionsBasePath, RulesetSource rulesetSource) {
        return switch (rulesetSource) {
            case FILE_SYSTEM -> {
                Path path = Path.of(rulesetPath);
                try {
                    String content = FileUtils.getFileContentFromFileSystem(path);
                    JsonNode root = YAML_MAPPER.readTree(content);
                    yield parseNode(root, resolveBaseDir(path).resolve(functionsBasePath).toString(),
                            RulesetSource.FILE_SYSTEM, resolveBaseDir(path).toString());
                } catch (IOException e) {
                    throw new UncheckedIOException("Failed to read ruleset: " + path, e);
                }
            }
            case CLASSPATH -> {
                try {
                    String content = FileUtils.getFileContentFromClasspath(rulesetPath);
                    JsonNode root = YAML_MAPPER.readTree(content);
                    yield parseNode(root, functionsBasePath, RulesetSource.CLASSPATH,
                            rulesetPath.substring(0, Math.max(0, rulesetPath.lastIndexOf('/'))));
                } catch (IOException e) {
                    throw new UncheckedIOException("Failed to read ruleset: " + rulesetPath, e);
                }
            }
        };
    }

    /**
     * @param documentBase where a {@code $document} option of this ruleset is read from: the
     *                     ruleset file's directory, the classpath directory of a bundled ruleset,
     *                     the base directory given for inline ruleset content, or {@code null}
     *                     for inline content without one
     */
    private Ruleset parseNode(JsonNode root, String functionsBasePath, RulesetSource parseMode,
            String documentBase) {
        if (!root.isObject()) {
            throw new RulesetParseException("Ruleset must be a YAML object");
        }
        resolveDocumentOptions(root, parseMode, documentBase);

        JsonNode extendsNode = root.get("extends");
        List<String> extendsRefs = parseExtends(extendsNode);
        Map<String, String> extendsSeverities = parseExtendsSeverities(extendsNode);
        Map<String, String> aliases = parseAliases(root.get("aliases"));
        List<RulesetOverride> overrides = parseOverrides(root.get("overrides"));
        // An omitted `formats:` key (null) is distinct from an explicit `formats: []` — mirrors
        // rule-level formats parsing (parseRule) and preserves Ruleset.formats()'s null-vs-empty
        // contract (see Ruleset's Javadoc and RulesetValidator.matchesFormat).
        List<String> formats = root.has("formats") ? parseStringList(root.get("formats")) : null;
        List<Function> functions = parseFunctions(root, functionsBasePath, parseMode);
        List<Path> functionJars = parseFunctionJars(root, functionsBasePath, parseMode);
        String documentationUrl = textOrNull(root.get("documentationUrl"));
        Map<String, Rule> rules = parseRules(root.get("rules"));

        return new Ruleset(extendsRefs, aliases, overrides, formats,
                functions, rules, documentationUrl, extendsSeverities, functionJars);
    }

    /**
     * The jars of {@code functionJars:}, resolved like {@code functionsDir}: against the folder of
     * a ruleset read from a file (and its functions base path, when one is given), against the
     * working folder for inline content. A ruleset on the classpath can't declare any: its Java
     * functions are on the classpath already.
     */
    private List<Path> parseFunctionJars(JsonNode root, String functionsBasePath, RulesetSource parseMode) {
        JsonNode node = root.get("functionJars");
        if (node == null || node.isNull()) {
            return List.of();
        }
        List<String> jars = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(jar -> jars.add(jar.isTextual() ? jar.asText() : null));
        }
        if (!node.isArray() || jars.contains(null)) {
            throw new RulesetParseException("functionJars must be a list of jar paths");
        }
        if (jars.isEmpty()) {
            return List.of();
        }
        if (parseMode == RulesetSource.CLASSPATH) {
            throw new RulesetParseException("functionJars works only in a ruleset read from a file:"
                    + " the Java functions of a ruleset on the classpath are on the classpath too");
        }
        Path base = Path.of(functionsBasePath).toAbsolutePath();
        return jars.stream().map(jar -> base.resolve(jar).normalize()).toList();
    }

    private List<Function> parseFunctions(JsonNode root, String functionsBasePath, RulesetSource parseMode) {
        String functionsDir = textOrNull(root.get("functionsDir"));
        List<String> functionNames = parseStringList(root.get("functions"));
        if (functionsDir == null) {
            return Collections.emptyList();
        }

        List<Function> functions = new ArrayList<>(functionNames.size());
        for (String functionName : functionNames) {
            Function function = getFunction(functionsBasePath, functionsDir, functionName, parseMode);
            if (function != null) {
                functions.add(function);
            } else {
                LOGGER.warn("Function '{}' sourceCode could not be retrieved", functionName);
            }
        }

        return functions;
    }

    private Function getFunction(String functionsBasePath,
                                 String functionsDir,
                                 String function,
                                 RulesetSource parseMode) {
        return switch (parseMode) {
            case FILE_SYSTEM -> {
                for (String extension : SUPPORTED_SCRIPT_EXTENSIONS) {
                    String filename = function + extension;
                    Path source = Path.of(functionsBasePath).resolve(functionsDir).resolve(filename);
                    try {
                        yield new Function(filename, function, FileUtils.getFileContentFromFileSystem(source));
                    } catch (IOException e) {
                        LOGGER.error("An error has occurred while reading function sourceCode at: {}", source, e);
                    }
                }
                yield null;
            }
            case CLASSPATH -> {
                for (String extension : SUPPORTED_SCRIPT_EXTENSIONS) {
                    String filename = function + extension;
                    String source = functionsBasePath + "/" + functionsDir + "/" + filename;
                    try {
                        String content = FileUtils.getFileContentFromClasspath(source);
                        yield new Function(filename, function, content);
                    } catch (IOException e) {
                        LOGGER.error("An error has occurred while reading function sourceCode at: {}", source, e);
                    }
                }
                yield null;
            }
        };
    }

    private List<String> parseExtends(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (node.isTextual()) {
            return List.of(node.asText());
        }
        if (node.isArray()) {
            List<String> result = new ArrayList<>();
            for (JsonNode item : node) {
                if (item.isTextual()) {
                    result.add(item.asText());
                } else if (item.isArray() && item.size() == 2) {
                    // ["spectral:oas", "off"] format
                    result.add(item.get(0).asText());
                }
            }
            return result;
        }
        return List.of();
    }

    /**
     * Extracts the severity marker from every {@code extends} entry written in the tuple form
     * ({@code ["ref", "off"|"recommended"|"all"]}, naftiko/polychro#84), keyed by the literal ref
     * string. A bare-string entry (no tuple) carries no explicit severity and is absent from the
     * result — mirroring Spectral, where only an explicit marker touches the extended rules'
     * enablement (see {@code RulesetComposer}, which applies {@code off}/{@code recommended}/
     * {@code all}; any other second element is preserved here but has no special effect, the same
     * way an unrecognized marker would leave the inherited rules unchanged).
     */
    private Map<String, String> parseExtendsSeverities(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Map.of();
        }
        Map<String, String> severities = new LinkedHashMap<>();
        for (JsonNode item : node) {
            if (item.isArray() && item.size() == 2 && item.get(0).isTextual() && item.get(1).isTextual()) {
                severities.put(item.get(0).asText(), item.get(1).asText());
            }
        }
        return severities;
    }

    private Map<String, String> parseAliases(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, String> aliases = new LinkedHashMap<>();
        var fields = node.properties();
        for (var entry : fields) {
            JsonNode value = entry.getValue();
            if (value.isTextual()) {
                aliases.put(entry.getKey(), value.asText());
            } else if (value.isObject() && value.has("targets")) {
                // Complex alias format — store the first target's given
                JsonNode targets = value.get("targets");
                if (targets.isArray() && !targets.isEmpty()) {
                    JsonNode firstTarget = targets.get(0);
                    if (firstTarget.has("given")) {
                        JsonNode given = firstTarget.get("given");
                        if (given.isTextual()) {
                            aliases.put(entry.getKey(), given.asText());
                        } else if (given.isArray() && !given.isEmpty()) {
                            aliases.put(entry.getKey(), given.get(0).asText());
                        }
                    }
                }
            }
        }
        return aliases;
    }

    private List<String> parseStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isTextual()) {
                result.add(item.asText());
            }
        }
        return result;
    }

    private Map<String, Rule> parseRules(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, Rule> rules = new LinkedHashMap<>();
        var fields = node.properties();
        for (var entry : fields) {
            String ruleName = entry.getKey();
            JsonNode ruleNode = entry.getValue();
            rules.put(ruleName, parseRule(ruleName, ruleNode));
        }
        return rules;
    }

    private Rule parseRule(String name, JsonNode node) {
        if (!node.isObject()) {
            throw new RulesetParseException("Rule '" + name + "' must be an object");
        }

        String message = textOrNull(node.get("message"));
        String description = textOrNull(node.get("description"));
        String severity = parseSeverity(node.get("severity"));
        boolean recommended = node.has("recommended") ? node.get("recommended").asBoolean(true) : true;
        List<String> formats = node.has("formats") ? parseStringList(node.get("formats")) : null;
        String documentationUrl = textOrNull(node.get("documentationUrl"));
        List<String> given = parseGiven(node.get("given"));
        List<RuleAction> then = parseThen(node.get("then"));

        return new Rule(name, message, description, severity, recommended, formats, documentationUrl, given, then);
    }

    private List<String> parseGiven(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (node.isTextual()) {
            return List.of(node.asText());
        }
        if (node.isArray()) {
            List<String> result = new ArrayList<>();
            for (JsonNode item : node) {
                result.add(item.asText());
            }
            return result;
        }
        return List.of();
    }

    private List<RuleAction> parseThen(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (node.isObject()) {
            return List.of(parseAction(node));
        }
        if (node.isArray()) {
            List<RuleAction> actions = new ArrayList<>();
            for (JsonNode item : node) {
                actions.add(parseAction(item));
            }
            return actions;
        }
        return List.of();
    }

    private RuleAction parseAction(JsonNode node) {
        if (!node.isObject()) {
            throw new RulesetParseException("Rule action must be an object");
        }

        String field = textOrNull(node.get("field"));
        String functionName = null;
        Map<String, Object> functionOptions = Map.of();

        if (node.has("function")) {
            functionName = node.get("function").asText();
        }
        if (node.has("functionOptions")) {
            functionOptions = parseOptions(node.get("functionOptions"));
        }

        return new RuleAction(field, functionName, functionOptions);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseOptions(JsonNode node) {
        if (!node.isObject()) {
            return Map.of();
        }
        return YAML_MAPPER.convertValue(node, Map.class);
    }

    /** Key that replaces a value of {@code functionOptions} by the parsed file it names. */
    static final String DOCUMENT_KEY = "$document";
    /** Escaped form that sends a literal {@code $document} key to the function. */
    static final String ESCAPED_DOCUMENT_KEY = "$$document";

    /**
     * Replaces each {@code { $document: <path> }} in the {@code functionOptions} of the rules and
     * {@code overrides} rules by the parsed YAML or JSON file, read relative to
     * {@code documentBase} (naftiko/polychro#258), and unescapes {@code $$document} keys. The
     * file is data: a {@code $document} inside it is not followed.
     */
    private void resolveDocumentOptions(JsonNode root, RulesetSource source, String documentBase) {
        resolveRuleOptions(root.get("rules"), source, documentBase);
        JsonNode overrides = root.get("overrides");
        if (overrides != null && overrides.isArray()) {
            for (JsonNode override : overrides) {
                resolveRuleOptions(override.get("rules"), source, documentBase);
            }
        }
    }

    private void resolveRuleOptions(JsonNode rules, RulesetSource source, String documentBase) {
        if (rules == null || !rules.isObject()) {
            return;
        }
        for (var rule : rules.properties()) {
            JsonNode then = rule.getValue().isObject() ? rule.getValue().get("then") : null;
            List<JsonNode> actions = new ArrayList<>();
            if (then != null && then.isObject()) {
                actions.add(then);
            } else if (then != null && then.isArray()) {
                then.forEach(actions::add);
            }
            for (JsonNode action : actions) {
                if (action.isObject() && action.has("functionOptions")) {
                    JsonNode options = action.get("functionOptions");
                    JsonNode resolved = resolveDocuments(options, rule.getKey(), "functionOptions",
                            source, documentBase);
                    if (isDocumentReference(options) && !resolved.isObject()) {
                        throw documentError(rule.getKey(), "functionOptions",
                                options.get(DOCUMENT_KEY).asText(), "must hold a mapping of options");
                    }
                    ((ObjectNode) action).set("functionOptions", resolved);
                }
            }
        }
    }

    private JsonNode resolveDocuments(JsonNode node, String rule, String where, RulesetSource source,
            String documentBase) {
        if (node.isObject()) {
            if (isDocumentReference(node)) {
                return readDocument(node.get(DOCUMENT_KEY).asText(), rule, where, source, documentBase);
            }
            // Only an object whose one key is $$document needs the escape: any other object,
            // $document or $$document among other keys included, goes to the function as written
            boolean escaped = node.size() == 1 && node.has(ESCAPED_DOCUMENT_KEY);
            ObjectNode resolved = YAML_MAPPER.createObjectNode();
            for (var field : node.properties()) {
                String key = escaped ? DOCUMENT_KEY : field.getKey();
                resolved.set(key, resolveDocuments(field.getValue(), rule, where + "." + field.getKey(),
                        source, documentBase));
            }
            return resolved;
        }
        if (node.isArray()) {
            ArrayNode resolved = YAML_MAPPER.createArrayNode();
            for (int i = 0; i < node.size(); i++) {
                resolved.add(resolveDocuments(node.get(i), rule, where + "[" + i + "]", source,
                        documentBase));
            }
            return resolved;
        }
        return node;
    }

    /**
     * A reference is an object whose only key is {@code $document}, with a string value: any other
     * object is an option value like the others, so the options of an existing ruleset keep their
     * meaning.
     */
    private static boolean isDocumentReference(JsonNode node) {
        return node.size() == 1 && node.has(DOCUMENT_KEY) && node.get(DOCUMENT_KEY).isTextual();
    }

    /** The largest file a {@code $document} reads, so that a huge file can't exhaust the memory. */
    static final int MAX_DOCUMENT_BYTES = 8 * 1024 * 1024;

    /**
     * Reads the file a {@code $document} names. On the file system it must stay, once symbolic
     * links are resolved, inside the declaring ruleset's directory (and the working directory
     * only when {@link #allowsWorkingDirectoryDocuments()}): a ruleset reads its own files, not
     * the rest of the machine. A message names the path as written and, for a file that does
     * not parse, its line and column, never its content.
     */
    private JsonNode readDocument(String path, String rule, String where, RulesetSource source,
            String documentBase) {
        String content;
        if (source == RulesetSource.CLASSPATH) {
            String resource = classpathResource(documentBase, path);
            if (resource == null) {
                throw documentError(rule, where, path, "is outside the ruleset's classpath directory");
            }
            try {
                content = FileUtils.getFileContentFromClasspath(resource);
            } catch (IOException e) {
                throw documentError(rule, where, path, "is not found on the classpath");
            }
        } else {
            content = readDocumentFile(path, rule, where, documentBase);
        }
        if (content.startsWith(BYTE_ORDER_MARK)) {
            content = content.substring(1);
        }
        JsonNode document;
        try {
            boolean json = path.toLowerCase(Locale.ROOT).endsWith(".json");
            document = json ? JSON_MAPPER.readTree(content) : readSingleYamlDocument(content);
        } catch (MultipleDocumentsException e) {
            throw documentError(rule, where, path, "holds more than one YAML document");
        } catch (IOException e) {
            throw documentError(rule, where, path, parseFailure(e));
        }
        if (document == null || document.isMissingNode() || document.isNull()) {
            throw documentError(rule, where, path, "is empty");
        }
        return document;
    }

    /**
     * Reads a file of the file system for a {@code $document}. It must stay, once symbolic links
     * are resolved, inside the declaring ruleset's directory, or the working directory when it is
     * allowed. Until the resolved path is known to be inside them, every failure gives the same
     * message, so that a ruleset can't tell a missing outside file from an existing one. Once it
     * is, the message says what is wrong with the file.
     */
    private String readDocumentFile(String path, String rule, String where, String documentBase) {
        if (documentBase == null) {
            throw documentError(rule, where, path, NO_BASE_DIRECTORY);
        }
        Path file;
        try {
            file = Path.of(documentBase).resolve(path).toAbsolutePath().normalize();
        } catch (InvalidPathException | IOError e) {
            // IOError: a drive-relative path (Z:x) on a drive that is not mapped.
            throw documentError(rule, where, path, "is not a valid path");
        }
        // Checked on the path as written first, before any file system access: no lookup of a
        // remote share or an outside file
        List<Path> lexical = new ArrayList<>();
        lexical.add(Path.of(documentBase).toAbsolutePath().normalize());
        if (workingDirectoryDocuments) {
            lexical.add(Path.of("").toAbsolutePath());
        }
        requireInside(file, lexical, rule, where, path);
        Path real;
        try {
            List<Path> allowed = new ArrayList<>(lexical);
            for (Path directory : lexical) {
                allowed.add(directory.toRealPath());
            }
            real = file.toRealPath();
            requireInside(real, allowed, rule, where, path);
        } catch (IOException | RulesetParseException e) {
            throw documentError(rule, where, path, notFound());
        }
        if (!Files.isRegularFile(real)) {
            throw documentError(rule, where, path, "is not a regular file");
        }
        byte[] bytes;
        try (InputStream in = Files.newInputStream(real)) {
            bytes = in.readNBytes(MAX_DOCUMENT_BYTES + 1);
        } catch (IOException e) {
            throw documentError(rule, where, path, readFailure(e));
        }
        if (bytes.length > MAX_DOCUMENT_BYTES) {
            throw documentError(rule, where, path,
                    "is larger than " + MAX_DOCUMENT_BYTES / (1024 * 1024) + " MiB");
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw documentError(rule, where, path, "is not UTF-8");
        }
    }

    /**
     * @return why a document did not parse: the line and column, or for a size or depth limit,
     *         which has no location, the parser's message. Neither includes the file's content.
     */
    static String parseFailure(IOException e) {
        if (!(e instanceof JsonProcessingException parse)) {
            return "is not valid YAML or JSON (" + e.getClass().getSimpleName() + ")";
        }
        JsonLocation location = parse.getLocation();
        return "is not valid YAML or JSON" + (location == null
                ? " (" + parse.getOriginalMessage() + ")"
                : " (line " + location.getLineNr() + ", column " + location.getColumnNr() + ")");
    }

    /** @return why a file inside the allowed directories could not be read */
    static String readFailure(IOException e) {
        if (e instanceof AccessDeniedException) {
            return "is not readable (permission denied)";
        }
        if (e instanceof NoSuchFileException) {
            return "is not found (deleted while being read)";
        }
        return "cannot be read (" + e.getClass().getSimpleName() + ")";
    }

    /** A YAML file with a second document, whose content would otherwise be dropped silently. */
    private static final class MultipleDocumentsException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Parses YAML that must hold one document at most: {@code readTree} would return the first
     * document of a file with {@code ---} separators and drop the others.
     */
    private static JsonNode readSingleYamlDocument(String content)
            throws IOException, MultipleDocumentsException {
        try (JsonParser parser = YAML_MAPPER.createParser(content)) {
            JsonNode first = YAML_MAPPER.readTree(parser);
            // A token after the first document starts a second one
            if (parser.nextToken() != null) {
                throw new MultipleDocumentsException();
            }
            return first;
        }
    }

    private static final String NO_BASE_DIRECTORY = "can't be read: inline ruleset content has no"
            + " directory, so a file-system $document needs an explicit base directory";

    private static final String BYTE_ORDER_MARK = "\uFEFF";

    /** @return the error for a path that does not resolve, or resolves outside, the same for both */
    private String notFound() {
        return workingDirectoryDocuments
                ? "is not found in the ruleset's directory or the working directory"
                : "is not found in the ruleset's directory";
    }

    private void requireInside(Path file, List<Path> directories, String rule, String where,
            String path) {
        if (directories.stream().noneMatch(file::startsWith)) {
            throw documentError(rule, where, path, workingDirectoryDocuments
                    ? "is outside the ruleset's directory and the working directory"
                    : "is outside the ruleset's directory");
        }
    }

    private static RulesetParseException documentError(String rule, String where, String path,
            String reason) {
        return new RulesetParseException("Rule '" + rule + "', " + where + ": " + DOCUMENT_KEY + " '"
                + path + "' " + reason);
    }

    /**
     * Resolves a {@code $document} path against the classpath directory of a bundled ruleset,
     * {@code ..} and {@code .} segments included.
     *
     * @return the resource path, or {@code null} if it climbs above the classpath root or ends
     *         outside {@code documentBase}: a bundled ruleset reads its own files, not the
     *         application's configuration or another jar's resources
     */
    static String classpathResource(String documentBase, String path) {
        String base = normalizeClasspath(documentBase);
        String resource = base == null ? null : normalizeClasspath(documentBase + "/" + path);
        if (resource == null || !resource.startsWith(base.endsWith("/") ? base : base + "/")) {
            return null;
        }
        return resource;
    }

    /** @return the path without {@code ..} and {@code .} segments, or {@code null} if it climbs above the root */
    private static String normalizeClasspath(String path) {
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : path.split("/")) {
            if (segment.equals("..")) {
                if (segments.pollLast() == null) {
                    return null;
                }
            } else if (!segment.isEmpty() && !segment.equals(".")) {
                segments.addLast(segment);
            }
        }
        return "/" + String.join("/", segments);
    }

    private List<RulesetOverride> parseOverrides(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<RulesetOverride> overrides = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isObject()) {
                overrides.add(parseOverride(item));
            }
        }
        return overrides;
    }

    private RulesetOverride parseOverride(JsonNode node) {
        List<String> files = parseStringList(node.get("files"));
        Map<String, Rule> rules = parseRules(node.get("rules"));
        Map<String, String> aliases = parseAliases(node.get("aliases"));
        List<String> formats = node.has("formats") ? parseStringList(node.get("formats")) : null;
        return new RulesetOverride(files, rules, aliases, formats);
    }

    private String parseSeverity(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        // YAML interprets bare 'off' as boolean false
        if (node.isBoolean() && !node.asBoolean()) {
            return "off";
        }
        return node.asText();
    }

    private String textOrNull(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.asText();
    }
}
