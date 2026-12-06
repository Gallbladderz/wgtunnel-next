#!/usr/bin/env python3
import hashlib
import json
import subprocess
import sys
import tempfile
from pathlib import Path
from zipfile import ZipFile


NATIVE_LIBRARIES = {
    "libam-go.so": "backend-android-jni",
    "libam.so": "backend-android-jni",
    "libam-quick.so": "backend-android-jni",
    "libhev-socks5-tunnel.so": "hevtunnel",
}


def text_hash(objcopy, scratch, contents):
    source = scratch / "source.elf"
    section = scratch / "text.bin"
    source.write_bytes(contents)
    subprocess.run(
        [objcopy, "-O", "binary", "--only-section=.text", source, section],
        check=True,
    )
    data = section.read_bytes()
    if not data:
        raise ValueError("Empty ELF .text section")
    return hashlib.sha256(data).hexdigest()


def verify(workspace, objcopy, scratch, apk_dir, aar_type):
    elements = json.loads((apk_dir / "output-metadata.json").read_text())["elements"]
    expected_abis = {"arm64-v8a", "armeabi-v7a", "x86", "x86_64"}
    local_hashes = {}
    for module in sorted(set(NATIVE_LIBRARIES.values())):
        aar_path = workspace / "core" / module / "build/outputs/aar" / f"{module}-{aar_type}.aar"
        with ZipFile(aar_path) as aar:
            for abi in sorted(expected_abis):
                for library, owner in NATIVE_LIBRARIES.items():
                    if owner == module:
                        local_hashes[abi, library] = text_hash(
                            objcopy, scratch, aar.read(f"jni/{abi}/{library}")
                        )

    if not elements or not any(element["type"] == "UNIVERSAL" for element in elements):
        raise ValueError(f"{apk_dir}: universal APK is missing")

    for element in elements:
        apk_path = apk_dir / element["outputFile"]
        filters = {
            entry["value"] for entry in element["filters"] if entry["filterType"] == "ABI"
        }
        with ZipFile(apk_path) as apk:
            for abi in sorted(filters or expected_abis):
                for library in NATIVE_LIBRARIES:
                    name = f"lib/{abi}/{library}"
                    actual = text_hash(objcopy, scratch, apk.read(name))
                    if actual != local_hashes[abi, library]:
                        raise ValueError(f"{apk_path.name}: {name} differs from local AAR")
                    print(f"{apk_path.name} {name} .text SHA-256 {actual}")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="verify-local-core-") as directory:
        workspace = Path(sys.argv[1])
        apk_dir = (
            Path(sys.argv[3])
            if len(sys.argv) > 3
            else workspace / "android/app/build/outputs/apk/standalone/debug"
        )
        aar_type = sys.argv[4] if len(sys.argv) > 4 else "debug"
        verify(workspace, sys.argv[2], Path(directory), apk_dir, aar_type)
