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
package io.polychro.ruleset.cel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.cel.common.CelIssue;
import dev.cel.common.CelSourceLocation;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CelFunctionTest {

    private final CelFunction function = new CelFunction();

    private static JsonNode text(String value) {
        return JsonNodeFactory.instance.textNode(value);
    }

    private List<String> evaluate(String expression, Map<String, Object> options) {
        return function.evaluate(text(expression), options);
    }

    @Test
    void nameShouldBeCel() {
        assertEquals("cel", function.name());
    }

    @Test
    void evaluateShouldAcceptAnExpressionThatParsesWhenNoOptionIsSet() {
        assertEquals(List.of(), evaluate("request.size > 1 && user.admin", Map.of()));
    }

    @Test
    void evaluateShouldAcceptTheStandardMacros() {
        assertEquals(List.of(), evaluate("items.all(i, i.price > 0) && has(order.id)", Map.of()));
    }

    @Test
    void evaluateShouldReportTheParseErrorWithItsLineAndColumnWhenTheExpressionDoesNotParse() {
        List<String> errors = evaluate("a > ", Map.of());

        assertEquals(1, errors.size());
        assertTrue(errors.get(0).startsWith("Invalid CEL expression at line 1, column 5: "),
                errors.get(0));
    }

    @Test
    void evaluateShouldCountLinesWhenTheErrorIsOnALaterLine() {
        List<String> errors = evaluate("a &&\n  b ==", Map.of());

        assertTrue(errors.get(0).startsWith("Invalid CEL expression at line 2, column 7: "),
                errors.get(0));
    }

    @Test
    void evaluateShouldCountColumnsInCharactersWhenTheExpressionHasEmoji() {
        // Each emoji is two Java chars but one character to CEL and to the reader
        List<String> errors = evaluate("'\uD83D\uDE00\uD83D\uDE00' == x +", Map.of());

        assertTrue(errors.get(0).startsWith("Invalid CEL expression at line 1, column 12: "),
                errors.get(0));
    }

    @Test
    void evaluateShouldRefuseAnEmptyExpression() {
        assertEquals(1, evaluate("", Map.of()).size());
    }

    @Test
    void messageShouldLeaveOutThePositionWhenTheIssuePointsNowhere() {
        assertEquals("Invalid CEL expression: no place",
                CelFunction.message(CelIssue.formatError(CelSourceLocation.NONE, "no place")));
    }

    @Test
    void evaluateShouldRefuseAValueThatIsNotAString() {
        assertEquals(List.of("Value must be a string holding a CEL expression"),
                function.evaluate(JsonNodeFactory.instance.numberNode(3), Map.of()));
    }

    @Test
    void evaluateShouldRefuseAMissingValue() {
        assertEquals(List.of("Value must be a string holding a CEL expression"),
                function.evaluate(null, Map.of()));
    }

    @Test
    void evaluateShouldAcceptNamesTheVariablesListDeclares() {
        assertEquals(List.of(), evaluate("a + b > 2", Map.of("variables", List.of("a", "b"))));
    }

    @Test
    void evaluateShouldReportANameTheVariablesDoNotDeclare() {
        List<String> errors = evaluate("a + c > 2", Map.of("variables", List.of("a")));

        assertEquals(1, errors.size());
        assertTrue(errors.get(0).contains("undeclared reference to 'c'"), errors.get(0));
    }

    @Test
    void evaluateShouldAcceptAnExpressionThatFitsTheTypesTheVariablesMapGives() {
        assertEquals(List.of(), evaluate("name + '!'", Map.of("variables", Map.of("name", "string"))));
    }

    @Test
    void evaluateShouldReportAnExpressionThatMisusesATypeTheVariablesMapGives() {
        List<String> errors = evaluate("count + '!'", Map.of("variables", Map.of("count", "int")));

        assertEquals(1, errors.size());
        assertTrue(errors.get(0).contains("found no matching overload"), errors.get(0));
    }

    @Test
    void evaluateShouldAcceptAnExpressionOfTheResultType() {
        assertEquals(List.of(), evaluate("1 < 2", Map.of("resultType", "bool")));
    }

    @Test
    void evaluateShouldReportAnExpressionOfAnotherTypeThanTheResultType() {
        List<String> errors = evaluate("1 + 2", Map.of("resultType", "bool"));

        assertEquals(1, errors.size());
        assertTrue(errors.get(0).contains("expected type 'bool' but found 'int'"), errors.get(0));
    }

    @Test
    void evaluateShouldRequireDeclaredNamesWhenOnlyTheResultTypeIsSet() {
        List<String> errors = evaluate("ready", Map.of("resultType", "bool"));

        assertTrue(errors.get(0).contains("undeclared reference to 'ready'"), errors.get(0));
    }

    @Test
    void evaluateShouldCompareNumbersOfDifferentTypes() {
        assertEquals(List.of(), evaluate("count < 2.5",
                Map.of("variables", Map.of("count", "int"), "resultType", "bool")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "bool      | true",
        "int       | 1",
        "uint      | 1u",
        "double    | 1.5",
        "string    | 'text'",
        "bytes     | b'text'",
        "null_type | null",
        "timestamp | timestamp('2026-01-01T00:00:00Z')",
        "duration  | duration('1s')",
        "dyn       | 1",
        "list      | [1, 'a']",
        "map       | {'a': 1, 2: true}"})
    void evaluateShouldAcceptAValueOfTheTypeEachTypeNameStandsFor(String type, String value) {
        assertEquals(List.of(), evaluate(value, Map.of("resultType", type)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "bool      | 1",
        "int       | 1u",
        "uint      | 1",
        "double    | 1",
        "string    | b'text'",
        "bytes     | 'text'",
        "null_type | 1",
        "timestamp | duration('1s')",
        "duration  | timestamp('2026-01-01T00:00:00Z')",
        "list      | {'a': 1}",
        "map       | [1]"})
    void evaluateShouldRefuseAValueOfAnotherTypeThanTheTypeNameStandsFor(String type, String value) {
        assertEquals(1, evaluate(value, Map.of("resultType", type)).size());
    }

    @Test
    void evaluateShouldUseListAndMapAsCollectionsOfDyn() {
        assertEquals(List.of(), evaluate("items.size() > 0 && 'id' in fields",
                Map.of("variables", Map.of("items", "list", "fields", "map"))));
    }

    @Test
    void evaluateShouldRefuseAVariablesOptionThatIsNeitherAListNorAMap() {
        assertEquals(List.of("Option variables must be a list of names or a map of names to CEL types"),
                evaluate("a", Map.of("variables", "a")));
    }

    @Test
    void evaluateShouldRefuseAVariablesListWithANameThatIsNotAString() {
        assertEquals(List.of("Option variables must list names as strings, not 3"),
                evaluate("a", Map.of("variables", List.of("a", 3))));
    }

    @Test
    void evaluateShouldNameTheKnownTypesWhenAVariableHasAnUnknownType() {
        assertEquals(List.of("Unknown CEL type 'integer' for option variables.count; use one of "
                        + "bool, bytes, double, duration, dyn, int, list, map, null_type, string, "
                        + "timestamp, uint"),
                evaluate("count", Map.of("variables", Map.of("count", "integer"))));
    }

    @Test
    void evaluateShouldRefuseATypeThatIsNotAString() {
        assertTrue(evaluate("count", Map.of("variables", Map.of("count", 5))).get(0)
                .startsWith("Unknown CEL type '5' for option variables.count;"));
    }

    @Test
    void evaluateShouldRefuseAnUnknownResultType() {
        assertTrue(evaluate("1", Map.of("resultType", "boolean")).get(0)
                .startsWith("Unknown CEL type 'boolean' for option resultType;"));
    }
}
