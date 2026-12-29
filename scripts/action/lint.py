#!/usr/bin/env python3
# Copyright 2026 Naftiko
#
# Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
# in compliance with the License. You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
# or implied. See the License for the specific language governing permissions and limitations under
# the License.
"""Runs `polychro lint` for the Polychro GitHub Action (action.yml), naftiko/polychro#183.

Reads the action's inputs from INPUT_* environment variables (never from text pasted into a
script), expands the `files` patterns, runs Polychro with the file names in an argument file,
and decides the outcome from Polychro's exit code and output:

- exit 0, 1 or 2 with an output that parses: counts the diagnostics at or above `fail-on` and
  writes the step outputs; the action fails in a later step, after the SARIF upload;
- any other exit code, an empty output or one that does not parse: Polychro could not lint, so
  this script fails the step at once, with Polychro's error output.

Standard library only, Python 3.8 or newer: it runs on the Python of every GitHub-hosted runner.
"""
import json
import os
import re
import secrets
import subprocess
import sys

# Diagnostic severities in the JSON output, most severe first.
SEVERITY_RANK = {"error": 0, "warn": 1, "info": 2, "hint": 3}
# SARIF levels: info and hint are both written as "note". A result without a level is a warning
# (SARIF 2.1.0, 3.27.10).
SARIF_RANK = {"error": 0, "warning": 1, "note": 2, "none": 3}
SARIF_THRESHOLD = {"error": 0, "warn": 1, "info": 2, "hint": 2}
FORMATS = {"sarif": "sarif", "json": "json", "text": "txt", "agent": "txt"}


class ActionError(Exception):
    """A problem with the action's inputs or with running Polychro: fails the step."""


# --- files -------------------------------------------------------------------------------

