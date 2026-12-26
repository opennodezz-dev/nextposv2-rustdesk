"""The product is NextPOS and our people are the NextPOS Admin Team (NXTPOSV2-350, owner 2026-12-16).

The former company name must not come back. This fails when a change adds it, in any spelling and
any case, anywhere it doesn't have a reason to be: a changed file's added lines, a file's new name,
the commit messages, or the pull request's title and description. The only places it may stay are
in nextpos/brand-allowlist.txt, which only the owner changes (guard area "loop").

  python tools/check_brand.py --base origin/main      check what this branch adds (CI)
  python tools/check_brand.py --count                 how many lines in the repo still hold it,
                                                      by top folder, outside the allowlist

The old till our customers move from isn't named either (NXTPOSV2-512, owner 2026-12-23): the feature is "Import",
the source "the old POS". No allowlist covers it.

CI passes the pull request's title and description in PR_TITLE and PR_BODY.
"""
import argparse
import fnmatch
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ALLOWLIST = os.path.join(ROOT, "nextpos", "brand-allowlist.txt")
# Any spelling: with or without a space, dash, underscore or dot between the two words, any case.
NAME = re.compile(r"(?<![a-z])open[\s_.\-]*nodes?(?![a-z])", re.IGNORECASE)
# The old till's name (NXTPOSV2-512), in any case, as a word or inside a name in code: _x, xImport, fromX. Not
# RustDesk's names for a menu's position. Written with a bracket, so this file doesn't hold the name itself.
OLD_POS = re.compile(r"(?<![A-Za-z])(?i:[u]pos)|(?<![A-Z])[U]POS|[U]pos")
# Files that must hold the spellings to do their job.
EXEMPT = {"nextpos/brand-allowlist.txt", "nextpos/check_brand.py", "nextpos/tests/test_check_brand.py"}


def allowed_texts(path=ALLOWLIST):
    """Each allowlist line is '<exact text> | <reason>', or '<exact text> | <reason> | only in:
    <folder/*>, !<folder/*>, ...' (owner, 2026-12-22): a hit inside that text is allowed, and with
    'only in', only in files matching one of the folders and none of the '!' ones. Never in a commit
    message or a pull request, which aren't files. Each entry is (text, None) or (text, [globs])."""
    texts = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = [p.strip() for p in line.split(" | ")]
            if len(parts) < 2 or not parts[1]:
                raise SystemExit(f"FAIL: allowlist line without a reason: {line}")
            where = None
            if len(parts) > 2:
                if not parts[2].lower().startswith("only in:"):
                    raise SystemExit(f"FAIL: allowlist line's third part must start 'only in:': {line}")
                where = [g.strip() for g in parts[2][len("only in:"):].split(",") if g.strip()]
                if not any(not g.startswith("!") for g in where):
                    raise SystemExit(f"FAIL: allowlist line's 'only in' names no folder: {line}")
            texts.append((parts[0], where))
    return texts


def applies(where, path):
    """Whether an entry's 'only in' lets it count in this file."""
    if where is None:
        return True
    if path is None:
        return False
    path = path.replace("\\", "/")
    if any(fnmatch.fnmatchcase(path, g[1:]) for g in where if g.startswith("!")):
        return False
    return any(fnmatch.fnmatchcase(path, g) for g in where if not g.startswith("!"))


def hits(line, allowed, path=None):
    """The spellings in a line that no allowlist text covers. `path`: the file the line is in, or
    None for a commit message or pull request."""
    found = [m.group(0) for m in OLD_POS.finditer(line)]
    entries = [(a, None) if isinstance(a, str) else a for a in allowed]
    for m in NAME.finditer(line):
        covered = False
        for text, where in entries:
            if not applies(where, path):
                continue
            start = line.find(text)
            while start != -1:
                if start <= m.start() and m.end() <= start + len(text):
                    covered = True
                    break
                start = line.find(text, start + 1)
            if covered:
                break
        if not covered:
            found.append(m.group(0))
    return found


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, encoding="utf-8",
                          errors="replace", check=True).stdout


def added_lines(base):
    """(file, line) for every line this branch adds, and each new or renamed file's name."""
    out = []
    current = None
    for line in git("diff", "--unified=0", "--no-color", "--find-renames", f"{base}...HEAD").splitlines():
        if line.startswith("+++ "):
            current = line[6:] if line.startswith("+++ b/") else None
            if current:
                out.append((current, current))
        elif line.startswith("+") and current:
            out.append((current, line[1:]))
    return out


def check(base, pr_title="", pr_body=""):
    allowed = allowed_texts()
    problems = []
    for path, line in added_lines(base):
        if path in EXEMPT:
            continue
        for h in hits(line, allowed, path):
            problems.append(f"{path}: adds \"{h}\": {line.strip()[:120]}")
    for sha_line in git("log", "--format=%H %s%n%b%x00", f"{base}..HEAD").split("\x00"):
        for line in sha_line.splitlines():
            for h in hits(line, allowed):
                problems.append(f"a commit message holds \"{h}\": {line.strip()[:120]}")
    for label, text in (("the pull request's title", pr_title), ("the pull request's description", pr_body)):
        for line in (text or "").splitlines():
            for h in hits(line, allowed):
                problems.append(f"{label} holds \"{h}\": {line.strip()[:120]}")
    return problems


def count():
    allowed = allowed_texts()
    by_folder = {}
    for path in git("ls-files").splitlines():
        if path in EXEMPT:
            continue
        full = os.path.join(ROOT, path)
        n = len(hits(path, allowed, path))
        try:
            with open(full, encoding="utf-8") as f:
                for line in f:
                    n += len(hits(line, allowed, path))
        except (UnicodeDecodeError, FileNotFoundError, IsADirectoryError, PermissionError):  # a submodule is a folder
            pass
        if n:
            top = path.split("/", 1)[0] if "/" in path else "(top)"
            by_folder[top] = by_folder.get(top, 0) + n
    return by_folder


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base", help="the branch this is checked against, such as origin/main")
    parser.add_argument("--count", action="store_true", help="count what's left in the repo")
    args = parser.parse_args(argv)
    if args.count or not args.base:
        folders = count()
        total = sum(folders.values())
        print(f"The former company name outside the allowlist, and the old till's name: {total}")
        for top, n in sorted(folders.items(), key=lambda kv: -kv[1]):
            print(f"  {top}: {n}")
        if not args.base:
            return 0
    problems = check(args.base, os.environ.get("PR_TITLE", ""), os.environ.get("PR_BODY", ""))
    if problems:
        print("FAIL: this change adds a name that must not come back. The old till our customers move from: say \"the old "
              "POS\", and \"Import\" for the feature (NXTPOSV2-512; no exceptions). The former company name: say \"NextPOS\" for the product and "
              "\"NextPOS Admin Team\" for our people (NXTPOSV2-350). Only the owner adds to "
              "nextpos/brand-allowlist.txt.")
        for p in problems:
            print("  " + p)
        return 1
    print("PASS: nothing added holds the former company name or the old till's.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
