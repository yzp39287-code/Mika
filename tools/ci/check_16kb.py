#!/usr/bin/env python3
"""Fail if any 64-bit native library packaged in an APK lacks 16 KB PT_LOAD alignment.

Usage: python3 tools/ci/check_16kb.py <apk>
Checks every lib/<abi>/*.so in the APK:
  - ELF64: every PT_LOAD p_align >= 0x4000, multiple of 0x4000, and p_vaddr % p_align == p_offset % p_align.
  - ELF32: reported only (16 KB Android devices use 64-bit userland).
  - Unparseable entries under lib/: reported as failures.
Exit 0 iff at least one .so exists, every .so parses as ELF, and no 64-bit library fails.
"""
import struct
import sys
import zipfile
from pathlib import Path

PAGE = 0x4000


def load_headers(data):
    if data[:4] != b"\x7fELF":
        raise ValueError("not an ELF file")
    if len(data) < 16:
        raise ValueError("truncated ELF header")
    cls, endian = data[4], "<" if data[5] == 1 else ">"
    if cls == 2:
        phoff = struct.unpack_from(endian + "Q", data, 32)[0]
        entsize = struct.unpack_from(endian + "H", data, 54)[0]
        phnum = struct.unpack_from(endian + "H", data, 56)[0]
        out = []
        for i in range(phnum):
            o = phoff + i * entsize
            if struct.unpack_from(endian + "I", data, o)[0] != 1:  # PT_LOAD
                continue
            off, vaddr = struct.unpack_from(endian + "QQ", data, o + 8)
            align = struct.unpack_from(endian + "Q", data, o + 48)[0]
            out.append((off, vaddr, align))
        return 64, out
    if cls == 1:
        phoff = struct.unpack_from(endian + "I", data, 28)[0]
        entsize = struct.unpack_from(endian + "H", data, 42)[0]
        phnum = struct.unpack_from(endian + "H", data, 44)[0]
        out = []
        for i in range(phnum):
            o = phoff + i * entsize
            if struct.unpack_from(endian + "I", data, o)[0] != 1:
                continue
            off, vaddr = struct.unpack_from(endian + "II", data, o + 4)
            align = struct.unpack_from(endian + "I", data, o + 28)[0]
            out.append((off, vaddr, align))
        return 32, out
    raise ValueError("bad ELF class")


def check_elf(data):
    bits, loads = load_headers(data)
    if not loads:
        return bits, ["no PT_LOAD segment"]
    problems = []
    for off, vaddr, align in loads:
        if align < PAGE or align % PAGE != 0:
            problems.append(f"PT_LOAD p_align={align:#x} (< 0x4000 or not multiple)")
        elif off % align != vaddr % align:
            problems.append(f"PT_LOAD offset={off:#x} vaddr={vaddr:#x} not congruent mod {align:#x}")
    return bits, problems


def main():
    if len(sys.argv) != 2:
        print("usage: check_16kb.py <apk>", file=sys.stderr)
        return 2
    apk = Path(sys.argv[1])
    failures = []
    checked = 0
    try:
        z = zipfile.ZipFile(apk)
    except (OSError, zipfile.BadZipFile) as e:
        print(f"ERROR: cannot open APK {apk}: {e}", file=sys.stderr)
        return 1
    with z:
        names = sorted(n for n in z.namelist() if n.startswith("lib/") and n.endswith(".so"))
        if not names:
            print("ERROR: no lib/*/*.so entries in APK", file=sys.stderr)
            return 1
        for name in names:
            checked += 1
            abi = name.split("/")[1]
            try:
                bits, problems = check_elf(z.read(name))
            except Exception as e:
                bits, problems = 0, [f"parse error: {e}"]
            if bits == 64 and problems:
                status = "BAD "
                failures.append((name, problems))
            elif bits == 32 and problems:
                status = "WARN"
            elif bits == 0:
                status = "BAD "
                failures.append((name, problems))
            else:
                status = "OK  "
            print(f"{status} {abi:11} {name}" + (f"  [{'; '.join(problems)}]" if problems else ""))
    print(f"\nchecked {checked} native libraries; {len(failures)} failure(s)")
    if failures:
        print("16 KB ELF check FAILED: 64-bit libraries must have PT_LOAD p_align >= 0x4000 and aligned segments.")
        return 1
    print("16 KB ELF check passed for all 64-bit libraries.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
