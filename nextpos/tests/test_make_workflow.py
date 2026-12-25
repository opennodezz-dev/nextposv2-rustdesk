"""The build workflow's generator: which pull requests may skip the build, and which runs are trusted (NXTPOSV2RS-58).
Run: python nextpos/tests/test_make_workflow.py"""
import os
import pathlib
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import make_workflow  # noqa: E402

WORKFLOW = make_workflow.OUT.read_text(encoding="utf-8")


class Ignores(unittest.TestCase):
    def ignores(self, text):
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as f:
            f.write(text)
        self.addCleanup(os.remove, f.name)
        return make_workflow.build_ignores(pathlib.Path(f.name))

    def test_the_real_list_reads(self):
        self.assertIn("docs/**", make_workflow.build_ignores())

    def test_comments_and_blank_lines_are_skipped(self):
        self.assertEqual(self.ignores("# x\n\ndocs/**   # why\n"), ["docs/**"])

    def test_anything_the_build_reads_is_refused(self):
        for bad in ("src/nextpos.rs", "flutter/**", "libs/hbb_common/**", "res/x", ".github/workflows/x.yml", "Cargo.lock",
                    "build.py", "nextpos/make_workflow.py", "nextpos/unsigned_apk.py", "nextpos/android-callers.txt",
                    "nextpos/android-callers-bench.txt", "nextpos/tests/test_unsigned_apk.py", "**", "*", "**/*"):
            with self.assertRaises(SystemExit, msg=bad):
                self.ignores(bad + "\n")

    def test_a_negation_or_a_quote_is_refused(self):
        for bad in ("!docs/**", "docs/it's"):
            with self.assertRaises(SystemExit, msg=bad):
                self.ignores(bad + "\n")


class Workflow(unittest.TestCase):
    def test_pull_requests_skip_only_the_listed_files(self):
        start = WORKFLOW.index("  pull_request:\n")
        block = WORKFLOW[start:WORKFLOW.index("\npermissions:", start)]
        listed = [l.strip()[3:-1] for l in block.splitlines() if l.strip().startswith("- '")]
        self.assertEqual(listed, make_workflow.build_ignores())

    def test_master_builds_after_every_merge(self):
        self.assertIn('branches: ["NXTPOSV2RS-*", master]', WORKFLOW)

    def test_only_work_branch_pushes_and_manual_runs_are_trusted(self):
        self.assertNotIn("github.event_name != 'pull_request'", WORKFLOW)
        # Every secret but the signing service's own key is behind the trusted test, and so is every upload.
        for line in WORKFLOW.splitlines():
            if "secrets." in line and "SIGN_SECRET_KEY" not in line and "with:" not in line:
                if line.strip().startswith(("signingKeyBase64:", "alias:", "keyStorePassword:", "keyPassword:")):
                    continue   # the signing action runs only when ANDROID_SIGNING_KEY, itself trusted-only, is set
                if line.strip().startswith("NEXTPOS_ARTIFACT_PASSWORD:"):
                    continue   # in steps whose own `if:` is the trusted test, checked below
                self.assertIn(make_workflow.TRUSTED, line, line)
        for step in ("NextPOS - encrypt the app", "NextPOS - upload", "NextPOS - encrypt and upload the installer"):
            places = [i for i in range(len(WORKFLOW)) if WORKFLOW.startswith("- name: " + step + "\n", i)]
            self.assertTrue(places, step)
            for at in places:
                self.assertIn("if: " + make_workflow.TRUSTED, WORKFLOW[at:at + 400], step)

    def test_the_trusted_test_excludes_pull_requests_and_masters_merge_build(self):
        t = make_workflow.TRUSTED
        self.assertIn("github.event_name == 'workflow_dispatch'", t)
        self.assertIn("github.event_name == 'push' && github.ref != 'refs/heads/master'", t)
        self.assertNotIn("pull_request", t)


if __name__ == "__main__":
    unittest.main()
