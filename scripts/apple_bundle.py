"""Structural checks shared by the simulator gate and the device-only IPA build."""
import plistlib


def check_widget_bundle(app):
    """Check the extension embedded by Xcode in the host product."""
    extension = app / "PlugIns" / "JournalWidgets.appex"
    with (app / "Info.plist").open("rb") as stream:
        host = plistlib.load(stream)
    with (extension / "Info.plist").open("rb") as stream:
        info = plistlib.load(stream)
    if not any("openmetronome" in item.get("CFBundleURLSchemes", [])
               for item in host.get("CFBundleURLTypes", [])):
        raise RuntimeError("The app cannot receive the activity widget URL")
    if info.get("NSExtension", {}).get("NSExtensionPointIdentifier") != "com.apple.widgetkit-extension":
        raise RuntimeError("Expected a WidgetKit extension")
    group = host.get("WidgetAppGroup", "")
    if not group.startswith("group.") or info.get("WidgetAppGroup") != group:
        raise RuntimeError("The app and widgets need the same application group identifier")
    if info["CFBundleIdentifier"] != host["CFBundleIdentifier"] + ".widgets":
        raise RuntimeError("Widget bundle identifier mismatch")
    for key in ("CFBundleVersion", "CFBundleShortVersionString"):
        if info[key] != host[key]:
            raise RuntimeError(f"Widget {key} mismatch")
    binary = extension / "JournalWidgets"
    if info["CFBundleExecutable"] != binary.name or not binary.is_file() or not binary.stat().st_size:
        raise RuntimeError("Missing embedded widget executable")
    return host, info
