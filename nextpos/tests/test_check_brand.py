"""The former company name check (NXTPOSV2-350), and the old till's name. Run: python nextpos/tests/test_check_brand.py"""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import check_brand  # noqa: E402

ALLOWED = ["Open-Nodes-Softwares"]


class Hits(unittest.TestCase):
    def test_every_spelling_and_case_is_caught(self):
        for text in ("Open Nodes", "OpenNodes", "open-nodes", "OPEN_NODES", "opennodes", "Open Node support",
                     "com.opennodes.nextpos.poc", "Open\tNodes", "open.nodes"):
            self.assertTrue(check_brand.hits(text, ALLOWED), text)

    def test_the_organisation_in_a_repo_address_is_allowed(self):
        self.assertEqual(check_brand.hits("gh pr list --repo Open-Nodes-Softwares/nextpos-v2", ALLOWED), [])

    def test_a_second_mention_on_an_allowed_line_is_still_caught(self):
        self.assertEqual(len(check_brand.hits("Open-Nodes-Softwares/nextpos-v2 by Open Nodes", ALLOWED)), 1)

    def test_other_words_are_not_caught(self):
        for text in ("opennodezz-dev:branch", "open the nodes list", "NextPOS Admin Team", "reopen nodes"):
            self.assertEqual(check_brand.hits(text, ALLOWED), [], text)


class OldPos(unittest.TestCase):
    """The old till's name (NXTPOSV2-512). Built from two parts, so this file doesn't hold it."""
    NAME = "u" + "pos"

    def test_it_is_caught_in_any_case_and_inside_names_in_code(self):
        n = self.NAME
        for text in (n, n.upper(), n.title(), f"the {n.upper()} import", f"{n}_import.py", f"docs/import-from-{n}.md", f"from{n.title()}",
                     f"{n}Import", f"old_{n}", f"{n}:refund", f"{n.upper()}_FOLDER", f"is{n.upper()}Store"):
            self.assertEqual(len(check_brand.hits(text, [])), 1, text)

    def test_no_allowlist_text_covers_it(self):
        n = self.NAME.upper()
        self.assertTrue(check_brand.hits(f"the {n} store", [f"the {n} store"], "docs/x.md"))

    def test_other_words_are_not_caught(self):
        for text in ("menu" + "Pos", "PopupMenu" + "Position", "menu" + "Position", "the old POS", "set up OS", "group position", "superpose"):
            self.assertEqual(check_brand.hits(text, []), [], text)


class Allowlist(unittest.TestCase):
    def test_the_real_allowlist_reads_and_has_reasons(self):
        self.assertIn(("Open-Nodes-Softwares", None), check_brand.allowed_texts())

    def test_only_in_limits_an_entry_to_its_folders(self):
        # The fork's own allowlist has no folder-limited entry, so this one is made here.
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as f:
            f.write("open-node-solutions.example | internal only | only in: docs/tasks/*, !docs/tasks/public/*\n")
        self.addCleanup(os.remove, f.name)
        entries = check_brand.allowed_texts(f.name)
        line = "See https://open-node-solutions.example/browse/X-1"
        self.assertEqual(check_brand.hits(line, entries, "docs/tasks/X-1.md"), [])
        for path in ("docs/tasks/public/X-1.md", "flutter/lib/main.dart", "README.md", None):
            self.assertTrue(check_brand.hits(line, entries, path), path)

    def test_only_in_must_name_a_folder(self):
        for bad in ("Some text | why | docs/*\n", "Some text | why | only in: !docs/guides/*\n"):
            with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as f:
                f.write(bad)
            self.addCleanup(os.remove, f.name)
            with self.assertRaises(SystemExit):
                check_brand.allowed_texts(f.name)

    def test_an_entry_without_a_reason_is_refused(self):
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as f:
            f.write("Some text\n")
        self.addCleanup(os.remove, f.name)
        with self.assertRaises(SystemExit):
            check_brand.allowed_texts(f.name)


if __name__ == "__main__":
    unittest.main()