def closing_brace(text, start):
    """The index of the brace that closes the one at `start`, or -1: an unclosed one is literal."""
    depth = 0
    for i in range(start, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return i
    return -1


def split_patterns(text):
    """Splits `files` on newlines, and on commas outside braces ({yml,yaml})."""
    patterns = []
    for line in re.split(r"[\r\n]", text):
        start = i = 0
        while i < len(line):
            if line[i] == "{":
                i = max(i, closing_brace(line, i))
            elif line[i] == ",":
                patterns.append(line[start:i])
                start = i + 1
            i += 1
        patterns.append(line[start:])
    return [p.strip() for p in patterns if p.strip()]


def expand_braces(pattern):
    """Expands {a,b} alternatives, nested ones included: specs/*.{yml,yaml} gives two patterns."""
    start = pattern.find("{")
    while start >= 0 and closing_brace(pattern, start) < 0:
        start = pattern.find("{", start + 1)
    if start < 0:
        return [pattern]
    end = closing_brace(pattern, start)
    options, current, depth = [], [], 0
    for char in pattern[start + 1:end]:
        if char == "," and depth == 0:
            options.append("".join(current))
            current = []
            continue
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
        current.append(char)
    options.append("".join(current))
    prefix, suffix = pattern[:start], pattern[end + 1:]
    return [expanded for option in options for expanded in expand_braces(prefix + option + suffix)]


def pattern_regex(pattern):
    """A regular expression for one brace-free pattern, matched against a relative path with '/'
    separators: `*` and `?` stay within a folder, `**/` matches any number of folders (none
    included), a `**` elsewhere matches anything; every other character is literal."""
    pattern = pattern.replace("\\", "/")
    while pattern.startswith("./"):
        pattern = pattern[2:]
    out, i = [], 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            out.append("(?:.*/)?")
            i += 3
        elif pattern.startswith("**", i):
            out.append(".*")
            i += 2
        elif pattern[i] == "*":
            out.append("[^/]*")
            i += 1
        elif pattern[i] == "?":
            out.append("[^/]")
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    return re.compile("".join(out) + r"\Z")


def walk_files(root):
    """Every file under `root`, relative, with '/' separators. The .git folder is left out, and
    links to folders are not followed."""
    for folder, dirs, names in os.walk(root):
        dirs[:] = [d for d in dirs if d != ".git"]
        relative = os.path.relpath(folder, root).replace(os.sep, "/")
        for name in names:
            yield name if relative == "." else relative + "/" + name


def expand_files(text, root):
    """Files under `root` matching the patterns, relative, with '/' separators, sorted.

    `*` and `?` match within a folder, `**` matches any number of folders (none included, so
    **/*.yml also matches a .yml file at the root), {a,b} gives alternatives, and a pattern
    starting with ! removes the files it matches, whatever the order of the patterns. Hidden
    files and folders match like any other; the .git folder is never linted.
    """
    include, exclude = [], []
    for pattern in split_patterns(text):
        target = exclude if pattern.startswith("!") else include
        target.extend(pattern_regex(p) for p in expand_braces(pattern.lstrip("!")))
    return sorted(path for path in walk_files(root)
                  if any(r.match(path) for r in include) and not any(r.match(path) for r in exclude))


# --- outcome -----------------------------------------------------------------------------

def count_at_or_above(fail_on, output_format, output):
    """Counts the diagnostics at or above `fail-on` in a SARIF or JSON output."""
    if output_format == "sarif":
        data = json.loads(output)
        threshold = SARIF_THRESHOLD[fail_on]
        return sum(1 for run in data.get("runs", []) for result in run.get("results", [])
                   if SARIF_RANK.get(result.get("level", "warning"), 1) <= threshold)
    diagnostics = json.loads(output)
    if not isinstance(diagnostics, list):
        raise ValueError("the JSON output is not a list of diagnostics")
    threshold = SEVERITY_RANK[fail_on]
    return sum(1 for d in diagnostics if SEVERITY_RANK.get(d.get("severity"), 0) <= threshold)


def exceeds_by_exit_code(fail_on, exit_code):
    """For text and agent output: Polychro exits with 2 for errors and 1 for warnings only."""
    return exit_code == 2 or (fail_on == "warn" and exit_code == 1)


# --- running Polychro --------------------------------------------------------------------

def java_major(runtime):
    """The major Java version of the runtime in the folder `runtime` (the parent of its bin
    folder), from its `release` file, or None."""
    try:
        with open(os.path.join(runtime, "release"), encoding="utf-8") as f:
            found = re.search(r'JAVA_VERSION="(\d+)', f.read())
    except OSError:
        return None
    return int(found.group(1)) if found else None


def polychro_command(home):
    """The java command the installer's launcher runs, called directly: on Windows, a .cmd
    launcher would pass its arguments through cmd.exe. Keep the options in sync with the
    launchers of scripts/install.sh and scripts/install.ps1. Releases before 1.0.0-beta11 bundle
    Java 21, which refuses --sun-misc-unsafe-memory-access, so it is passed from Java 23 on."""
    current = os.path.join(home, "current")
    java = "java.exe" if os.name == "nt" else "java"
    for java_path, jar_path in ((os.path.join("bin", java), os.path.join("jars", "polychro.jar")),
                                (os.path.join("jre", "bin", java), "polychro.jar")):
        if os.path.isfile(os.path.join(current, java_path)):
            command = [os.path.join(current, java_path)]
            major = java_major(os.path.dirname(os.path.dirname(command[0])))
            if major is None or major >= 23:
                command.append("--sun-misc-unsafe-memory-access=allow")
            return command + ["-XX:+VerifySharedSpaces",
                              "-XX:SharedArchiveFile=" + os.path.join(current, "polychro.jsa"),
                              "-Xlog:cds*=off", "-jar", os.path.join(current, jar_path)]
    raise ActionError("No Polychro installation found in " + current)


def argfile_line(value):
    """One argument of a picocli argument file: quoted, with backslashes and quotes escaped."""
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'


def safe_file_argument(path):
    """A file path as an argument: one starting with @ would be read as an argument file."""
    return "./" + path if path.startswith("@") else path


def unique_name(env):
    """A name for this step's files: two runs of the action in one job must not share them."""
    step = re.sub(r"[^A-Za-z0-9_.-]", "_", env.get("GITHUB_ACTION", ""))
    return "polychro-" + (step + "-" if step else "") + secrets.token_hex(4)


def run(env, write_output, log):
    """Runs the lint and returns the step's outputs. Raises ActionError to fail the step."""
    output_format = env.get("INPUT_FORMAT", "sarif").strip().lower() or "sarif"
    if output_format not in FORMATS:
        raise ActionError("format must be one of " + ", ".join(FORMATS) + ", not " + output_format)
    fail_on = env.get("INPUT_FAIL_ON", "error").strip().lower() or "error"
    if fail_on not in SEVERITY_RANK:
        raise ActionError("fail-on must be one of error, warn, info, hint, not " + fail_on)
    if fail_on in ("info", "hint") and output_format not in ("sarif", "json"):
        raise ActionError("fail-on " + fail_on + " needs format sarif or json: the exit code of "
                          "the " + output_format + " format only tells errors and warnings")

    root = env.get("GITHUB_WORKSPACE") or os.getcwd()
    patterns = env.get("INPUT_FILES", "")
    files = expand_files(patterns, root)
    if not files:
        raise ActionError("No file matches " + ", ".join(split_patterns(patterns))
                          + ": check the files input")

    arguments = ["lint", "--format", output_format]
    for name, flag in (("INPUT_RULESET", "--ruleset"), ("INPUT_SCHEMA", "--schema"),
                       ("INPUT_CONFIG", "--config")):
        if env.get(name, "").strip():
            arguments += [flag, safe_file_argument(env[name].strip())]
    arguments += ["--"] + [safe_file_argument(f) for f in files]

    # The arguments go in a picocli argument file: a command line holding thousands of file
    # names would pass the operating system's limit (32,767 characters on Windows).
    temp = env.get("RUNNER_TEMP") or root
    name = unique_name(env)
    argfile = os.path.join(temp, name + ".args")
    with open(argfile, "w", encoding="utf-8") as f:
        f.write("\n".join(argfile_line(a) for a in arguments) + "\n")
    output_file = os.path.join(temp, name + "." + FORMATS[output_format])
    log("Linting %d file(s) with Polychro" % len(files))

    command = polychro_command(env["POLYCHRO_HOME"]) + ["@" + argfile]
    try:
        with open(output_file, "w", encoding="utf-8") as out:
            process = subprocess.run(command, cwd=root, stdout=out, stderr=subprocess.PIPE,
                                     encoding="utf-8", errors="replace", check=False)
    except OSError as e:
        raise ActionError("Polychro could not be started: " + str(e)) from e
    with open(output_file, encoding="utf-8", errors="replace") as out:
        output = out.read()
    # Polychro's output and errors quote the linted files, which could hold workflow commands
    # (::add-mask::, ::error::...): they are printed with the commands turned off.
    stop = secrets.token_hex(16)
    log("::stop-commands::" + stop)
    if process.stderr:
        log(process.stderr.rstrip())
    if output_format in ("text", "agent") and output.strip():
        log(output.rstrip())
    log("::" + stop + "::")

    if process.returncode not in (0, 1, 2):
        raise ActionError("Polychro could not lint (exit code %d)" % process.returncode)
    if not output.strip():
        # Every format writes something when Polychro lints, if only "No issues found.": an
        # empty output is a usage error, a missing file or a Java runtime that did not start.
        raise ActionError("Polychro could not lint (exit code %d, no output)" % process.returncode)
    if output_format in ("sarif", "json"):
        try:
            count = count_at_or_above(fail_on, output_format, output)
        except (ValueError, AttributeError, TypeError) as e:
            raise ActionError("Polychro's " + output_format + " output does not parse ("
                              + str(e) + "): it could not lint") from e
        exceeded = count > 0
        summary = ("%d issue(s) at or above '%s'" % (count, fail_on)) if exceeded \
            else "No issues at or above '%s'" % fail_on
    else:
        exceeded = exceeds_by_exit_code(fail_on, process.returncode)
        summary = ("Issues at or above '%s'" % fail_on) if exceeded \
            else "No issues at or above '%s'" % fail_on

    outputs = {"output-file": output_file, "file-count": str(len(files)),
               "exit-code": "1" if exceeded else "0", "summary": "**Polychro Lint:** " + summary}
    if output_format == "sarif":
        outputs["sarif-file"] = output_file
    for key, value in outputs.items():
        write_output(key, value)
    return outputs


def github_output_writer(path):
    """Writes step outputs in the multi-line form, so a value holding a newline stays whole."""
    def write_output(key, value):
        if path:
            delimiter = "EOF_" + secrets.token_hex(8)
            with open(path, "a", encoding="utf-8") as f:
                f.write("%s<<%s\n%s\n%s\n" % (key, delimiter, value, delimiter))
    return write_output


def main():
    if sys.version_info < (3, 8):
        print("::error::The Polychro action needs Python 3.8 or newer on the runner", flush=True)
        return 1
    # On Windows, Python writes to a pipe, as in a workflow step, in the ANSI code page: printing a
    # file name or a message with a character outside it would raise UnicodeEncodeError.
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    write_output = github_output_writer(os.environ.get("GITHUB_OUTPUT"))
    try:
        outputs = run(os.environ, write_output, lambda line: print(line, flush=True))
    except ActionError as e:
        message = " ".join(str(e).split())
        write_output("exit-code", "2")
        write_output("summary", "**Polychro Lint:** " + message)
        print("::error::" + message, flush=True)
        return 1
    print(outputs["summary"], flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
