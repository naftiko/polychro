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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.polychro.spi.Diagnostic;
import io.polychro.spi.Severity;
import io.polychro.spi.SourceRange;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SarifFormatterTest {

    private final SarifFormatter formatter = new SarifFormatter();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void formatShouldProduceSarifStructure() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, "rule1", "msg", "$.root", null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);

        assertEquals("2.1.0", sarif.get("version").asText());
        assertTrue(sarif.has("$schema"));
        assertTrue(sarif.has("runs"));
        assertEquals(1, sarif.get("runs").size());
    }

    @Test
    void formatShouldIncludeToolInfo() throws Exception {
        Diagnostic d = new Diagnostic(Severity.WARN, null, "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode tool = sarif.get("runs").get(0).get("tool");
        JsonNode driver = tool.get("driver");
        assertEquals("polychro", driver.get("name").asText());
        assertEquals("0.1.0", driver.get("version").asText());
    }

    @Test
    void formatShouldMapErrorToErrorLevel() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, "r1", "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode results = sarif.get("runs").get(0).get("results");
        assertEquals("error", results.get(0).get("level").asText());
    }

    @Test
    void formatShouldMapWarnToWarningLevel() throws Exception {
        Diagnostic d = new Diagnostic(Severity.WARN, "r1", "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode results = sarif.get("runs").get(0).get("results");
        assertEquals("warning", results.get(0).get("level").asText());
    }

    @Test
    void formatShouldMapInfoToNoteLevel() throws Exception {
        Diagnostic d = new Diagnostic(Severity.INFO, "r1", "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode results = sarif.get("runs").get(0).get("results");
        assertEquals("note", results.get(0).get("level").asText());
    }

    @Test
    void formatShouldMapHintToNoteLevel() throws Exception {
        Diagnostic d = new Diagnostic(Severity.HINT, "r1", "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode results = sarif.get("runs").get(0).get("results");
        assertEquals("note", results.get(0).get("level").asText());
    }

    @Test
    void formatShouldPutThePathInALogicalLocationWhenTheDiagnosticHasNoFile() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, "r1", "msg", "$.field", null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode location = sarif.get("runs").get(0).get("results").get(0).get("locations").get(0);
        assertEquals("$.field", location.get("logicalLocations").get(0).get("fullyQualifiedName").asText());
        assertFalse(location.has("physicalLocation"));
    }

    @Test
    void formatShouldPutTheFileInTheArtifactUriAndThePathInALogicalLocation() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, "r1", "msg", "$.field", null)
                .withFile("specs/api.yml");
        String result = formatter.format(List.of(d));
        JsonNode location = mapper.readTree(result).at("/runs/0/results/0/locations/0");
        assertEquals("specs/api.yml", location.at("/physicalLocation/artifactLocation/uri").asText());
        assertFalse(location.get("physicalLocation").has("region"));
        assertEquals("$.field", location.at("/logicalLocations/0/fullyQualifiedName").asText());
    }

    @Test
    void formatShouldIncludeTheRangeAsThe1BasedRegionOfTheFile() throws Exception {
        SourceRange range = new SourceRange(10, 5, 12, 20);
        Diagnostic d = new Diagnostic(Severity.ERROR, "r1", "msg", null, range).withFile("api.yml");
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode location = sarif.get("runs").get(0).get("results").get(0).get("locations").get(0);
        JsonNode region = location.get("physicalLocation").get("region");
        assertEquals(11, region.get("startLine").asInt());
        assertEquals(6, region.get("startColumn").asInt());
        assertEquals(13, region.get("endLine").asInt());
        assertEquals(21, region.get("endColumn").asInt());
        assertFalse(location.has("logicalLocations"));
    }

    @Test
    void formatShouldWriteARangeOnTheFirstLineAsSarifLine1() throws Exception {
        // Issue #266: SARIF requires startLine >= 1; a 0-based range on the first line gave 0.
        Diagnostic d = new Diagnostic(Severity.ERROR, "type", "msg", "$.name", new SourceRange(0, 6, 0, 8))
                .withFile("bad.yml");
        JsonNode region = mapper.readTree(formatter.format(List.of(d)))
                .at("/runs/0/results/0/locations/0/physicalLocation/region");
        assertEquals(1, region.get("startLine").asInt());
        assertEquals(7, region.get("startColumn").asInt());
        assertEquals(1, region.get("endLine").asInt());
        assertEquals(9, region.get("endColumn").asInt());
    }

    @Test
    void formatShouldOmitLocationsWhenNoFileOrPath() throws Exception {
        // A range alone cannot be placed: a SARIF region needs the artifact it belongs to.
        Diagnostic d = new Diagnostic(Severity.WARN, "r1", "msg", null, new SourceRange(1, 0, 1, 4));
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode resultNode = sarif.get("runs").get(0).get("results").get(0);
        assertFalse(resultNode.has("locations"));
    }

    @Test
    void artifactUriShouldMakeARelativeFileARelativeUriWithSlashes() {
        assertEquals("specs/sub/api.yml", SarifFormatter.artifactUri("specs\\sub\\api.yml", '\\'));
        assertEquals("specs/api.yml", SarifFormatter.artifactUri("./specs//./api.yml", '/'));
        assertEquals("../api.yml", SarifFormatter.artifactUri("../api.yml", '/'));
    }

    @Test
    void artifactUriShouldPercentEncodeSpacesColonsPercentAndNonAsciiCharacters() {
        assertEquals("my%20spec%3Av1%25.yml", SarifFormatter.artifactUri("my spec:v1%.yml", '/'));
        assertEquals("caf%C3%A9/a%23b%3Fc.yml", SarifFormatter.artifactUri("café/a#b?c.yml", '/'));
        assertEquals("a-b_c.d~e!$&'()*+,;=@.yml", SarifFormatter.artifactUri("a-b_c.d~e!$&'()*+,;=@.yml", '/'));
    }

    @Test
    void artifactUriShouldMakeAnAbsoluteFileAFileUri() {
        assertEquals("file:///home/me/my%20api.yml", SarifFormatter.artifactUri("/home/me/my api.yml", '/'));
        assertEquals("file:///home/api.yml", SarifFormatter.artifactUri("//home/api.yml", '/'));
        assertEquals("file:///C:/work/my%20api.yml", SarifFormatter.artifactUri("C:\\work\\my api.yml", '\\'));
        assertEquals("file://server/share/api.yml", SarifFormatter.artifactUri("\\\\server\\share\\api.yml", '\\'));
        assertEquals("file:///api.yml", SarifFormatter.artifactUri("\\api.yml", '\\'));
    }

    @Test
    void artifactUriShouldTreatADriveLikeNameAsRelativeOutsideWindowsOrWithoutASlash() {
        assertEquals("C%3A/work/api.yml", SarifFormatter.artifactUri("C:/work/api.yml", '/'));
        assertEquals("C%3Aapi.yml", SarifFormatter.artifactUri("C:api.yml", '\\'));
        assertEquals("1%3A/api.yml", SarifFormatter.artifactUri("1:\\api.yml", '\\'));
        assertEquals("ab", SarifFormatter.artifactUri("ab", '\\'));
    }

    @Test
    void artifactUriShouldUseThePlatformSeparator() {
        String expected = java.io.File.separatorChar == '\\' ? "a/b.yml" : "a%5Cb.yml";
        assertEquals(expected, SarifFormatter.artifactUri("a\\b.yml"));
    }

    @Test
    void formatShouldListEachRuleOnceAndPointEveryResultToItsIndex() throws Exception {
        // Issue #184: the same problem in two files gives two results of one rule; SARIF requires
        // the rules to be unique.
        Diagnostic d = new Diagnostic(Severity.WARN, "r1", "msg", "$.x", null);
        Diagnostic other = new Diagnostic(Severity.ERROR, "r2", "msg", "$.y", null);
        JsonNode run = mapper.readTree(formatter.format(
                List.of(d.withFile("a.yml"), other.withFile("a.yml"), d.withFile("b.yml"))))
                .get("runs").get(0);
        JsonNode rules = run.at("/tool/driver/rules");
        assertEquals(2, rules.size());
        assertEquals("r1", rules.get(0).get("id").asText());
        assertEquals("r2", rules.get(1).get("id").asText());
        JsonNode results = run.get("results");
        assertEquals(0, results.get(0).get("ruleIndex").asInt());
        assertEquals(1, results.get(1).get("ruleIndex").asInt());
        assertEquals(0, results.get(2).get("ruleIndex").asInt());
    }

    @Test
    void formatShouldHandleNullDiagnostics() throws Exception {
        String result = formatter.format(null);
        JsonNode sarif = mapper.readTree(result);
        assertEquals(0, sarif.get("runs").get(0).get("results").size());
    }

    @Test
    void formatShouldUseCodeAsRuleId() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, "my-rule", "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode resultNode = sarif.get("runs").get(0).get("results").get(0);
        assertEquals("my-rule", resultNode.get("ruleId").asText());
    }

    @Test
    void formatShouldUseFallbackRuleIdWhenCodeIsNull() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, null, "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode resultNode = sarif.get("runs").get(0).get("results").get(0);
        assertEquals("rule-0", resultNode.get("ruleId").asText());
    }

    @Test
    void formatShouldIncludeRuleDefinitions() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, "test-rule", "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode rules = sarif.get("runs").get(0).get("tool").get("driver").get("rules");
        assertEquals(1, rules.size());
        assertEquals("test-rule", rules.get(0).get("id").asText());
    }

    @Test
    void formatShouldOmitShortDescriptionWhenCodeIsNull() throws Exception {
        Diagnostic d = new Diagnostic(Severity.ERROR, null, "msg", null, null);
        String result = formatter.format(List.of(d));
        JsonNode sarif = mapper.readTree(result);
        JsonNode rules = sarif.get("runs").get(0).get("tool").get("driver").get("rules");
        assertFalse(rules.get(0).has("shortDescription"));
    }
}
