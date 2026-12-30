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

import static io.polychro.ruleset.FunctionJarFixture.jar;
import static io.polychro.ruleset.FunctionJarFixture.provider;
import static io.polychro.ruleset.FunctionJarFixture.providerWithFunctions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.polychro.spi.Diagnostic;
import io.polychro.spi.Document;
import io.polychro.spi.ValidatorConfig;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A ruleset's {@code functionJars}: parsed, composed, allowed or not, loaded and guarded. */
class FunctionJarsTest {

    private static final JsonNode TODO = JsonNodeFactory.instance.textNode("TODO");

    @TempDir
    Path dir;

    private Path file(String name, String content) throws IOException {
        return Files.writeString(dir.resolve(name), content);
    }

    private static List<RuleFunction> functions(List<FunctionProvider> providers) {
        return providers.stream().flatMap(provider -> provider.functions(List.of()).stream()).toList();
    }

    // --- Loading ---

    @Test
    void loadShouldGiveNoProviderWhenTheRulesetDeclaresNoJar() {
        assertEquals(List.of(), FunctionJars.load(List.of(), false));
    }

    @Test
    void loadShouldRefuseJarsWhenTheCallerDoesNotAllowThem() {
        RulesetParseException e = assertThrows(RulesetParseException.class,
                () -> FunctionJars.load(List.of(dir.resolve("rules.jar")), false));

        assertTrue(e.getMessage().contains("--allow-function-jars"), e.getMessage());
        assertTrue(e.getMessage().contains("A config file can't allow them"), e.getMessage());
    }

    /** A jar's class loader that says whether it was closed. */
    private static final class ClosableLoader extends URLClassLoader {

        private final boolean failsToClose;
        private boolean closed;

        ClosableLoader(Path jar, boolean failsToClose) {
            super(new URL[] {FunctionJars.url(jar)}, FunctionJars.class.getClassLoader());
            this.failsToClose = failsToClose;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
            if (failsToClose) {
                throw new IOException("still in use");
            }
        }
    }

    @Test
    void loadShouldCloseTheLoaderWhenAProviderDoesNotLoad() throws IOException {
        Path jar = jar(dir, "newer.jar", provider("Newer", "newer", "return List.of();"), "Newer",
                true, true);
        ClosableLoader loader = new ClosableLoader(jar, false);

        assertThrows(FunctionJarException.class, () -> FunctionJars.load(jar, loader));

        assertTrue(loader.closed);
    }

    @Test
    void loadShouldCloseTheLoaderWhenTheJarDeclaresNoProvider() throws IOException {
        Path jar = jar(dir, "plain.jar", provider("Plain", "plain", "return List.of();"), "Plain",
                false, false);
        ClosableLoader loader = new ClosableLoader(jar, false);

        assertThrows(RulesetParseException.class, () -> FunctionJars.load(jar, loader));

        assertTrue(loader.closed);
    }

    @Test
    void loadShouldStillNameTheJarWhenTheLoaderDoesNotClose() throws IOException {
        Path jar = jar(dir, "newer.jar", provider("Newer", "newer", "return List.of();"), "Newer",
                true, true);

        FunctionJarException e = assertThrows(FunctionJarException.class,
                () -> FunctionJars.load(jar, new ClosableLoader(jar, true)));

        assertEquals("still in use", e.getSuppressed()[0].getMessage());
    }

    @Test
    void loadShouldKeepTheLoaderOpenWhenTheJarLoads() throws IOException {
        Path jar = FunctionJarFixture.noTodoJar(dir);

        try (ClosableLoader loader = new ClosableLoader(jar, false)) {
            FunctionJars.load(jar, loader);

            assertFalse(loader.closed);
        }
    }

    @Test
    void loadShouldSayWhenPolychroHasTheProviderClassOfTheJarAlready() throws IOException {
        Path jar = jar(dir, "twice.jar", provider("Twice", "twice", "return List.of();"), "Twice",
                true, false);

        try (URLClassLoader polychro = new URLClassLoader(new URL[] {FunctionJars.url(jar)},
                FunctionJars.class.getClassLoader());
                URLClassLoader loader = new URLClassLoader(new URL[] {FunctionJars.url(jar)}, polychro)) {
            RulesetParseException e = assertThrows(RulesetParseException.class,
                    () -> FunctionJars.load(jar, loader));

            assertTrue(e.getMessage().contains("Polychro has a class of the same name as demo.Twice"),
                    e.getMessage());
        }
    }

