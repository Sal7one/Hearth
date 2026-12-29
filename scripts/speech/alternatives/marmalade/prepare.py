"""Lock Marmalade's Android source and reuse only its SHA-verified ARM64 runtime."""
import json
import runpy
import subprocess
from xml.etree import ElementTree as ET
import zipfile

from fetch import HERE, WORK, fetch

REV = "a180aafe8a114ff1e2cd19ffee6657467457cd36"
UI = "99ca50231fa11fa5e3da2206b528a2745ab5be57"
REPO = "https://github.com/maxwhipw/marmalade-stt-android"
APK = "marmalade-stt-1.3.1-arm64-v8a.apk"
NATIVE = ["libmarmalade-cpu.so", "libsherpa-onnx-jni.so"]
EXPECTED = {
    "url": f"{REPO}/releases/download/v1.3.1/{APK}",
    "bytes": 32121911,
    "sha256": "6becd2713a5cda1a27ee88283db3bd31ae03e1c87b7360a089ebaab25807dca2",
}


def git(folder, *args):
    return subprocess.check_output(["git", "-C", str(folder), *args], encoding="utf8").strip()


def restrict_manifest(source):
    """Keep only the DUMP-protected benchmark, its wake lock and service permissions."""
    namespace = "http://schemas.android.com/apk/res/android"
    tools = "http://schemas.android.com/tools"
    ET.register_namespace("android", namespace)
    ET.register_namespace("tools", tools)
    name = f"{{{namespace}}}name"
    removed = set()
    for flavor in ("main", "debug"):
        relative = f"app/src/{flavor}/AndroidManifest.xml"
        root = ET.fromstring(git(source, "show", "HEAD:" + relative))
        for item in list(root):
            if item.tag == "application":
                for component in list(item):
                    identifier = component.get(name)
                    if identifier == "app.marmalade.stt.debug.SpeedBenchmarkService":
                        if component.get(f"{{{namespace}}}permission") != "android.permission.DUMP":
                            raise RuntimeError("Unexpected benchmark service permission")
                        continue
                    removed.add((component.tag, identifier))
                    item.remove(component)
                if flavor == "debug":
                    for value in ("androidx.compose.ui.tooling.PreviewActivity", "androidx.activity.ComponentActivity"):
                        ET.SubElement(item, "activity", {name: value, f"{{{tools}}}node": "remove"})
            elif item.tag == "uses-permission" and item.get(name) in {
                    "android.permission.WAKE_LOCK", "android.permission.FOREGROUND_SERVICE",
                    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE"}:
                continue
            else:
                removed.add((item.tag, item.get(name)))
                root.remove(item)
        ET.ElementTree(root).write(source / relative, encoding="utf-8", xml_declaration=True)
    # Keep upstream's merged-manifest verification strict with the smaller list.
    rules = "app/manifest-allowlist.txt"
    lines = git(source, "show", "HEAD:" + rules).splitlines()
    kept = [line for line in lines if tuple(line.partition("#")[0].split()[:2]) not in removed]
    (source / rules).write_text("\n".join(kept) + "\n", encoding="utf8")


def prepare():
    source = WORK / "src"
    WORK.mkdir(parents=True, exist_ok=True)
    if not source.exists():
        git(WORK, "clone", "--depth", "1", "--branch", "v1.3.1", REPO + ".git", "src")
    if git(source, "rev-parse", "HEAD") != REV:
        raise RuntimeError(f"Wrong Marmalade source. Expected {REV}")
    ui = source / "third_party/marmalade-ui-android"
    if not (ui / ".git").exists():
        git(source, "submodule", "update", "--depth", "1", "--init", "third_party/marmalade-ui-android")
    if git(ui, "rev-parse", "HEAD") != UI:
        raise RuntimeError("Wrong UI source")
    fetch(WORK / APK, EXPECTED)
    # Drop only the native build stanzas. Keep the app, benchmark service,
    # models and Gradle dependency verification as published.
    build = source / "app/build.gradle.kts"
    original = git(source, "show", "HEAD:app/build.gradle.kts") + "\n"
    first = original.index("        // sherpa-onnx built from")
    last = original.index("    // Two distribution flavors", first)
    patched = original[:first] + '    }\n    ndkVersion = "27.0.12077973"\n\n' + original[last:]
    if build.read_text(encoding="utf-8").strip() not in (patched.strip(), original.strip()):
        raise RuntimeError("Unexpected local changes in Marmalade build script")
    build.write_text(patched, encoding="utf-8", newline="\n")
    out = source / "app/src/debug/jniLibs/arm64-v8a"
    out.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(WORK / APK) as archive:
        for name in NATIVE:
            (out / name).write_bytes(archive.read(f"lib/arm64-v8a/{name}"))
    restrict_manifest(source)
    # Reuse Hearth's fixed gain adjustment without requiring a Hex checkout.
    fixtures = runpy.run_path(str(HERE.parents[1] / "hex-compare/fixtures.py"))
    assets = fixtures["ASSETS"]
    suite = json.loads((assets / "benchmark-suite.json").read_bytes())
    english = [(row["id"], assets / row["audio"], row["reference"], row["sha256"], row["pcmSha256"])
               for row in suite["cases"] if row.get("audio") and row["source"] == "en"]
    fixtures["prepare"](WORK / "corpus", english, normalize=True)
    print(f"Ready for Gradle in {source}")


if __name__ == "__main__":
    prepare()
