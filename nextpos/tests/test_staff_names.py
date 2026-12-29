"""What store staff see on a station says NextPOS, not RustDesk (NXTPOSV2RS-89).

The session window's title (taskbar, Alt+Tab, the window itself) and the program's file details (Task
Manager's name for it, the file's properties) are NextPOS's. RustDesk's internal name stays where Windows
and the kit find the program by it: the settings folder, the service, the Apps list entry, the exe.
Run: python nextpos/tests/test_staff_names.py
"""
import os
import re
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RUNNER = os.path.join(ROOT, "flutter", "windows", "runner")
SERVER_PAGE = os.path.join(ROOT, "flutter", "lib", "desktop", "pages", "server_page.dart")
SHOWN = "NextPOS Remote Support"


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def rc_value(text, name):
    m = re.search(r'VALUE\s+"%s",\s+"([^"]*)"' % re.escape(name), text)
    return m.group(1) if m else None


def cm_title(main_cpp):
    """The literal the session (connection manager) window is created with."""
    m = re.search(r"if \(is_cm_page\) \{(.*?)\}", main_cpp, re.S)
    assert m, "main.cpp no longer picks a title for the session window"
    t = re.search(r"window_title\s*=\s*(.+?);", m.group(1), re.S)
    assert t, "main.cpp's session window branch sets no title"
    return t.group(1).strip()


class SessionWindow(unittest.TestCase):
    def test_the_session_window_is_named_for_nextpos(self):
        self.assertEqual(cm_title(read(os.path.join(RUNNER, "main.cpp"))), 'L"%s"' % SHOWN)

    def test_it_matches_the_title_the_session_page_sets(self):
        self.assertIn("kNextposWindowTitle = '%s'" % SHOWN, read(SERVER_PAGE))

    def test_the_single_instance_lookup_still_uses_the_internal_name(self):
        self.assertIn("FindWindowW(getWindowClassName(), app_name.c_str())", read(os.path.join(RUNNER, "main.cpp")))


class FileDetails(unittest.TestCase):
    def setUp(self):
        with open(os.path.join(RUNNER, "Runner.rc"), encoding="utf-8", errors="replace") as f:
            self.rc = f.read()

    def test_task_manager_and_properties_say_nextpos(self):
        self.assertEqual(rc_value(self.rc, "FileDescription"), SHOWN)
        self.assertEqual(rc_value(self.rc, "ProductName"), SHOWN)
        self.assertEqual(rc_value(self.rc, "CompanyName"), "NextPOS")

    def test_the_exe_name_and_rustdesks_notice_stay(self):
        # The kit and NextPOS find rustdesk.exe by name; AGPL keeps RustDesk's copyright notice.
        self.assertEqual(rc_value(self.rc, "OriginalFilename"), "rustdesk.exe")
        self.assertIn("Purslane", rc_value(self.rc, "LegalCopyright") or "")


if __name__ == "__main__":
    unittest.main()
