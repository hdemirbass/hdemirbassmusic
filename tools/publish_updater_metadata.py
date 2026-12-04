#!/usr/bin/env python3
"""Build deterministic updater metadata for APKs attached to one GitHub release."""
import argparse
import hashlib
import json
import re
from pathlib import Path

# Mirrors the ndk.abiFilters of each abi flavor in app/build.gradle.kts.
ABI_FILTERS = {
    "universal": ["arm64-v8a", "x86_64"],
    "arm64": ["arm64-v8a"],
    "arm32": ["armeabi-v7a"],
    "x86_64": ["x86_64"],
}


def gradle_version_code(version, nightly_run=0):
    """Mirror of defaultConfig.versionCode in app/build.gradle.kts (and UpdatePolicy.releaseVersionCode):
    (major * 10_000 + minor * 100 + patch) * 10_000 + (9_999 for stable builds, else the nightly run)."""
    major, minor, patch = (int(part) for part in version.split("."))
    return (major * 10_000 + minor * 100 + patch) * 10_000 + (nightly_run if nightly_run else 9_999)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True)
    parser.add_argument("--version-code", required=True, type=int)
    parser.add_argument("--output", default="updater.json")
    parser.add_argument("--image")
    parser.add_argument("--release-notes")
    parser.add_argument("--nightly-run", type=int, default=0)
    parser.add_argument("--display-version")
    # Must equal the release applicationId (BuildConfig.APPLICATION_ID); the app rejects any other value.
    parser.add_argument("--package-name", default="com.hdemirbass.musicc")
    # Informational label (e.g. "shaly"); the app selects releases by the GitHub prerelease flag, not by this value.
    parser.add_argument("--channel")
    parser.add_argument("apks", nargs="+", metavar="APK[=ABI:VARIANT]",
                        help="hdemirbassmusic-<abi>-<variant>.apk, or any APK name followed by =<abi>:<variant>, "
                             "e.g. hdemirbassv2.0.7musicshalyfossrelease.apk=universal:foss. "
                             "The file name must equal the asset name uploaded to the GitHub release.")
    args = parser.parse_args()
    if args.version_code <= 0 or args.nightly_run < 0 or args.nightly_run > 9_998:
        parser.error("version code must be positive and nightly run number must be between 0 and 9998")
    if not re.fullmatch(r"\d+\.\d+\.\d+", args.version):
        parser.error(f"--version must be MAJOR.MINOR.PATCH from version.properties (use --display-version for labels): {args.version}")
    # The app rejects an APK whose versionCode differs from the metadata (ApkVerifier), so catch a
    # mismatch with the Gradle formula here instead of publishing an update nobody can install.
    expected_code = gradle_version_code(args.version, args.nightly_run)
    if args.version_code + args.nightly_run != expected_code:
        parser.error(f"version code {args.version_code} + nightly run {args.nightly_run} does not match "
                     f"app/build.gradle.kts for {args.version} (expected {expected_code})")
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+", args.package_name):
        parser.error(f"invalid package name: {args.package_name}")
    channel = args.channel or ("nightly" if args.nightly_run else "stable")
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,31}", channel):
        parser.error(f"invalid channel: {channel}")

    notes = Path(args.release_notes).read_text(encoding="utf-8") if args.release_notes and Path(args.release_notes).is_file() else ""
    changelog = []
    title = "What’s new"
    lines = []
    for line in notes.splitlines():
        value = line.strip()
        if value.startswith("#"):
            if lines:
                changelog.append({"title": title, "items": lines})
            title = value.lstrip("# ").strip() or "What’s new"
            lines = []
        elif re.match(r"(?:[-*+] |\d+[.)] )", value):
            lines.append(re.sub(r"^(?:[-*+] |\d+[.)] )", "", value))
        elif value and not value.startswith(("<!--", "![", "[")):
            lines.append(value)
    if lines:
        changelog.append({"title": title, "items": lines})
    if not changelog:
        changelog = [{"title": "What’s new", "items": ["Bug fixes and improvements"]}]

    assets = []
    for value in args.apks:
        explicit = re.fullmatch(r"(.+\.apk)=(universal|arm64|arm32|x86_64):(gms|foss)", value)
        path = Path(explicit.group(1) if explicit else value)
        name = path.name
        match = explicit or re.fullmatch(r"hdemirbassmusic-(universal|arm64|arm32|x86_64)-(gms|foss)\.apk", name)
        if not match or not path.is_file() or path.stat().st_size == 0:
            parser.error(f"unexpected or empty APK (use NAME.apk=<abi>:<variant> for non-standard names): {value}")
        abi, variant = match.groups()[-2:]
        digest = hashlib.sha256()
        with path.open("rb") as apk:
            for block in iter(lambda: apk.read(1024 * 1024), b""):
                digest.update(block)
        assets.append({"name": name, "size": path.stat().st_size, "sha256": digest.hexdigest(),
                       "versionCode": args.version_code + args.nightly_run,
                       "variant": variant, "abis": ABI_FILTERS[abi],
                       "minSdk": 26})
    if not assets:
        parser.error("at least one APK is required")

    summary_parts = []
    for line in notes.splitlines():
        value = line.strip()
        if not value:
            if summary_parts:
                break
            continue
        if value.startswith(("#", "- ", "* ", "+ ", "![", "[")):
            continue
        value = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", value)
        value = re.sub(r"[`*_~]", "", value)
        summary_parts.append(value)
    summary = " ".join(summary_parts)[:800]
    result = {"schemaVersion": 1, "packageName": args.package_name, "version": args.display_version or args.version,
              "channel": channel,
              "versionCode": args.version_code + args.nightly_run,
              "description": summary or f"hdemirbassmusic {args.version}", "changelog": changelog,
              "assets": sorted(assets, key=lambda item: (item["variant"], item["name"]))}
    if args.image:
        if not args.image.startswith("https://") or len(args.image) > 2048:
            parser.error("image must be an HTTPS URL")
        result["image"] = args.image
    Path(args.output).write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
