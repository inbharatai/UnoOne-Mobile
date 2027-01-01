#!/usr/bin/env python3
"""Offline, read-only acceptance checks for an UnoOne S1 candidate. No device required."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile


def require(ok, message):
    if not ok:
        raise ValueError(message)


def check_native(name, data):
    require(name.startswith("lib/arm64-v8a/"), f"Unexpected architecture in {name}")
    require(data[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<H", data, 18)[0] == 183,
            f"Expected little-endian arm64 ELF in {name}")
    start = struct.unpack_from("<Q", data, 32)[0]
    size, count = struct.unpack_from("<HH", data, 54)
    require(size >= 56 and start + count * size <= len(data), f"Bad native header in {name}")
    loads = []
    for i in range(count):
        kind, _, offset, address, _, _, _, alignment = struct.unpack_from(
            "<IIQQQQQQ", data, start + i * size)
        if kind == 1:
            loads.append(alignment >= 16384 and (address - offset) % 16384 == 0)
    require(loads and all(loads), f"Missing 16 KiB load alignment in {name}")


# Release smoke check. These names and English entry points must survive R8.
# Finding them cannot establish account access, permissions or delivery.
PUBLIC_FEATURES = {
    "SmartDeploy": ("Lcom/unoone/agent/model/ModelDownloadWorker;", "Automatic model setup",
                    "Automatic setup unavailable", "Optional device control is off"),
    "voice": ("Lcom/unoone/agent/voice/VoiceService;", "Set up offline voice",
              "Review microphone permission", "TinyASR", "If you meant the day",
              "Auto-speak new typed replies", "Review voice before sending", "Check what I heard",
              "manual_offline_locale", "speak_replies_auto"),
    "mail": ("imap.gmail.com", "Connect and test"),
    "self-chat": ("Lcom/unoone/agent/life/SelfDigestWorker;", "Auto-send my updates to myself",
                  "Test my WhatsApp setup", "UnoOne beta self-test"),
    "due reminders": ("Lcom/unoone/agent/life/DueReminderWorker;", "Send each due reminder to my WhatsApp"),
}


def check_code(chunks, public):
    missing = {text.encode("ascii"): feature for feature, terms in PUBLIC_FEATURES.items()
               for text in terms} if public else {}
    for data in chunks:
        require(b"DebugCommandReceiver" not in data, "Debug commands in release APK")
        missing = {token: group for token, group in missing.items() if token not in data}
    require(not missing, "Missing public controls or components: " + ", ".join(sorted(set(missing.values()))))


def check_apk(apk, variant, certificate, kit):
    def run(tool, *args):
        return subprocess.check_output([kit / tool, *args], text=True, encoding="utf8")

    require(apk.is_file(), "Expected an APK file")
    expected = certificate.lower().replace(":", "")
    require(re.fullmatch("[a-f0-9]{64}", expected), "Expected a trusted SHA-256 certificate digest")
    sign = run("apksigner", "verify", "--verbose", "--print-certs", apk)
    fingerprints = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$",
                              sign, re.MULTILINE)
    require([s.lower() for s in fingerprints] == [expected], "Unexpected signer")
    require("cn=android debug" not in sign.lower(), "Development signer")
    run("zipalign", "-c", "-P", "16", "4", apk)
    badging = run("aapt", "dump", "badging", apk)
    public = variant == "public-beta"
    with_service = public or variant == "accessibility"
    package = "com.unoone.agent.beta" if public else "com.unoone.agent"
    code = 23 if public else 13
    version = "0.13.0-beta.3" if public else "0.12.0-beta" + ("-accessibility" if with_service else "")
    require(f"package: name='{package}' versionCode='{code}' versionName='{version}'" in badging,
            "Wrong app, build number or variant")
    for entry in ("sdkVersion:'28'", "targetSdkVersion:'35'", "native-code: 'arm64-v8a'"):
        require(entry in badging.splitlines(), f"Missing {entry}")
    require("application-debuggable" not in badging, "Debuggable artifact")
    manifest = run("aapt", "dump", "xmltree", apk, "AndroidManifest.xml")
    require("DebugCommandReceiver" not in manifest, "Debug receiver in manifest")
    for marker in ("UnoOneAccessibilityService", "android.permission.BIND_ACCESSIBILITY_SERVICE",
                   "com.unoone.agent.ACCESSIBILITY_RELEASE"):
        require((marker in manifest) == with_service, f"Unexpected variant setting for {marker}")
    if with_service:
        services = re.findall(r"^      E: service\b.*?(?=^      E: |^    E: |\Z)", manifest, re.M | re.S)
        selected = [s for s in services if "UnoOneAccessibilityService" in s]
        require(len(selected) == 1, "Expected exactly one accessibility service")
        service = selected[0]
        require('="android.permission.BIND_ACCESSIBILITY_SERVICE"' in service
                and '="com.unoone.agent.ACCESSIBILITY_RELEASE"' in service
                and re.search(r"android:exported\([^)]+\)=\(type 0x12\)0x0\s", service)
                and re.search(r"android:value\([^)]+\)=\(type 0x12\)0xffffffff\s", service),
                "Incorrect optional Accessibility service boundary")
    queries = re.search(r"^    E: queries\b.*?(?=^    E: |\Z)", manifest, re.M | re.S)
    for service in ("android.intent.action.TTS_SERVICE", "android.speech.RecognitionService"):
        require(queries and f'="{service}"' in queries.group(), f"Missing query for {service}")

    with zipfile.ZipFile(apk) as z:
        files = z.namelist()
        require(len(set(files)) == len(files) and z.testzip() is None, "Bad ZIP or duplicate entries")
        dex = [n for n in files if re.fullmatch(r"classes[0-9]*\.dex", n)]
        require(dex, "Missing DEX contents")
        check_code((z.read(n) for n in dex), public)
        libs = [n for n in files if n.startswith("lib/") and n.endswith(".so")]
        for name in libs:
            check_native(name, z.read(name))
        vault = hashlib.sha256(z.read("lib/arm64-v8a/libunoone_android_vault_jni.so")).hexdigest()
        if public:
            require("application-label:'UnoOne Mobile'" in badging, "Unexpected public app name")
            require("lib/arm64-v8a/libunoone_tinyasr.so" in libs, "Missing TinyASR JNI")
            bundled = {
                "assets/tinyasr/en-ru-uk.tzf": "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69",
                "assets/tinyasr/hi-mr-ur.tzf": "8b936c34c4aa1857425c016e5e304db87419129d3509835fd539ade5ddd4a133",
                "assets/tinyasr/silero_vad.onnx": "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
            }
            require(not any(n.lower().endswith(("potion2.q8", "espeak-ng-data.zip", ".litertlm",
                                                ".onnx", ".tzf", ".keystore", "signing.properties"))
                            for n in files if n not in bundled), "Private resources or model in public APK")
            models = json.loads(z.read("assets/models_manifest.json"))["models"]
            asr = {m["id"]: m for m in models if m["type"] == "asr"}
            require(set(asr) == {"tinyasr-en", "tinyasr-hi"}, "Unexpected offline recognizers")
            for lang, group in (("en", "en-ru-uk"), ("hi", "hi-mr-ur")):
                resources = asr["tinyasr-" + lang]["files"]
                require({r["name"] for r in resources} == {group + ".tzf", "silero_vad.onnx"},
                        "Incorrect TinyASR language pair")
                for resource in resources:
                    name = "assets/" + resource["asset"]
                    require(name == "assets/tinyasr/" + resource["name"] and not resource["url"]
                            and resource["sha256"] == bundled[name]
                            and z.getinfo(name).file_size == resource["sizeBytes"]
                            and hashlib.sha256(z.read(name)).hexdigest() == bundled[name],
                            "Invalid TinyASR resource " + name)
            for model in models:
                for resource in model["files"]:
                    asset = resource.get("asset")
                    if asset:
                        require("assets/" + asset in files, "Missing local model asset: " + asset)
            voice = next(m for m in models if m["id"] == "sherpa-tts-en")
            dictionary = next(f for f in voice["files"] if f["name"] == "espeak-ng-data.zip")
            require(dictionary["url"] == "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/espeak-ng-data.zip"
                    and dictionary["sha256"] == "bc4525eafe31b4e3f5e43aea495f3169e97dd2544f1bbfe95514ce8a61baee39"
                    and dictionary["sizeBytes"] == 9037020 and dictionary["expansionLimitBytes"] == 17991651,
                    "Unexpected English pronunciation dictionary")
            gemma = [m for m in models if m["id"] == "gemma-4-e2b"]
            require(len(gemma) == 1 and len(gemma[0]["files"]) == 1, "Missing E2B manifest")
            item = gemma[0]["files"][0]
            require(item["sha256"] == "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
                    and item["sizeBytes"] == 2588147712
                    and item["url"] == "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/"
                    "b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm",
                    "Unexpected E2B download")
        else:
            require(hashlib.sha256(z.read("unoone/potion2.q8")).hexdigest() ==
                    "a6efe0c636ef3d7f64fe2aaae39e216c05a37547be2c561659efe5bcb6d0978d",
                    "Unexpected recall resource")
        require(not any(n.lower().endswith((".jks", ".p12", ".keystore", ".gguf", ".safetensors"))
                        for n in files), "Unexpected asset in package")
    digest = hashlib.sha256()
    with apk.open("rb") as f:
        for chunk in iter(lambda: f.read(1048576), b""):
            digest.update(chunk)
    return dict(file=apk.name, version=version, version_code=code, package=package, sha256=digest.hexdigest(),
                signer_sha256=expected, dex_files=len(dex), arm64_libraries=len(libs),
                vault_sha256=vault, accessibility=with_service, bytes=apk.stat().st_size)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--variant", choices=("restricted", "accessibility", "public-beta"), required=True)
    parser.add_argument("--certificate", required=True, help="Trusted release certificate SHA-256")
    parser.add_argument("--tools", type=Path, default=Path(os.getenv("ANDROID_HOME", "")) /
                        "build-tools" / "35.0.0")
    args = parser.parse_args()
    try:
        result = check_apk(args.apk, args.variant, args.certificate, args.tools)
    except (KeyError, OSError, ValueError, struct.error, zipfile.BadZipFile,
            subprocess.CalledProcessError) as exc:
        print(f"Candidate rejected. {exc}", file=sys.stderr)
        return 1
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
