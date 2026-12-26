"""Checks that a signed APK is an unsigned one plus a signature, which is what F-Droid requires.

Usage: same_apk.py signed.apk unsigned.apk
"""
import struct
import sys
import zipfile


def parts(path):
    """Returns the files, the signing block and the central directory of an APK, as bytes."""
    with zipfile.ZipFile(path) as apk:
        directory = apk.start_dir
    with open(path, "rb") as file:
        data = file.read()
    end = data.rindex(b"PK\x05\x06")
    start = directory
    if data[directory - 16:directory] == b"APK Sig Block 42":
        start = directory - 8 - struct.unpack("<Q", data[directory - 24:directory - 16])[0]
    return data[:start], data[start:directory], data[directory:end]


signed, unsigned = parts(sys.argv[1]), parts(sys.argv[2])
if not signed[1]:
    sys.exit("The first APK has no signature.")
if unsigned[1]:
    sys.exit("The second APK is signed.")
# Signing may add zeros so that the signature starts at a round offset.
if signed[0].rstrip(b"\0") != unsigned[0].rstrip(b"\0") or signed[2] != unsigned[2]:
    with zipfile.ZipFile(sys.argv[1]) as a, zipfile.ZipFile(sys.argv[2]) as b:
        names = sorted(set(a.namelist()) | set(b.namelist()))
        both = set(a.namelist()) & set(b.namelist())
        different = [n for n in names if n not in both or a.read(n) != b.read(n)]
    sys.exit(f"The APKs differ: {', '.join(different) or 'only in how they are packed'}")
print("The APKs are identical apart from the signature.")
