"""Package an unsigned Xcode device build and its WidgetKit extension. Run on macOS."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

from apple_bundle import check_widget_bundle


def check_executable(binary):
    if not binary.is_file() or not binary.stat().st_mode & 0o111:
        raise ValueError(f"Missing executable: {binary.name}")
    archs = subprocess.check_output(["xcrun", "lipo", "-archs", str(binary)], text=True, timeout=30)
    if archs.split() != ["arm64"]:
        raise ValueError(f"Expected arm64: {binary.name}")
    # An Apple Silicon simulator executable can also be arm64.
    build = subprocess.check_output(["xcrun", "vtool", "-show-build", str(binary)], text=True, timeout=30)
    platforms = re.findall(r"^\s*platform\s+(\S+)", build, re.M | re.I)
    if [platform.upper() for platform in platforms] != ["IOS"]:
        raise ValueError(f"Expected iOS device platform: {binary.name}")


def check_device_bundle(app):
    if app.name != "OpenMetronome.app" or app.is_symlink() or not app.is_dir():
        raise ValueError("Expected the OpenMetronome device application")
    files = []
    for path in sorted(app.rglob("*")):
        if path.is_symlink() or path.name in {"_CodeSignature", "embedded.mobileprovision"}:
            raise ValueError("Expected an unsigned bundle without links or provisioning profiles")
        if path.is_dir():
            continue
        if not path.is_file():
            raise ValueError("Unexpected bundle item")
        files.append(path)
    extension = app / "PlugIns" / "JournalWidgets.appex"
    if list((app / "PlugIns").iterdir()) != [extension]:
        raise ValueError("Expected only the JournalWidgets extension")
    host, widget = check_widget_bundle(app)
    if host["CFBundleIdentifier"] != "org.openmetronome.preview" or host["CFBundleExecutable"] != "OpenMetronome":
        raise ValueError("Unexpected application identifier or executable")
    for folder, info in ((app, host), (extension, widget)):
        if info.get("CFBundleSupportedPlatforms") != ["iPhoneOS"] or info.get("DTPlatformName") != "iphoneos":
            raise ValueError(f"Expected an iPhoneOS build of {folder.name}")
        if set(info.get("UIDeviceFamily", ())) != {1, 2}:
            raise ValueError(f"Expected iPhone and iPad support in {folder.name}")
        check_executable(folder / info["CFBundleExecutable"])
    version = host["CFBundleShortVersionString"]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Unexpected marketing version")
    return version, files


def package(app, output):
    version, files = check_device_bundle(app)
    name = f"OpenMetronome-{version}-ios-experimental-unsigned.ipa"
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise FileExistsError(output)
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        staging = Path(temp) / "ipa"
        staging.mkdir()
        archive = staging / name
        entries = {"Payload/" + file.relative_to(app.parent).as_posix(): file for file in files}
        with zipfile.ZipFile(archive, "x", compression=zipfile.ZIP_DEFLATED) as ipa:
            for entry, source in entries.items():
                ipa.write(source, entry)
        with zipfile.ZipFile(archive) as ipa:
            if ipa.namelist() != list(entries) or ipa.testzip() is not None:
                raise ValueError("IPA contents or CRC mismatch")
            for binary in ("OpenMetronome", "PlugIns/JournalWidgets.appex/JournalWidgets"):
                item = ipa.getinfo("Payload/OpenMetronome.app/" + binary)
                if not (item.external_attr >> 16) & 0o111:
                    raise ValueError("Lost executable permissions in IPA")
        digest = hashlib.sha256()
        with archive.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
        (staging / "SHA256SUMS").write_text(f"{digest.hexdigest()}  {name}\n", encoding="ascii")
        staging.rename(output)
    return output / name


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("app", type=Path)
    parser.add_argument("output", type=Path, help="New directory for the IPA and SHA256SUMS")
    args = parser.parse_args()
    print(package(args.app, args.output))
