#!/usr/bin/env python3
"""Bundle a zero-unpack Python 3.12 + QuickJS + yt-dlp runtime into Android jniLibs."""

import argparse
from collections import deque
import io
import marshal
import os
import re
import shutil
import struct
import sys
import time
import urllib.request
import zipfile

LIBRARY_AAR_URL = (
    "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android/"
    "library/0.18.1/library-0.18.1.aar"
)
YTDLP_LATEST_URL = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"

RENAME_EXACT = {
    "libpython3.12.so.1.0": "libpython3_12_1_0.so",
    "libcrypto.so.3": "libcrypto_3.so",
    "libssl.so.3": "libssl_3.so",
    "libz.so.1": "libz_1.so",
    "libexpat.so.1": "libexpat_1.so",
    "liblzma.so.5": "liblzma_5.so",
    "libbz2.so.1.0": "libbz2_1_0.so",
}

VERSIONED_SO_RE = re.compile(r"^(lib.+)\.so\.([0-9]+(?:\.[0-9]+)*)$")

ANDROID_SYSTEM_LIBS = {
    "libc.so",
    "libm.so",
    "libdl.so",
    "liblog.so",
    "libandroid.so",
    "libz.so",
}

SKIP_DYNLOAD = {
    "_ctypes_test",
    "_curses",
    "_curses_panel",
    "_dbm",
    "_gdbm",
    "_testbuffer",
    "_testcapi",
    "_testclinic",
    "_testimportmultiple",
    "_testinternalcapi",
    "_testmultiphase",
    "_testsinglephase",
    "_xxinterpchannels",
    "_xxsubinterpreters",
    "_xxtestfuzz",
    "ossaudiodev",
    "readline",
    "xxlimited",
    "xxlimited_35",
    "xxsubtype",
}

STDLIB_EXCLUDE_PREFIXES = (
    "site-packages/",
    "test/",
    "idlelib/",
    "tkinter/",
    "turtledemo/",
    "ensurepip/",
)

STDLIB_STORE_PREFIXES = (
    "encodings/",
    "codecs.py",
    "codecs.pyc",
)


def map_soname(name: str) -> str:
    if name in RENAME_EXACT:
        mapped = RENAME_EXACT[name]
        assert len(mapped) == len(name), (name, mapped)
        return mapped
    m = VERSIONED_SO_RE.match(name)
    if m:
        mapped = f"{m.group(1)}_{m.group(2).replace('.', '_')}.so"
        assert len(mapped) == len(name), (name, mapped)
        return mapped
    return name


def download_file(url: str, dest: str, validate_zip: bool = False, retries: int = 3) -> None:
    os.makedirs(os.path.dirname(os.path.abspath(dest)), exist_ok=True)
    if validate_zip and os.path.isfile(dest) and os.path.getsize(dest) > 100_000:
        try:
            with zipfile.ZipFile(dest) as zf:
                if zf.namelist():
                    return
        except Exception:
            pass
    last_err = None
    for attempt in range(1, retries + 1):
        tmp = f"{dest}.tmp"
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Euphrates-CI-Bundler/1.0"})
            with urllib.request.urlopen(req, timeout=90) as resp, open(tmp, "wb") as out:
                shutil.copyfileobj(resp, out, 256 * 1024)
            os.replace(tmp, dest)
            return
        except Exception as err:
            last_err = err
            if os.path.exists(tmp):
                os.remove(tmp)
            if attempt < retries:
                time.sleep(2 * attempt)
    raise RuntimeError(f"Failed to download {url}: {last_err}")


