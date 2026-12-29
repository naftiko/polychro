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
"""Tests of lint.py, the GitHub Action's lint step (naftiko/polychro#183).

Run with: python -m unittest discover -s scripts/action -p "test_*.py"
"""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lint  # noqa: E402

# A stand-in for Polychro: records its arguments, prints FAKE_STDOUT, exits with FAKE_EXIT.
FAKE_POLYCHRO = """
import json, os, sys
with open(os.environ["FAKE_ARGS"], "w", encoding="utf-8") as f:
    json.dump(sys.argv[1:], f)
sys.stdout.buffer.write(os.environ.get("FAKE_STDOUT", "").encode("utf-8"))
sys.stderr.buffer.write(os.environ.get("FAKE_STDERR", "").encode("utf-8"))
sys.exit(int(os.environ.get("FAKE_EXIT", "0")))
"""


def sarif(*levels):
    return json.dumps({"runs": [{"results": [{"level": level} for level in levels]}]})


class LintTest(unittest.TestCase):

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = os.path.join(self.tmp.name, "repo")
        for name in ["root.yml", "specs/a.yml", "specs/a.yaml", "specs/b.yaml",
                     "specs/sub/c.yaml", "specs/my spec.yml", ".git/config.yml",
                     ".github/workflows/ci.yml", "notes.txt"]:
            path = os.path.join(self.root, *name.split("/"))
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w", encoding="utf-8") as f:
                f.write("name: x\n")
        self.fake = os.path.join(self.tmp.name, "fake_polychro.py")
        with open(self.fake, "w", encoding="utf-8") as f:
            f.write(FAKE_POLYCHRO)
        self.args_file = os.path.join(self.tmp.name, "args.json")
        self.outputs, self.log = {}, []

    def tearDown(self):
        self.tmp.cleanup()

    def run_lint(self, exit_code=0, stdout="", stderr="", **inputs):
        env = {"GITHUB_WORKSPACE": self.root, "RUNNER_TEMP": self.tmp.name,
               "POLYCHRO_HOME": self.tmp.name, "INPUT_FILES": "**/*.yml"}
        env.update({"INPUT_" + k.upper(): v for k, v in inputs.items()})
        fake_env = {"FAKE_ARGS": self.args_file, "FAKE_EXIT": str(exit_code),
                    "FAKE_STDOUT": stdout, "FAKE_STDERR": stderr}
        with mock.patch.object(lint, "polychro_command", return_value=[sys.executable, self.fake]), \
                mock.patch.dict(os.environ, fake_env):
            return lint.run(env, self.outputs.__setitem__, self.log.append)

    def polychro_args(self):
        """The arguments Polychro received, with its argument file read back."""
        with open(self.args_file, encoding="utf-8") as f:
            args = json.load(f)
        self.assertEqual(1, len(args))
        self.assertTrue(args[0].startswith("@"))
        with open(args[0][1:], encoding="utf-8") as f:
            return [json.loads(line) for line in f.read().splitlines()]

    # --- files ---------------------------------------------------------------------------

    def test_expand_files_should_match_root_files_with_double_star(self):
        self.assertEqual([".github/workflows/ci.yml", "root.yml", "specs/a.yml", "specs/my spec.yml"],
                         lint.expand_files("**/*.yml", self.root))

    def test_expand_files_should_expand_braces(self):
        self.assertEqual(["specs/a.yaml", "specs/a.yml", "specs/b.yaml", "specs/my spec.yml"],
                         lint.expand_files("specs/*.{yml,yaml}", self.root))

    def test_expand_files_should_not_cross_folders_with_a_single_star(self):
        self.assertEqual(["specs/a.yaml", "specs/b.yaml"], lint.expand_files("specs/*.yaml", self.root))

    def test_expand_files_should_match_no_folder_or_several_with_double_star(self):
        self.assertEqual(["specs/a.yaml", "specs/b.yaml", "specs/sub/c.yaml"],
                         lint.expand_files("specs/**/*.yaml", self.root))

    def test_expand_files_should_split_on_commas_and_newlines_outside_braces(self):
        self.assertEqual(["root.yml", "specs/sub/c.yaml"],
                         lint.expand_files("root.yml,\nspecs/sub/*.{yaml,json}", self.root))

    def test_expand_files_should_remove_the_files_of_an_exclusion_pattern(self):
        self.assertEqual([".github/workflows/ci.yml", "root.yml", "specs/a.yml"],
                         lint.expand_files("**/*.yml\n!specs/my*", self.root))
        self.assertEqual([".github/workflows/ci.yml", "root.yml"],
                         lint.expand_files("!specs/**,**/*.yml", self.root))

    def test_expand_files_should_match_hidden_folders_but_never_git(self):
        self.assertIn(".github/workflows/ci.yml", lint.expand_files("**/*.yml", self.root))
        self.assertNotIn(".git/config.yml", lint.expand_files("**/*.yml", self.root))
        self.assertEqual([], lint.expand_files(".git/*.yml", self.root))

    def test_expand_files_should_read_a_leading_dot_slash_as_the_root(self):
        self.assertEqual(["specs/a.yml", "specs/my spec.yml"],
                         lint.expand_files("./specs/*.yml,specs/*.yml", self.root))
        self.assertEqual(["specs/my spec.yml"],
                         lint.expand_files("specs/*.yml,!./specs/a.yml", self.root))

    def test_expand_files_should_read_square_brackets_literally(self):
        with open(os.path.join(self.root, "specs", "[x].yml"), "w") as f:
            f.write("name: x\n")
        self.assertEqual(["specs/[x].yml"], lint.expand_files("specs/[x].yml", self.root))

    def test_expand_braces_should_expand_nested_braces_and_keep_an_unclosed_one(self):
        self.assertEqual(["a.yml", "a.yaml", "b.json"], lint.expand_braces("{a.{yml,yaml},b.json}"))
        self.assertEqual(["a{b"], lint.expand_braces("a{b"))
        self.assertEqual(["a{b.yml", "a{b.yaml"], lint.expand_braces("a{b.{yml,yaml}"))

    def test_split_patterns_should_read_an_unclosed_brace_literally(self):
        self.assertEqual(["a{b.yml", "c.{yml,yaml}", "d.yml"],
                         lint.split_patterns("a{b.yml,c.{yml,yaml},d.yml"))
        self.assertEqual(["a{b", "c}.yml"], lint.split_patterns("a{b\nc}.yml"))

    def test_run_should_pass_a_file_name_with_a_space_as_one_argument(self):
        self.run_lint(stdout=sarif(), files="specs/my spec.yml")
        self.assertEqual("specs/my spec.yml", self.polychro_args()[-1])
        self.assertEqual("--", self.polychro_args()[-2])

    def test_run_should_keep_a_file_name_starting_with_an_at_sign_a_file(self):
        with open(os.path.join(self.root, "@root.yml"), "w") as f:
            f.write("name: x\n")
        self.run_lint(stdout=sarif(), files="@root.yml")
        self.assertEqual("./@root.yml", self.polychro_args()[-1])

    def test_argfile_line_should_escape_quotes_and_backslashes(self):
        self.assertEqual('"a \\"b\\" c\\\\d"', lint.argfile_line('a "b" c\\d'))

    def test_run_should_fail_when_no_file_matches(self):
        with self.assertRaisesRegex(lint.ActionError, "No file matches"):
            self.run_lint(files="nothing/*.yml")

    # --- arguments -----------------------------------------------------------------------

    def test_run_should_pass_ruleset_schema_and_config_as_separate_arguments(self):
        self.run_lint(stdout=sarif(), ruleset="rules dir/r.yml", schema="s.json", config="c.yml")
        args = self.polychro_args()
        self.assertEqual(["lint", "--format", "sarif", "--ruleset", "rules dir/r.yml",
                          "--schema", "s.json", "--config", "c.yml", "--"], args[:10])

    def test_run_should_keep_an_option_value_starting_with_an_at_sign_a_file(self):
        self.run_lint(stdout=sarif(), ruleset="@r.yml", schema="@s.json", config="@c.yml")
        self.assertEqual(["--ruleset", "./@r.yml", "--schema", "./@s.json", "--config", "./@c.yml"],
                         self.polychro_args()[3:9])

    def test_run_should_refuse_an_unknown_format_or_threshold(self):
        with self.assertRaisesRegex(lint.ActionError, "format must be"):
            self.run_lint(format="html")
        with self.assertRaisesRegex(lint.ActionError, "fail-on must be"):
            self.run_lint(fail_on="fatal")

    def test_run_should_refuse_an_info_threshold_with_text_output(self):
        with self.assertRaisesRegex(lint.ActionError, "needs format sarif or json"):
            self.run_lint(format="text", fail_on="info")

    # --- outcome -------------------------------------------------------------------------

    def test_run_should_fail_when_polychro_crashes(self):
        with self.assertRaisesRegex(lint.ActionError, "could not lint \\(exit code 137\\)"):
            self.run_lint(exit_code=137, stderr="java.lang.OutOfMemoryError")
        self.assertIn("java.lang.OutOfMemoryError", self.log)

    def test_run_should_fail_when_the_sarif_output_does_not_parse(self):
        with self.assertRaisesRegex(lint.ActionError, "does not parse"):
            self.run_lint(exit_code=0, stdout="not json")

    def test_run_should_fail_when_the_sarif_output_has_null_runs_or_results(self):
        for output in ('{"runs": null}', '{"runs": [{"results": null}]}'):
            with self.subTest(output), self.assertRaisesRegex(lint.ActionError, "does not parse"):
                self.run_lint(stdout=output)

    def test_run_should_fail_when_polychro_writes_no_output(self):
        # A Java runtime that does not start exits with 1 and writes nothing, whatever the format.
        for fmt in ("sarif", "json", "text", "agent"):
            with self.subTest(fmt), self.assertRaisesRegex(lint.ActionError, "no output"):
                self.run_lint(exit_code=1, stdout="", format=fmt)

    def test_run_should_fail_when_polychro_cannot_be_started(self):
        with mock.patch.object(lint, "polychro_command", return_value=[os.path.join(self.tmp.name, "nope")]):
            with self.assertRaisesRegex(lint.ActionError, "could not be started"):
                lint.run({"GITHUB_WORKSPACE": self.root, "RUNNER_TEMP": self.tmp.name,
                          "POLYCHRO_HOME": self.tmp.name, "INPUT_FILES": "root.yml"},
                         self.outputs.__setitem__, self.log.append)

    def test_run_should_turn_workflow_commands_off_around_polychro_output(self):
        self.run_lint(exit_code=2, stdout="::error::from a linted file", stderr="err", format="text")
        start = self.log.index(next(l for l in self.log if l.startswith("::stop-commands::")))
        token = self.log[start].split("::")[2]
        end = self.log.index("::" + token + "::")
        self.assertLess(start, self.log.index("::error::from a linted file"))
        self.assertGreater(end, self.log.index("::error::from a linted file"))

    def test_run_should_give_each_step_its_own_output_file(self):
        first = self.run_lint(stdout=sarif())["output-file"]
        second = self.run_lint(stdout=sarif())["output-file"]
        self.assertNotEqual(first, second)

    def test_run_should_count_sarif_errors_for_the_error_threshold(self):
        outputs = self.run_lint(exit_code=2, stdout=sarif("error", "warning", "note"))
        self.assertEqual("1", outputs["exit-code"])
        self.assertIn("1 issue(s) at or above 'error'", outputs["summary"])
        self.assertEqual(outputs["output-file"], outputs["sarif-file"])
        self.assertEqual("4", outputs["file-count"])
        self.assertEqual(outputs, self.outputs)

    def test_run_should_count_a_sarif_result_without_level_as_a_warning(self):
        clean = self.run_lint(exit_code=1, stdout=json.dumps({"runs": [{"results": [{}]}]}))
        self.assertEqual("0", clean["exit-code"])
        warned = self.run_lint(exit_code=1, stdout=json.dumps({"runs": [{"results": [{}]}]}),
                               fail_on="warn")
        self.assertEqual("1", warned["exit-code"])

    def test_run_should_pass_when_only_notes_are_below_the_threshold(self):
        outputs = self.run_lint(exit_code=0, stdout=sarif("note"), fail_on="warn")
        self.assertEqual("0", outputs["exit-code"])
        self.assertIn("No issues at or above 'warn'", outputs["summary"])

    def test_run_should_count_json_diagnostics_by_severity(self):
        diagnostics = json.dumps([{"severity": "info"}, {"severity": "hint"}])
        self.assertEqual("0", self.run_lint(stdout=diagnostics, format="json")["exit-code"])
        self.assertEqual("1", self.run_lint(stdout=diagnostics, format="json",
                                            fail_on="info")["exit-code"])
        self.assertNotIn("sarif-file", self.run_lint(stdout=diagnostics, format="json"))

    def test_run_should_fail_when_the_json_output_is_not_a_list(self):
        with self.assertRaisesRegex(lint.ActionError, "does not parse"):
            self.run_lint(stdout="{}", format="json")

    def test_run_should_use_the_exit_code_for_text_output(self):
        self.assertEqual("1", self.run_lint(exit_code=2, stdout="ERROR x", format="text")["exit-code"])
        self.assertEqual("0", self.run_lint(exit_code=1, stdout="WARN x", format="text")["exit-code"])
        self.assertEqual("1", self.run_lint(exit_code=1, stdout="WARN x", format="agent",
                                            fail_on="warn")["exit-code"])
        self.assertIn("WARN x", self.log)

    # --- command and entry point ---------------------------------------------------------

    def test_polychro_command_should_run_the_bundled_java_on_the_jar(self):
        current = os.path.join(self.tmp.name, "home", "current")
        java = "java.exe" if os.name == "nt" else "java"
        os.makedirs(os.path.join(current, "bin"))
        open(os.path.join(current, "bin", java), "w").close()
        command = lint.polychro_command(os.path.join(self.tmp.name, "home"))
        self.assertEqual([os.path.join(current, "bin", java), "--sun-misc-unsafe-memory-access=allow",
                          "-XX:+VerifySharedSpaces",
                          "-XX:SharedArchiveFile=" + os.path.join(current, "polychro.jsa"),
                          "-Xlog:cds*=off", "-jar", os.path.join(current, "jars", "polychro.jar")],
                         command)

    def test_polychro_command_should_leave_out_the_unsafe_option_for_java_21(self):
        current = os.path.join(self.tmp.name, "home", "current")
        java = "java.exe" if os.name == "nt" else "java"
        os.makedirs(os.path.join(current, "jre", "bin"))
        open(os.path.join(current, "jre", "bin", java), "w").close()
        with open(os.path.join(current, "jre", "release"), "w") as f:
            f.write('JAVA_VERSION="21.0.3"\n')
        command = lint.polychro_command(os.path.join(self.tmp.name, "home"))
        self.assertEqual(os.path.join(current, "jre", "bin", java), command[0])
        self.assertNotIn("--sun-misc-unsafe-memory-access=allow", command)
        self.assertEqual(os.path.join(current, "polychro.jar"), command[-1])

    def test_polychro_command_should_fail_without_an_installation(self):
        with self.assertRaisesRegex(lint.ActionError, "No Polychro installation"):
            lint.polychro_command(os.path.join(self.tmp.name, "nowhere"))

    def test_main_should_write_the_outputs_and_fail_the_step_on_an_error(self):
        github_output = os.path.join(self.tmp.name, "output.txt")
        env = {"GITHUB_OUTPUT": github_output, "GITHUB_WORKSPACE": self.root,
               "INPUT_FILES": "nothing/*.yml", "POLYCHRO_HOME": self.tmp.name}
        with mock.patch.dict(os.environ, env):
            self.assertEqual(1, lint.main())
        with open(github_output, encoding="utf-8") as f:
            content = f.read()
        self.assertRegex(content, r"exit-code<<(EOF_\w+)\n2\n\1\n")

    def run_main_in_cp1252(self, **env):
        """Runs main() in a process whose output is a cp1252 pipe, as in a Windows workflow step.
        Returns the exit code, the log and the content of GITHUB_OUTPUT."""
        github_output = os.path.join(self.tmp.name, "output.txt")
        code = ("import sys, lint; "
                "lint.polychro_command = lambda home: [sys.executable, sys.argv[1]]; "
                "sys.exit(lint.main())")
        process = subprocess.run(
            [sys.executable, "-c", code, self.fake], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            env={**os.environ, "PYTHONPATH": os.path.dirname(os.path.abspath(lint.__file__)),
                 "PYTHONUTF8": "0", "PYTHONIOENCODING": "cp1252", "GITHUB_OUTPUT": github_output,
                 "GITHUB_WORKSPACE": self.root, "RUNNER_TEMP": self.tmp.name,
                 "POLYCHRO_HOME": self.tmp.name, "FAKE_ARGS": self.args_file, **env})
        with open(github_output, encoding="utf-8") as f:
            return process.returncode, process.stdout.decode("utf-8"), f.read()

    def test_main_should_log_non_ascii_output_and_file_names_on_windows(self):
        name = "sp\u00e9c-\u2192-\u65e5\u672c.yml"
        with open(os.path.join(self.root, name), "w", encoding="utf-8") as f:
            f.write("name: x\n")
        code, log, outputs = self.run_main_in_cp1252(
            INPUT_FILES=name, INPUT_FORMAT="text", FAKE_EXIT="2",
            FAKE_STDOUT="ERROR " + name, FAKE_STDERR="warning \u2192 \ufffd")
        self.assertEqual(0, code, log)  # the action fails in a later step
        self.assertIn("ERROR " + name, log)
        self.assertIn("warning \u2192 \ufffd", log)
        self.assertRegex(outputs, r"exit-code<<(EOF_\w+)\n1\n\1\n")
        self.assertEqual(name, self.polychro_args()[-1])

    def test_main_should_report_a_non_ascii_pattern_that_matches_nothing_on_windows(self):
        code, log, outputs = self.run_main_in_cp1252(INPUT_FILES="\u65e5\u672c/*.yml")
        self.assertEqual(1, code, log)
        self.assertIn("::error::No file matches \u65e5\u672c/*.yml", log)
        self.assertRegex(outputs, r"exit-code<<(EOF_\w+)\n2\n\1\n")


if __name__ == "__main__":
    unittest.main()