    @Test
    void loadShouldGiveTheJarFunctionsButNotTheClasspathOnesWhenAllowed() throws IOException {
        List<FunctionProvider> providers =
                FunctionJars.load(List.of(FunctionJarFixture.noTodoJar(dir)), true);

        assertEquals(List.of("no-todo"), functions(providers).stream().map(RuleFunction::name).toList());
    }

    @Test
    void loadShouldKeepTwoJarsWhoseProvidersHaveTheSameClassName() throws IOException {
        Path first = jar(dir, "a.jar", provider("Rules", "first", "return List.of();"), "Rules",
                true, false);
        Path second = jar(dir, "b.jar", provider("Rules", "second", "return List.of();"), "Rules",
                true, false);

        List<FunctionProvider> providers = FunctionJars.load(List.of(first, second), true);

        assertEquals(List.of("first", "second"),
                functions(providers).stream().map(RuleFunction::name).toList());
    }

    @Test
    void loadShouldLoadAJarListedTwiceOnce() throws IOException {
        Path jar = FunctionJarFixture.noTodoJar(dir);

        assertEquals(1, FunctionJars.load(List.of(jar, jar), true).size());
    }

    @Test
    void loadShouldRefuseAJarThatDoesNotExist() {
        RulesetParseException e = assertThrows(RulesetParseException.class,
                () -> FunctionJars.load(List.of(dir.resolve("missing.jar")), true));

        assertTrue(e.getMessage().startsWith("functionJars: no such file: "), e.getMessage());
    }

    @Test
    void loadShouldRefuseAFileThatIsNotAJar() throws IOException {
        Path text = file("notes.jar", "not a jar");

        RulesetParseException e = assertThrows(RulesetParseException.class,
                () -> FunctionJars.load(List.of(text), true));

        assertTrue(e.getMessage().contains(" is not a jar: "), e.getMessage());
    }

    @Test
    void loadShouldRefuseAJarThatDeclaresNoProvider() throws IOException {
        Path jar = jar(dir, "plain.jar", provider("Plain", "plain", "return List.of();"), "Plain",
                false, false);

        RulesetParseException e = assertThrows(RulesetParseException.class,
                () -> FunctionJars.load(List.of(jar), true));

        assertTrue(e.getMessage().contains("plain.jar declares no FunctionProvider"), e.getMessage());
    }

    @Test
    void loadShouldNameTheJarWhenAProviderNeedsANewerJava() throws IOException {
        Path jar = jar(dir, "newer.jar", provider("Newer", "newer", "return List.of();"), "Newer",
                true, true);

        FunctionJarException e = assertThrows(FunctionJarException.class,
                () -> FunctionJars.load(List.of(jar), true));

        assertTrue(e.getMessage().startsWith("functionJars: " + jar + ": a FunctionProvider does not load"),
                e.getMessage());
    }

    @Test
    void loadShouldNameTheJarWhenAProviderConstructorThrows() throws IOException {
        String source = providerWithFunctions("Throws", "return List.of();").replace(
                "public class Throws implements FunctionProvider {",
                "public class Throws implements FunctionProvider {\n"
                        + "    public Throws() { throw new IllegalStateException(\"boom\"); }");
        Path jar = jar(dir, "throws.jar", source, "Throws", true, false);

        FunctionJarException e = assertThrows(FunctionJarException.class,
                () -> FunctionJars.load(List.of(jar), true));

        assertInstanceOf(java.util.ServiceConfigurationError.class, e.getCause());
    }

    // --- Guarding the jar's code ---

    @Test
    void functionsShouldNameTheJarWhenTheProviderFails() throws IOException {
        Path jar = jar(dir, "fails.jar",
                providerWithFunctions("Fails", "throw new IllegalStateException(\"boom\");"), "Fails",
                true, false);
        FunctionProvider provider = FunctionJars.load(List.of(jar), true).get(0);

        FunctionJarException e = assertThrows(FunctionJarException.class,
                () -> provider.functions(List.of()));

        assertTrue(e.getMessage().contains("demo.Fails fails"), e.getMessage());
    }

    @Test
    void evaluateShouldNameTheJarWhenAFunctionThrows() throws IOException {
        Path jar = jar(dir, "boom.jar",
                provider("Boom", "boom", "throw new IllegalStateException(\"boom\");"), "Boom",
                true, false);
        RuleFunction function = functions(FunctionJars.load(List.of(jar), true)).get(0);

        FunctionJarException e = assertThrows(FunctionJarException.class,
                () -> function.evaluate(TODO, Map.of()));

        assertTrue(e.getMessage().contains("function boom fails"), e.getMessage());
    }