def inspect_and_patch_elf(blob: bytes) -> tuple[bytes, str | None, list[str]]:
    if blob[:4] != b"\x7fELF":
        return blob, None, []
    ei_class = blob[4]
    ei_data = blob[5]
    if ei_data != 1:
        raise ValueError(f"Unsupported ELF endianness: {ei_data}")
    data = bytearray(blob)

    if ei_class == 2:
        (e_shoff,) = struct.unpack_from("<Q", data, 40)
        e_shentsize, e_shnum = struct.unpack_from("<HH", data, 58)

        def read_sh(idx: int) -> tuple[int, int, int, int]:
            off = e_shoff + idx * e_shentsize
            _, sh_type, _, _, sh_offset, sh_size, sh_link = struct.unpack_from(
                "<IIQQQQI", data, off
            )
            return sh_type, sh_offset, sh_size, sh_link

        dyn_ent_size = 16
        dyn_fmt = "<qQ"
    elif ei_class == 1:
        (e_shoff,) = struct.unpack_from("<I", data, 32)
        e_shentsize, e_shnum = struct.unpack_from("<HH", data, 46)

        def read_sh(idx: int) -> tuple[int, int, int, int]:
            off = e_shoff + idx * e_shentsize
            _, sh_type, _, _, sh_offset, sh_size, sh_link = struct.unpack_from(
                "<IIIIIII", data, off
            )
            return sh_type, sh_offset, sh_size, sh_link

        dyn_ent_size = 8
        dyn_fmt = "<iI"
    else:
        raise ValueError(f"Unsupported ELF class: {ei_class}")

    soname: str | None = None
    needed: list[str] = []
    for i in range(e_shnum):
        sh_type, sh_offset, sh_size, sh_link = read_sh(i)
        if sh_type != 6:  # SHT_DYNAMIC
            continue
        _, str_off, str_size, _ = read_sh(sh_link)
        pos = sh_offset
        end = sh_offset + sh_size
        while pos + dyn_ent_size <= end:
            d_tag, d_val = struct.unpack_from(dyn_fmt, data, pos)
            pos += dyn_ent_size
            if d_tag == 0:
                break
            if d_tag in (1, 14):  # DT_NEEDED=1, DT_SONAME=14
                s_start = str_off + d_val
                s_end = data.index(b"\x00", s_start, str_off + str_size)
                cur = data[s_start:s_end].decode("utf-8")
                new = map_soname(cur)
                if new != cur:
                    new_b = new.encode("utf-8")
                    assert len(new_b) == s_end - s_start
                    data[s_start:s_end] = new_b
                if d_tag == 14:
                    soname = new
                else:
                    needed.append(new)
    return bytes(data), soname, needed


def compile_py_to_pyc(src_bytes: bytes, filename: str) -> bytes | None:
    import importlib.util

    try:
        src = src_bytes.decode("utf-8")
        code = compile(src, filename, "exec", dont_inherit=True, optimize=0)
    except Exception:
        return None
    header = importlib.util.MAGIC_NUMBER + struct.pack("<III", 0, 0, len(src_bytes) & 0xFFFFFFFF)
    return header + marshal.dumps(code)


def build_ytdlp_zipapp(raw_bytes: bytes, use_pyc: bool) -> tuple[bytes, str]:
    pk = raw_bytes.find(b"PK\x03\x04")
    if pk < 0 or len(raw_bytes) < 500_000:
        raise RuntimeError("Invalid yt-dlp zipapp binary")

    version = "unknown"
    out_buf = io.BytesIO()
    out_buf.write(b"#!/usr/bin/env python3\n")
    with zipfile.ZipFile(io.BytesIO(raw_bytes[pk:]), "r") as zin, zipfile.ZipFile(
        out_buf, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6
    ) as zout:
        for info in zin.infolist():
            if info.is_dir():
                continue
            name = info.filename
            data = zin.read(name)
            if name == "yt_dlp/version.py":
                m = re.search(
                    r"""__version__\s*=\s*['"]([^'"]+)['"]""",
                    data.decode("utf-8", errors="replace"),
                )
                if m:
                    version = m.group(1)
            if use_pyc and name.endswith(".py"):
                pyc_bytes = compile_py_to_pyc(data, name)
                if pyc_bytes is not None:
                    zout.writestr(name + "c", pyc_bytes)
                    if name == "yt_dlp/version.py":
                        zout.writestr(name, data)
                    continue
            zout.writestr(name, data)
    return out_buf.getvalue(), version


def make_boot_script() -> bytes:
    script = """import _frozen_importlib
import _frozen_importlib_external
import posix
import sys

native_dir = __file__.rsplit("/", 1)[0]
stdlib_zip = native_dir + "/libpython_stdlib.zip.so"


class _NativeDynloadFinder:
    def find_spec(self, fullname, path, target=None):
        if "." in fullname:
            return None
        so_path = native_dir + "/libpydyn_" + fullname + ".so"
        try:
            posix.stat(so_path)
        except OSError:
            return None
        loader = _frozen_importlib_external.ExtensionFileLoader(fullname, so_path)
        return _frozen_importlib.ModuleSpec(fullname, loader, origin=so_path)


sys.meta_path.insert(0, _NativeDynloadFinder())

target = sys.argv[1]
sys.argv = sys.argv[1:]
sys.path = [target, stdlib_zip]

import runpy

runpy.run_path(target, run_name="__main__")
"""
    return script.encode("utf-8")


