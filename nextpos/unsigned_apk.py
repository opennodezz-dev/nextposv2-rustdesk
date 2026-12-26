"""NextPOS: the production app without any signature, for the owner to sign with NextPOS's release key (NXTPOSV2RS-14).

The build signs every app with a throwaway key, so the bench can install it. The owner's signing command takes only an
unsigned file. This writes one from the built app: the same entries, in the same order, with the same compression and
the same bytes, minus the old-style (v1) signature files in META-INF. Writing a new zip also drops the APK signing
block (v2 and v3), which sits outside the entries. Align it afterwards with Android's zipalign (-P 16 -f 4).

  python nextpos/unsigned_apk.py <signed.apk> <out-unsigned.apk>
"""

import re
import sys
import zipfile

# v1 signature files: the manifest, and each signer's .SF and its signature block.
V1 = re.compile(r"^META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))$", re.IGNORECASE)


def is_signature(name: str) -> bool:
    return bool(V1.match(name))


def unsign(src: str, dst: str) -> list[str]:
    """Copies src to dst without signature files; returns the names it left out."""
    dropped = []
    with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout:
        for info in zin.infolist():
            if is_signature(info.filename):
                dropped.append(info.filename)
                continue
            data = zin.read(info)
            out = zipfile.ZipInfo(info.filename, info.date_time)
            out.compress_type = info.compress_type
            out.external_attr = info.external_attr
            out.create_system = info.create_system
            zout.writestr(out, data)
    return dropped


def check_same_contents(signed: str, unsigned: str) -> None:
    """Every entry but the signature files is there, byte for byte, with the same compression; nothing else is."""
    with zipfile.ZipFile(signed) as a, zipfile.ZipFile(unsigned) as b:
        want = [i for i in a.infolist() if not is_signature(i.filename)]
        got = b.infolist()
        if [i.filename for i in want] != [i.filename for i in got]:
            raise SystemExit("FAIL: the unsigned app's entries differ from the built app's")
        for i, j in zip(want, got):
            if i.compress_type != j.compress_type or a.read(i) != b.read(j):
                raise SystemExit(f"FAIL: {i.filename} changed")


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    dropped = unsign(sys.argv[1], sys.argv[2])
    check_same_contents(sys.argv[1], sys.argv[2])
    with open(sys.argv[2], "rb") as f:
        if b"APK Sig Block 42" in f.read():
            raise SystemExit("FAIL: a signing block is still there")
    print(f"PASS: {sys.argv[2]} has the built app's contents and no signature (left out: {', '.join(dropped) or 'nothing'})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