    @Test
    void evaluateViolationsShouldNameTheJarWhenAFunctionMissesAClass() throws IOException {
        Path jar = jar(dir, "missing-class.jar",
                provider("MissingClass", "missing", "throw new NoClassDefFoundError(\"org/gone/X\");"),
                "MissingClass", true, false);
        RuleFunction function = functions(FunctionJars.load(List.of(jar), true)).get(0);

        FunctionJarException e = assertThrows(FunctionJarException.class,
                () -> function.evaluateViolations(TODO, Map.of()));

        assertInstanceOf(NoClassDefFoundError.class, e.getCause());
    }

    @Test
    void evaluateShouldGiveTheJarFunctionMessages() throws IOException {
        RuleFunction function = functions(FunctionJars.load(
                List.of(FunctionJarFixture.noTodoJar(dir)), true)).get(0);

        assertEquals(List.of("Remove the TODO"), function.evaluate(TODO, Map.of()));
    }

    // --- Registry ---

    private static FunctionProvider giving(String name) {
        RuleFunction function = new RuleFunction() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public List<String> evaluate(JsonNode node, Map<String, Object> options) {
                return List.of("from the jar");
            }
        };
        return new FunctionProvider() {
            @Override
            public List<RuleFunction> functions(List<Function> functions) {
                return List.of(function);
            }
        };
    }

    private static List<String> evaluate(FunctionRegistry registry, String name) {
        return registry.get(name).orElseThrow()
                .evaluate(JsonNodeFactory.instance.booleanNode(true), Map.of());
    }

    @Test
    void withFunctionJarsShouldLetAJarFunctionOverrideABuiltin() {
        FunctionRegistry registry = FunctionRegistry.withFunctionJars(List.of(), List.of(giving("truthy")));

        assertEquals(List.of("from the jar"), evaluate(registry, "truthy"));
    }

    @Test
    void withFunctionJarsShouldLetAJarFunctionOverrideAClasspathFunction() {
        FunctionRegistry registry = FunctionRegistry.withFunctionJars(List.of(),
                List.of(giving("testPathReportingFunction")));

        assertEquals(List.of("from the jar"), evaluate(registry, "testPathReportingFunction"));
    }

    @Test
    void withFunctionJarsShouldKeepAFunctionTheRulesetDeclaresOverAJarFunction() {
        List<Function> declared = List.of(new Function("testCustomFunction.js", "testCustomFunction",
                "export default () => [];"));

        FunctionRegistry registry = FunctionRegistry.withFunctionJars(declared,
                List.of(giving("testCustomFunction")));

        assertEquals(List.of(), evaluate(registry, "testCustomFunction"));
    }

    @Test
    void composeShouldKeepAParentsDeclaredFunctionOverAJarFunctionOfTheChild() throws IOException {
        Files.createDirectories(dir.resolve("base"));
        file("base/testCustomFunction.js", "export default () => [];");
        file("base/base.yml", "functionsDir: .\nfunctions: [testCustomFunction]\nrules: {}\n");
        jar(dir, "child.jar", provider("Child", "testCustomFunction", "return List.of(\"jar\");"),
                "Child", true, false);
        Path child = file("child.yml",
                "extends: [base/base.yml]\nfunctionJars:\n  - child.jar\nrules: {}\n");

        Ruleset composed = new RulesetComposer(new RulesetParser())
                .compose(new RulesetParser().parse(child), dir, child.toString());
        FunctionRegistry registry = FunctionRegistry.withFunctionJars(composed.functions(),
                FunctionJars.load(composed.functionJars(), true));

        assertEquals(List.of(), evaluate(registry, "testCustomFunction"));
    }

    @Test
    void withFunctionJarsShouldKeepTheLastJarsFunctionWhenTwoHaveTheSameName() throws IOException {
        Path first = jar(dir, "a.jar", provider("Rules", "same", "return List.of(\"a\");"), "Rules",
                true, false);
        Path second = jar(dir, "b.jar", provider("Rules", "same", "return List.of(\"b\");"), "Rules",
                true, false);

        FunctionRegistry registry = FunctionRegistry.withFunctionJars(List.of(),
                FunctionJars.load(List.of(first, second), true));

        assertEquals(List.of("b"), evaluate(registry, "same"));
    }

    // --- Parsing and composing ---

    @Test
    void parseShouldResolveFunctionJarsAgainstTheRulesetFolder() throws IOException {
        Path rules = file("rules.yml", "functionJars:\n  - lib/rules.jar\nrules: {}\n");

        assertEquals(List.of(dir.toAbsolutePath().resolve("lib/rules.jar").normalize()),
                new RulesetParser().parse(rules).functionJars());
    }

    @Test
    void parseShouldDeclareNoJarWhenTheRulesetHasNone() {
        assertEquals(List.of(), new RulesetParser().parse("rules: {}\n").functionJars());
    }

    @Test
    void parseShouldDeclareNoJarWhenTheListIsEmptyOrNull() {
        RulesetParser parser = new RulesetParser();

        assertEquals(List.of(), parser.parse("functionJars: []\nrules: {}\n").functionJars());
        assertEquals(List.of(), parser.parse("functionJars:\nrules: {}\n").functionJars());
    }

    @Test
    void parseShouldRefuseFunctionJarsThatAreNotAList() {
        RulesetParseException e = assertThrows(RulesetParseException.class,
                () -> new RulesetParser().parse("functionJars: rules.jar\nrules: {}\n"));

        assertEquals("functionJars must be a list of jar paths", e.getMessage());
    }

    @Test
    void parseShouldRefuseAJarPathThatIsNotAString() {
        assertThrows(RulesetParseException.class,
                () -> new RulesetParser().parse("functionJars: [3]\nrules: {}\n"));
    }

    @Test
    void parseShouldRefuseFunctionJarsInARulesetOnTheClasspath() {
        RulesetParseException e = assertThrows(RulesetParseException.class,
                () -> new RulesetParser().parse("/fixtures/function-jars/classpath-ruleset.yml",
                        "/fixtures/function-jars", RulesetParser.RulesetSource.CLASSPATH));

        assertTrue(e.getMessage().startsWith("functionJars works only in a ruleset read from a file"),
                e.getMessage());
    }

    @Test
    void composeShouldKeepTheJarsOfTheRulesetsItExtends() throws IOException {
        Files.createDirectories(dir.resolve("base"));
        file("base/base.yml", "functionJars:\n  - base.jar\nrules: {}\n");
        Path child = file("child.yml",
                "extends: [base/base.yml]\nfunctionJars:\n  - child.jar\n  - base/base.jar\nrules: {}\n");

        Ruleset composed = new RulesetComposer(new RulesetParser())
                .compose(new RulesetParser().parse(child), dir, child.toString());

        assertEquals(List.of(dir.resolve("base/base.jar").toAbsolutePath().normalize(),
                dir.resolve("child.jar").toAbsolutePath().normalize()), composed.functionJars());
    }

    @Test
    void rulesetShouldDeclareNoJarWhenBuiltWithTheConstructorBeforeJars() {
        Ruleset ruleset = new Ruleset(List.of(), Map.of(), List.of(), null, List.of(), Map.of(),
                null, Map.of());

        assertEquals(List.of(), ruleset.functionJars());
    }

    @Test
    void rulesetShouldDeclareNoJarWhenGivenNull() {
        Ruleset ruleset = new Ruleset(List.of(), Map.of(), List.of(), null, List.of(), Map.of(),
                null, Map.of(), null);

        assertEquals(List.of(), ruleset.functionJars());
    }

    // --- Through the validator API ---

    private Path todoRuleset() throws IOException {
        return file("rules.yml", """
                functionJars:
                  - no-todo.jar
                rules:
                  no-todo:
                    severity: error
                    message: "{{error}}"
                    given: $.summary
                    then:
                      function: no-todo
                """);
    }

    @Test
    void validateShouldRunAFunctionFromAJarTheCallerAllows() throws IOException {
        FunctionJarFixture.noTodoJar(dir);
        ValidatorConfig config = new ValidatorConfig(Map.of("rulesetPath", todoRuleset().toString(),
                "allowFunctionJars", true));

        List<Diagnostic> diagnostics = new RulesetValidatorFactory().create(config)
                .validate(Document.fromString("summary: TODO write it\n", "yaml"));

        assertEquals(List.of("Remove the TODO"), diagnostics.stream().map(Diagnostic::message).toList());
    }

    @Test
    void createShouldRefuseARulesetWithJarsWhenTheCallerDoesNotAllowThem() throws IOException {
        FunctionJarFixture.noTodoJar(dir);
        ValidatorConfig config = new ValidatorConfig(Map.of("rulesetPath", todoRuleset().toString()));
        RulesetValidatorFactory factory = new RulesetValidatorFactory();

        RulesetParseException e = assertThrows(RulesetParseException.class, () -> factory.create(config));

        assertTrue(e.getMessage().contains("--allow-function-jars"), e.getMessage());
    }
}
