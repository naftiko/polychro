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
package io.polychro.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.polychro.spi.Diagnostic;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Formats diagnostics as SARIF 2.1.0 (Static Analysis Results Interchange Format).
 */
public class SarifFormatter implements DiagnosticFormatter {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SARIF_VERSION = "2.1.0";
    private static final String SARIF_SCHEMA = "https://docs.oasis-open.org/sarif/sarif/v2.1.0/sarif-schema-2.1.0.json";

    @Override
    public String format(List<Diagnostic> diagnostics) {
        ObjectNode sarif = MAPPER.createObjectNode();
        sarif.put("version", SARIF_VERSION);
        sarif.put("$schema", SARIF_SCHEMA);

        ArrayNode runs = MAPPER.createArrayNode();
        ObjectNode run = MAPPER.createObjectNode();

        // Tool info
        ObjectNode tool = MAPPER.createObjectNode();
        ObjectNode driver = MAPPER.createObjectNode();
        driver.put("name", "polychro");
        driver.put("version", "0.1.0");

        // Rules: one entry per rule id, which results point to with ruleIndex. The SARIF schema
        // requires unique rules, and two results of the same rule (the same problem in two files,
        // issue #184) would otherwise repeat it.
        ArrayNode rules = MAPPER.createArrayNode();
        Map<String, Integer> ruleIndexes = new HashMap<>();
        ArrayNode results = MAPPER.createArrayNode();

        if (diagnostics != null) {
            for (int i = 0; i < diagnostics.size(); i++) {
                Diagnostic d = diagnostics.get(i);
                String ruleId = d.code() != null ? d.code() : "rule-" + i;

                // Add the rule definition, once per rule id
                Integer ruleIndex = ruleIndexes.get(ruleId);
                if (ruleIndex == null) {
                    ruleIndex = rules.size();
                    ruleIndexes.put(ruleId, ruleIndex);
                    ObjectNode ruleNode = MAPPER.createObjectNode();
                    ruleNode.put("id", ruleId);
                    if (d.code() != null) {
                        ObjectNode shortDesc = MAPPER.createObjectNode();
                        shortDesc.put("text", d.code());
                        ruleNode.set("shortDescription", shortDesc);
                    }
                    rules.add(ruleNode);
                }

                // Add result
                ObjectNode result = MAPPER.createObjectNode();
                result.put("ruleId", ruleId);
                result.put("ruleIndex", ruleIndex);
                result.put("level", sarifLevel(d));
                ObjectNode message = MAPPER.createObjectNode();
                message.put("text", d.message());
                result.set("message", message);

                // The file is the physical location, with the range as its region: SARIF needs an
                // artifact for a region. The JSON path inside the document is a logical location
                // (issue #184).
                if (d.file() != null || d.path() != null) {
                    ArrayNode locations = MAPPER.createArrayNode();
                    ObjectNode location = MAPPER.createObjectNode();

                    if (d.file() != null) {
                        ObjectNode physicalLocation = MAPPER.createObjectNode();
                        ObjectNode artifactLocation = MAPPER.createObjectNode();
                        artifactLocation.put("uri", artifactUri(d.file()));
                        physicalLocation.set("artifactLocation", artifactLocation);
                        if (d.range() != null) {
                            // A SourceRange is 0-based; a SARIF region is 1-based (issue #266).
                            ObjectNode region = MAPPER.createObjectNode();
                            region.put("startLine", d.range().startLine() + 1);
                            region.put("startColumn", d.range().startColumn() + 1);
                            region.put("endLine", d.range().endLine() + 1);
                            region.put("endColumn", d.range().endColumn() + 1);
                            physicalLocation.set("region", region);
                        }
                        location.set("physicalLocation", physicalLocation);
                    }
                    if (d.path() != null) {
                        ObjectNode logicalLocation = MAPPER.createObjectNode();
                        logicalLocation.put("fullyQualifiedName", d.path());
                        location.set("logicalLocations", MAPPER.createArrayNode().add(logicalLocation));
                    }

                    locations.add(location);
                    result.set("locations", locations);
                }

                results.add(result);
            }
        }

        driver.set("rules", rules);
        tool.set("driver", driver);
        run.set("tool", tool);
        run.set("results", results);
        runs.add(run);
        sarif.set("runs", runs);

        return sarif.toPrettyString();
    }

    /**
     * The SARIF {@code artifactLocation.uri} of a file named as the caller named it. A relative
     * file gives a relative URI reference, with {@code /} separators and {@code .} segments
     * dropped, which GitHub Code Scanning resolves against the repository root. An absolute file
     * gives a {@code file:} URI. Characters outside the URI path characters are percent-encoded
     * as UTF-8.
     */
    static String artifactUri(String file) {
        return artifactUri(file, File.separatorChar);
    }

    /** {@link #artifactUri(String)} for a file named with the given separator. */
    static String artifactUri(String file, char separator) {
        String path = file.replace(separator, '/');
        if (separator == '\\' && path.length() > 2 && path.charAt(1) == ':' && path.charAt(2) == '/'
                && Character.isLetter(path.charAt(0))) {
            // A Windows drive path: file:///C:/dir/file
            return "file:///" + path.substring(0, 2) + encodePath(path.substring(2));
        }
        if (separator == '\\' && path.startsWith("//")) {
            // A Windows UNC path: file://server/share/dir/file
            return "file:" + encodePath(path);
        }
        if (path.startsWith("/")) {
            // An absolute path: file:///dir/file
            return "file://" + encodePath(path.replaceFirst("^/+", "/"));
        }
        StringBuilder uri = new StringBuilder();
        for (String segment : path.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (!uri.isEmpty()) {
                uri.append('/');
            }
            uri.append(encodeSegment(segment));
        }
        return uri.toString();
    }

    private static String encodePath(String path) {
        StringBuilder encoded = new StringBuilder();
        String[] segments = path.split("/", -1);
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                encoded.append('/');
            }
            encoded.append(encodeSegment(segments[i]));
        }
        return encoded.toString();
    }

    private static String encodeSegment(String segment) {
        StringBuilder encoded = new StringBuilder();
        for (byte b : segment.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || "-._~!$&'()*+,;=@".indexOf(c) >= 0) {
                encoded.append(c);
            } else {
                encoded.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return encoded.toString();
    }

    private String sarifLevel(Diagnostic d) {
        return switch (d.severity()) {
            case ERROR -> "error";
            case WARN -> "warning";
            case INFO -> "note";
            case HINT -> "note";
        };
    }
}
