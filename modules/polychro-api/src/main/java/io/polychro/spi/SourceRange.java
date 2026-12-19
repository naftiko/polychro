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
package io.polychro.spi;

/**
 * A 0-based line/column range within a source document.
 *
 * <p>Every range is 0-based on both axes, to match Spectral and the LSP {@code Position}
 * convention that editor consumers expect (a value at file line 1 / column 1 is
 * {@code startLine == 0}, {@code startColumn == 0}). The end is exclusive. A producer that reads
 * 1-based positions from a parser converts them with {@link #fromOneBased(int, int, int, int)}.
 * Output formats that count from 1, such as SARIF, add 1 when they write a range (issue #266).
 *
 * @param startLine   0-based start line
 * @param startColumn 0-based start column
 * @param endLine     0-based end line
 * @param endColumn   0-based exclusive end column
 */
public record SourceRange(int startLine, int startColumn, int endLine, int endColumn) {

    /**
     * The range of 1-based positions, as most parsers report them (jsoup, json-structure, Checkov).
     * A position below 1, such as an unknown column, gives 0.
     *
     * @param startLine   1-based start line
     * @param startColumn 1-based start column
     * @param endLine     1-based end line
     * @param endColumn   1-based exclusive end column
     * @return the 0-based range
     */
    public static SourceRange fromOneBased(int startLine, int startColumn, int endLine, int endColumn) {
        return new SourceRange(Math.max(0, startLine - 1), Math.max(0, startColumn - 1),
                Math.max(0, endLine - 1), Math.max(0, endColumn - 1));
    }
}
