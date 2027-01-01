"""Build the pinned Android recognizer and verify each bundled model against the app catalogue."""
import gzip
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
from urllib.request import urlopen


VOICE = Path(__file__).resolve().parents[1]
CPP = VOICE / "src/main/cpp"
MANIFEST = VOICE.parent / "modelmanager/src/main/assets/models_manifest.json"
UPSTREAM = "https://raw.githubusercontent.com/dkaraush/tinyasr/"


def build_library(ndk, output, target):
    host = {"linux": "linux-x86_64", "darwin": "darwin-x86_64"}[sys.platform]
    clang = ndk / "toolchains/llvm/prebuilt" / host / "bin/aarch64-linux-android28-clang++"
    crate = CPP / "tinyasr"
    triple = "aarch64-linux-android"
    subprocess.run([
        "cargo", "+1.99.0", "build", "--locked", "--offline", "--release",
        "--manifest-path", crate / "Cargo.toml", "--target-dir", target,
        "--target", triple, "--features", "c-api",
    ], check=True)
    library = output / "jni/arm64-v8a/libunoone_tinyasr.so"
    library.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run([
        clang, "-std=c++17", "-O3", "-fPIC", "-shared", "-static-libstdc++",
        "-Wl,--no-undefined", "-Wl,-z,max-page-size=16384", "-Wl,--exclude-libs,ALL",
        "-I", crate / "include", CPP / "tinyasr_jni.cpp",
        target / triple / "release/libtinyasr.a", "-ldl", "-llog", "-lm", "-o", library,
    ], check=True)


def verified(path, resource):
    if not path.is_file() or path.stat().st_size != resource["sizeBytes"]:
        return False
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest() == resource["sha256"]


def bundle_models(output):
    cache = os.environ.get("UNOONE_TINYASR_MODELS")
    models = json.loads(MANIFEST.read_text(encoding="utf-8"))["models"]
    for model in models:
        if model["type"] != "asr":
            continue
        revision = model["version"].removeprefix("tinyasr-")
        for resource in model["files"]:
            name = resource["name"]
            dest = output / "assets" / resource["asset"]
            if verified(dest, resource):
                continue
            dest.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(dir=dest.parent) as tmp:
                staged = Path(tmp) / name
                if cache:
                    shutil.copyfile(Path(cache) / name, staged)
                else:
                    url = f"{UPSTREAM}{revision}/models/{name}.gz"
                    with urlopen(url, timeout=120) as response, gzip.GzipFile(fileobj=response) as data:
                        staged.write_bytes(data.read(resource["sizeBytes"] + 1))
                if not verified(staged, resource):
                    raise ValueError(f"TinyASR model verification failed for {name}")
                staged.replace(dest)


if __name__ == "__main__":
    ndk, generated, target = map(Path, sys.argv[1:])
    build_library(ndk, generated, target)
    bundle_models(generated)
