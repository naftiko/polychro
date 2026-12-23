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

import com.fasterxml.jackson.databind.JsonNode;
import dev.cel.common.CelIssue;
import dev.cel.common.CelOptions;
import dev.cel.common.CelSourceLocation;
import dev.cel.common.CelValidationResult;
import dev.cel.common.types.CelType;
import dev.cel.common.types.ListType;
import dev.cel.common.types.MapType;
import dev.cel.common.types.SimpleType;
import dev.cel.compiler.CelCompilerBuilder;
import dev.cel.compiler.CelCompilerFactory;
import dev.cel.parser.CelStandardMacro;
import io.polychro.ruleset.RuleFunction;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The {@code cel} rule function: the value is a CEL expression that cel-java accepts.
 *
 * <p>With no option, the expression only has to parse. Two options add a type check, in which
 * every name the expression reads must be declared:
 *
 * <ul>
 *   <li>{@code variables}: the names the expression may read, either as a list (each name is then
 *       of type {@code dyn}) or as a map of each name to its type;
 *   <li>{@code resultType}: the type the expression must have, such as {@code bool}.
 * </ul>
 *
 * <p>Types are named as CEL names them: {@code bool}, {@code int}, {@code uint}, {@code double},
 * {@code string}, {@code bytes}, {@code null_type}, {@code timestamp}, {@code duration},
 * {@code dyn}, and {@code list} and {@code map} for a list or map of {@code dyn}.
 *
 * <p>A failure gives one message per issue cel-java reports, with its 1-based line and column in
 * the expression.
 */
class CelFunction implements RuleFunction {

    static final String NAME = "cel";

    /** Numbers of different types compare, as the CEL specification allows and Ikanos does. */
    private static final CelOptions OPTIONS = CelOptions.current()
            .enableHeterogeneousNumericComparisons(true)
            .build();

    /** The type names an option may use, and the type each stands for. */
    static final Map<String, CelType> TYPES = types();

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> evaluate(JsonNode targetNode, Map<String, Object> options) {
        if (targetNode == null || !targetNode.isTextual()) {
            return List.of("Value must be a string holding a CEL expression");
        }
        Map<String, CelType> variables;
        CelType resultType;
        try {
            variables = variables(options.get("variables"));
            resultType = resultType(options.get("resultType"));
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
        CelCompilerBuilder builder = CelCompilerFactory.standardCelCompilerBuilder()
                .setOptions(OPTIONS)
                .setStandardMacros(CelStandardMacro.STANDARD_MACROS);
        String expression = targetNode.asText();
        CelValidationResult result;
        if (variables == null && resultType == null) {
            result = builder.build().parse(expression);
        } else {
            if (variables != null) {
                variables.forEach(builder::addVar);
            }
            if (resultType != null) {
                builder.setResultType(resultType);
            }
            result = builder.build().compile(expression);
        }
        return result.getErrors().stream().map(CelFunction::message).toList();
    }

    /**
     * One issue, with the 1-based line and column of the place it points at. cel-java counts
     * columns from 0, in code points; an issue that points nowhere has line -1.
     */
    static String message(CelIssue issue) {
        CelSourceLocation at = issue.getSourceLocation();
        if (at.getLine() < 1) {
            return "Invalid CEL expression: " + issue.getMessage();
        }
        return "Invalid CEL expression at line " + at.getLine() + ", column " + (at.getColumn() + 1)
                + ": " + issue.getMessage();
    }

    /**
     * The {@code variables} option: {@code null} when it is not set, otherwise each name with its
     * type.
     *
     * @throws IllegalArgumentException when the option is neither a list of names nor a map of
     *                                  names to known type names
     */
    static Map<String, CelType> variables(Object option) {
        if (option == null) {
            return null;
        }
        Map<String, CelType> variables = new LinkedHashMap<>();
        if (option instanceof List<?> names) {
            for (Object name : names) {
                if (!(name instanceof String text)) {
                    throw new IllegalArgumentException(
                            "Option variables must list names as strings, not " + name);
                }
                variables.put(text, SimpleType.DYN);
            }
            return variables;
        }
        if (option instanceof Map<?, ?> types) {
            for (Map.Entry<?, ?> entry : types.entrySet()) {
                String name = String.valueOf(entry.getKey());
                variables.put(name, type(entry.getValue(), "variables." + name));
            }
            return variables;
        }
        throw new IllegalArgumentException(
                "Option variables must be a list of names or a map of names to CEL types");
    }

    /** The {@code resultType} option: {@code null} when it is not set. */
    static CelType resultType(Object option) {
        return option == null ? null : type(option, "resultType");
    }

    /** The type a name stands for, as {@code where} (an option) gives it. */
    static CelType type(Object name, String where) {
        CelType type = name instanceof String text ? TYPES.get(text) : null;
        if (type == null) {
            throw new IllegalArgumentException("Unknown CEL type '" + name + "' for option " + where
                    + "; use one of " + String.join(", ", new TreeMap<>(TYPES).keySet()));
        }
        return type;
    }

    private static Map<String, CelType> types() {
        Map<String, CelType> types = new LinkedHashMap<>();
        types.put("bool", SimpleType.BOOL);
        types.put("int", SimpleType.INT);
        types.put("uint", SimpleType.UINT);
        types.put("double", SimpleType.DOUBLE);
        types.put("string", SimpleType.STRING);
        types.put("bytes", SimpleType.BYTES);
        types.put("null_type", SimpleType.NULL_TYPE);
        types.put("timestamp", SimpleType.TIMESTAMP);
        types.put("duration", SimpleType.DURATION);
        types.put("dyn", SimpleType.DYN);
        types.put("list", ListType.create(SimpleType.DYN));
        types.put("map", MapType.create(SimpleType.DYN, SimpleType.DYN));
        return Map.copyOf(types);
    }
}