def bundle_abi(
    abi: str,
    aar_zf: zipfile.ZipFile,
    ytdlp_app_bytes: bytes,
    out_root: str,
    use_pyc: bool,
) -> None:
    abi_dir = os.path.join(out_root, abi)
    if os.path.isdir(abi_dir):
        shutil.rmtree(abi_dir)
    os.makedirs(abi_dir, exist_ok=True)

    py_bin, _, py_needed = inspect_and_patch_elf(aar_zf.read(f"jni/{abi}/libpython.so"))
    qjs_bin, _, qjs_needed = inspect_and_patch_elf(aar_zf.read(f"jni/{abi}/libqjs.so"))
    zip_so_bytes = aar_zf.read(f"jni/{abi}/libpython.zip.so")

    top_libs_by_key: dict[str, tuple[str, bytes, list[str]]] = {}
    usr_lib_symlinks: dict[str, str] = {}
    written_files: dict[str, list[str]] = {}

    open(os.path.join(abi_dir, "libpython.so"), "wb").write(py_bin)
    written_files["libpython.so"] = py_needed
    open(os.path.join(abi_dir, "libqjs.so"), "wb").write(qjs_bin)
    written_files["libqjs.so"] = qjs_needed
    open(os.path.join(abi_dir, "libytdlp_boot.so"), "wb").write(make_boot_script())
    open(os.path.join(abi_dir, "libytdlp_app.so"), "wb").write(ytdlp_app_bytes)

    queue: deque[str] = deque(py_needed + qjs_needed)
    stdlib_buf = io.BytesIO()
    cacert_written = False

    with zipfile.ZipFile(io.BytesIO(zip_so_bytes), "r") as inner, zipfile.ZipFile(
        stdlib_buf, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6
    ) as stdzf:
        for info in inner.infolist():
            if info.is_dir():
                continue
            n = info.filename
            mode = (info.external_attr >> 16) & 0o170000
            if mode == 0o120000:
                if n.startswith("usr/lib/") and "/" not in n[len("usr/lib/") :]:
                    target = inner.read(n).decode("utf-8", errors="replace").strip()
                    usr_lib_symlinks[os.path.basename(n)] = os.path.basename(target)
                continue
            if n == "usr/etc/tls/cert.pem":
                open(os.path.join(abi_dir, "libpython_cacert.so"), "wb").write(inner.read(n))
                cacert_written = True
            elif n.startswith("usr/lib/") and "/" not in n[len("usr/lib/") :]:
                base = os.path.basename(n)
                if ".so" not in base:
                    continue
                patched, soname, needed = inspect_and_patch_elf(inner.read(n))
                mapped_base = map_soname(base)
                entry = (soname or mapped_base, patched, needed)
                top_libs_by_key[mapped_base] = entry
                top_libs_by_key[base] = entry
                if soname:
                    top_libs_by_key[soname] = entry
            elif "/lib-dynload/" in n and n.endswith(".so"):
                base = os.path.basename(n)
                mod = base.split(".", 1)[0]
                if mod in SKIP_DYNLOAD:
                    continue
                patched, _, needed = inspect_and_patch_elf(inner.read(n))
                out_name = f"libpydyn_{mod}.so"
                open(os.path.join(abi_dir, out_name), "wb").write(patched)
                written_files[out_name] = needed
                queue.extend(needed)
            elif n.startswith("usr/lib/python3.12/") and n.endswith(".py"):
                rel = n[len("usr/lib/python3.12/") :]
                if rel.startswith(STDLIB_EXCLUDE_PREFIXES):
                    continue
                raw_py = inner.read(n)
                target_name = rel
                payload = raw_py
                if use_pyc:
                    compiled = compile_py_to_pyc(raw_py, rel)
                    if compiled is not None:
                        target_name = rel + "c"
                        payload = compiled
                zi = zipfile.ZipInfo(target_name)
                zi.compress_type = (
                    zipfile.ZIP_STORED
                    if target_name.startswith(STDLIB_STORE_PREFIXES)
                    else zipfile.ZIP_DEFLATED
                )
                stdzf.writestr(zi, payload)

    for link_name, tgt_base in usr_lib_symlinks.items():
        mapped_tgt = map_soname(tgt_base)
        entry = top_libs_by_key.get(mapped_tgt) or top_libs_by_key.get(tgt_base)
        if entry is not None and link_name not in top_libs_by_key:
            soname_or_name, blob, needed = entry
            out_name = (
                link_name if soname_or_name in (mapped_tgt, tgt_base) else soname_or_name
            )
            top_libs_by_key[link_name] = (out_name, blob, needed)

    open(os.path.join(abi_dir, "libpython_stdlib.zip.so"), "wb").write(stdlib_buf.getvalue())

    while queue:
        dep = queue.popleft()
        if dep in ANDROID_SYSTEM_LIBS or dep in written_files:
            continue
        match = top_libs_by_key.get(dep)
        if match is None:
            raise RuntimeError(f"[{abi}] Unresolved shared library dependency: {dep}")
        target_name, blob, needed = match
        if target_name not in written_files:
            open(os.path.join(abi_dir, target_name), "wb").write(blob)
            written_files[target_name] = needed
            queue.extend(needed)
        if dep != target_name and dep not in written_files:
            # Also handle SONAME vs filename mismatch cleanly if both differ
            open(os.path.join(abi_dir, dep), "wb").write(blob)
            written_files[dep] = needed

    required = [
        "libpython.so",
        "libqjs.so",
        "libpython_stdlib.zip.so",
        "libpython_cacert.so",
        "libytdlp_boot.so",
        "libytdlp_app.so",
        "libpydyn__ssl.so",
    ]
    for req_file in required:
        p = os.path.join(abi_dir, req_file)
        if not os.path.isfile(p) or os.path.getsize(p) == 0:
            raise RuntimeError(f"[{abi}] Missing required bundled file: {req_file}")
    if not cacert_written:
        raise RuntimeError(f"[{abi}] Missing cert.pem inside libpython.zip.so")

    for fname, deps in written_files.items():
        for dep in deps:
            if dep not in ANDROID_SYSTEM_LIBS and not os.path.isfile(os.path.join(abi_dir, dep)):
                raise RuntimeError(f"[{abi}] Broken DT_NEEDED link in {fname}: {dep}")

    total_mb = sum(
        os.path.getsize(os.path.join(abi_dir, f)) for f in os.listdir(abi_dir)
    ) / (1024.0 * 1024.0)
    print(
        f"[{abi}] Bundled {len(os.listdir(abi_dir))} files into {abi_dir} "
        f"({total_mb:.2f} MB uncompressed, pyc={use_pyc})"
    )


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--abis", default="arm64-v8a")
    parser.add_argument("--out", default="app/src/main/jniLibs")
    parser.add_argument("--cache-dir", default=".cache/ytdlp-runtime")
    parser.add_argument("--skip-pyc", action="store_true")
    args = parser.parse_args()

    use_pyc = sys.version_info[:2] == (3, 12) and not args.skip_pyc
    aar_path = os.path.join(args.cache_dir, "library-0.18.1.aar")
    ytdlp_raw_path = os.path.join(args.cache_dir, "yt-dlp")

    download_file(LIBRARY_AAR_URL, aar_path, validate_zip=True)
    download_file(YTDLP_LATEST_URL, ytdlp_raw_path, validate_zip=False)

    ytdlp_raw = open(ytdlp_raw_path, "rb").read()
    ytdlp_app_bytes, ytdlp_ver = build_ytdlp_zipapp(ytdlp_raw, use_pyc=use_pyc)
    print(
        f"Prepared yt-dlp zipapp version={ytdlp_ver} "
        f"({len(ytdlp_app_bytes) / 1048576:.2f} MB, pyc={use_pyc})"
    )

    abis = [a.strip() for a in args.abis.split(",") if a.strip()]
    with zipfile.ZipFile(aar_path, "r") as aar_zf:
        for abi in abis:
            bundle_abi(abi, aar_zf, ytdlp_app_bytes, args.out, use_pyc=use_pyc)


if __name__ == "__main__":
    main()
