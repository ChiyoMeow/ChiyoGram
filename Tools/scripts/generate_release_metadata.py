#!/usr/bin/env python3
"""Verify built ChiyoGram APKs and generate SHA256SUMS.txt and update-metadata.json.

This script uses only the Python standard library plus Android SDK build-tools
(`aapt2` and `apksigner`) to verify every APK before publishing to GitHub Releases:
  1. Validates package name matches `--expected-package`
  2. Verifies all APKs share identical versionCode and versionName
  3. Verifies APK signatures via `apksigner verify --print-certs` and ensures all
     APKs are signed with the exact same signing certificate SHA-256
  4. Emits deterministic `SHA256SUMS.txt` and Phase 2-compatible `update-metadata.json`
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Dict, List, Optional, Tuple

KNOWN_ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")
SAFE_GITHUB_ASSET_NAME_RE = re.compile(r"^[A-Za-z0-9._-]+$")

PACKAGE_BADGING_RE = re.compile(
    r"package:\s+name='([^']+)'\s+versionCode='(\d+)'\s+versionName='([^']*)'"
)
CERT_SHA256_RE = re.compile(
    r"^(?!\s*Source Stamp\b)[^\r\n]*\bSigner\b[^\r\n]*\bcertificate SHA-256 digest:\s*([0-9a-fA-F:]{64,95})",
    re.IGNORECASE | re.MULTILINE,
)


def is_safe_github_asset_name(filename: str) -> bool:
    return bool(filename) and bool(SAFE_GITHUB_ASSET_NAME_RE.match(filename))


def parse_abi_from_filename(filename: str, allow_debug: bool = False) -> Optional[str]:
    lower = filename.lower()
    if not lower.endswith(".apk"):
        return None
    if not allow_debug and lower.endswith("-debug.apk"):
        return None
    stem = lower[:-4]
    if allow_debug and stem.endswith("-debug"):
        stem = stem[: -len("-debug")]
    for abi in KNOWN_ABIS:
        if stem.endswith(f"-{abi}") or stem.endswith(f"_{abi}"):
            return abi
    return None


def compute_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest().lower()


def find_build_tool(tool_name: str, explicit_path: Optional[str]) -> str:
    if explicit_path:
        if Path(explicit_path).is_file():
            return explicit_path
        raise FileNotFoundError(f"Configured {tool_name} not found: {explicit_path}")

    for env_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root = os.environ.get(env_var)
        if not sdk_root:
            continue
        build_tools_dir = Path(sdk_root) / "build-tools"
        if not build_tools_dir.is_dir():
            continue
        versions = sorted(build_tools_dir.iterdir(), reverse=True)
        for ver_dir in versions:
            if not ver_dir.is_dir():
                continue
            for candidate_name in (tool_name, f"{tool_name}.exe", f"{tool_name}.bat"):
                candidate = ver_dir / candidate_name
                if candidate.is_file():
                    return str(candidate)

    found = shutil.which(tool_name)
    if found:
        return found
    raise FileNotFoundError(f"Unable to locate Android SDK build-tool: {tool_name}")


def parse_aapt2_badging(output: str) -> Tuple[str, int, str]:
    match = PACKAGE_BADGING_RE.search(output)
    if not match:
        raise ValueError("Unable to parse package/versionCode/versionName from aapt2 output")
    return match.group(1), int(match.group(2)), match.group(3)


def inspect_apk_manifest(aapt2: str, apk_path: Path) -> Tuple[str, int, str]:
    proc = subprocess.run(
        [aapt2, "dump", "badging", str(apk_path)],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"aapt2 dump badging failed for {apk_path.name}: {proc.stderr.strip()}")
    return parse_aapt2_badging(proc.stdout)


def parse_apksigner_certs(output: str) -> Tuple[str, ...]:
    certs = set()
    for m in CERT_SHA256_RE.finditer(output):
        normalized = m.group(1).replace(":", "").lower()
        if len(normalized) == 64 and all(c in "0123456789abcdef" for c in normalized):
            certs.add(normalized)
    if not certs:
        snippet = output.strip().replace("\r", "")
        if len(snippet) > 600:
            snippet = snippet[:600] + "..."
        raise ValueError(f"No signer certificate SHA-256 found in apksigner output: {snippet!r}")
    return tuple(sorted(certs))


def normalize_cert_sha256(raw: str) -> str:
    normalized = raw.strip().replace(":", "").lower()
    if len(normalized) != 64 or not all(c in "0123456789abcdef" for c in normalized):
        raise ValueError(f"Invalid certificate SHA-256 fingerprint: {raw!r}")
    return normalized


def verify_expected_certs(certs: Tuple[str, ...], expected_cert_sha256: Optional[str]) -> None:
    if not expected_cert_sha256:
        return
    expected = normalize_cert_sha256(expected_cert_sha256)
    if certs != (expected,):
        raise RuntimeError(
            f"Signing certificate SHA-256 mismatch: expected ({expected},), got {certs}"
        )


def verify_apk_signature(apksigner: str, apk_path: Path) -> Tuple[str, ...]:
    cmd = [apksigner, "verify", "--verbose", "--print-certs", str(apk_path)]
    if os.name == "nt" and apksigner.lower().endswith(".bat"):
        cmd = ["cmd", "/c", *cmd]
    proc = subprocess.run(
        cmd,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(
            f"apksigner verify failed for {apk_path.name} ({apksigner}): {proc.stderr.strip() or proc.stdout.strip()}"
        )
    combined = f"{proc.stdout}\n{proc.stderr}"
    try:
        return parse_apksigner_certs(combined)
    except ValueError as exc:
        raise RuntimeError(
            f"{exc} (tool={apksigner}, apk={apk_path.name}, stderr={proc.stderr.strip()[:300]!r})"
        ) from exc


def build_metadata_document(
    package_name: str,
    version_name: str,
    version_code: int,
    prerelease: bool,
    apks_by_abi: Dict[str, Dict[str, object]],
) -> Dict[str, object]:
    ordered_apks: Dict[str, Dict[str, object]] = {}
    for abi in KNOWN_ABIS:
        if abi in apks_by_abi:
            ordered_apks[abi] = apks_by_abi[abi]
    return {
        "schema_version": 1,
        "package_name": package_name,
        "version_name": version_name,
        "version_code": version_code,
        "prerelease": prerelease,
        "apks": ordered_apks,
    }


def run_self_test() -> int:
    assert parse_abi_from_filename("ChiyoGram-v13.4.6-Bavarois-1264-arm64-v8a.apk") == "arm64-v8a"
    assert parse_abi_from_filename("ChiyoGram-v13.4.6-Bavarois-1264-armeabi-v7a.apk") == "armeabi-v7a"
    assert parse_abi_from_filename("ChiyoGram-v13.4.6-Bavarois-1264-x86.apk") == "x86"
    assert parse_abi_from_filename("ChiyoGram-v13.4.6-Bavarois-1264-x86_64.apk") == "x86_64"
    assert parse_abi_from_filename("ChiyoGram-v13.4.6-Bavarois-1264-universal.apk") == "universal"
    assert parse_abi_from_filename("ChiyoGram-v13.4.6-Bavarois-1264-arm64-v8a-debug.apk") is None
    assert parse_abi_from_filename("ChiyoGram-v13.4.6-Bavarois-1264-arm64-v8a-debug.apk", allow_debug=True) == "arm64-v8a"
    assert is_safe_github_asset_name("ChiyoGram-v13.4.6-Bavarois-1264-arm64-v8a.apk") is True
    assert is_safe_github_asset_name("ChiyoGram-v13.4.6-Bavarois(1264)-arm64-v8a.apk") is False
    assert is_safe_github_asset_name("ChiyoGram v13.4.6.apk") is False

    pkg, code, name = parse_aapt2_badging(
        "package: name='io.github.chiyomeow.ChiyoGram' versionCode='1264' versionName='13.4.6-Bavarois' compileSdkVersion='37'"
    )
    assert pkg == "io.github.chiyomeow.ChiyoGram" and code == 1264 and name == "13.4.6-Bavarois"

    sample_cert = "a" * 64
    sample_cert2 = "b" * 64
    certs = parse_apksigner_certs(
        f"Signer #1 certificate SHA-256 digest: {sample_cert.upper()}\n"
        f"Signer #1 public key SHA-256 digest: {'c' * 64}\n"
        f"Source Stamp Signer certificate SHA-256 digest: {'d' * 64}\n"
    )
    assert certs == (sample_cert,)
    certs_v31 = parse_apksigner_certs(
        f"Signer (minSdkVersion=28, maxSdkVersion=2147483647) certificate SHA-256 digest: {sample_cert2}\n"
    )
    assert certs_v31 == (sample_cert2,)

    doc = build_metadata_document(
        "io.github.chiyomeow.ChiyoGram",
        "12.10.0",
        1262,
        False,
        {"arm64-v8a": {"name": "ChiyoGram-v12.10.0(1262)-arm64-v8a.apk", "sha256": sample_cert, "size": 1234}},
    )
    assert doc["schema_version"] == 1
    assert doc["version_code"] == 1262
    assert "arm64-v8a" in doc["apks"]

    verify_expected_certs((sample_cert,), sample_cert.upper())
    verify_expected_certs(
        (sample_cert,),
        ":".join(sample_cert[i : i + 2].upper() for i in range(0, 64, 2)),
    )
    try:
        verify_expected_certs((sample_cert,), sample_cert2)
    except RuntimeError:
        pass
    else:
        raise AssertionError("Expected RuntimeError on mismatched certificate SHA-256")
    print("SELF_TEST_PASSED")
    return 0


def parse_bool(value: str) -> bool:
    lowered = value.strip().lower()
    if lowered in ("1", "true", "yes", "y"):
        return True
    if lowered in ("0", "false", "no", "n"):
        return False
    raise argparse.ArgumentTypeError(f"Invalid boolean value: {value}")


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify release APKs and generate release metadata.")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit self-tests and exit.")
    parser.add_argument("--apk-dir", type=Path, help="Directory containing built APK files.")
    parser.add_argument("--output-dir", type=Path, help="Output directory for metadata and staged APKs.")
    parser.add_argument("--expected-package", default="io.github.chiyomeow.ChiyoGram")
    parser.add_argument(
        "--expected-cert-sha256",
        default=None,
        help="Optional pinned signing certificate SHA-256 hex (colon-separated or plain lowercase/uppercase).",
    )
    parser.add_argument("--prerelease", type=parse_bool, default=False)
    parser.add_argument("--required-abis", default="arm64-v8a,armeabi-v7a,x86,x86_64")
    parser.add_argument("--copy-apks", action="store_true", help="Copy verified APKs into output-dir.")
    parser.add_argument("--allow-debug", action="store_true", help="Allow -debug.apk inputs (testing only).")
    parser.add_argument("--aapt2", default=None)
    parser.add_argument("--apksigner", default=None)
    parser.add_argument("--summary-file", type=Path, default=None, help="Optional Markdown summary output path.")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if not args.apk_dir or not args.output_dir:
        parser.error("--apk-dir and --output-dir are required unless --self-test is set.")

    apk_dir = args.apk_dir.resolve()
    output_dir = args.output_dir.resolve()
    if not apk_dir.is_dir():
        raise FileNotFoundError(f"APK directory does not exist: {apk_dir}")

    aapt2 = find_build_tool("aapt2", args.aapt2)
    apksigner = find_build_tool("apksigner", args.apksigner)

    required_abis = [a.strip() for a in args.required_abis.split(",") if a.strip()]
    apk_paths = sorted(apk_dir.rglob("*.apk"))
    if not apk_paths:
        raise RuntimeError(f"No APK files found under {apk_dir}")

    apks_by_abi: Dict[str, Dict[str, object]] = {}
    sha256_entries: List[Tuple[str, str]] = []
    staged_paths: List[Path] = []

    expected_version_code: Optional[int] = None
    expected_version_name: Optional[str] = None
    expected_certs: Optional[Tuple[str, ...]] = None

    for apk_path in apk_paths:
        abi = parse_abi_from_filename(apk_path.name, allow_debug=args.allow_debug)
        if abi is None:
            continue
        if not is_safe_github_asset_name(apk_path.name):
            raise RuntimeError(
                f"Unsafe APK filename for GitHub Releases (only [A-Za-z0-9._-] allowed so GitHub will not rewrite it): {apk_path.name}"
            )
        if abi in apks_by_abi:
            raise RuntimeError(f"Duplicate APK found for ABI {abi}: {apk_path.name}")

        pkg, version_code, version_name = inspect_apk_manifest(aapt2, apk_path)
        if pkg != args.expected_package:
            raise RuntimeError(
                f"Package mismatch in {apk_path.name}: expected '{args.expected_package}', got '{pkg}'"
            )
        if version_code <= 0:
            raise RuntimeError(f"Invalid versionCode in {apk_path.name}: {version_code}")

        if expected_version_code is None:
            expected_version_code = version_code
            expected_version_name = version_name
        else:
            if version_code != expected_version_code or version_name != expected_version_name:
                raise RuntimeError(
                    f"Version mismatch in {apk_path.name}: got {version_name} ({version_code}), "
                    f"expected {expected_version_name} ({expected_version_code})"
                )

        certs = verify_apk_signature(apksigner, apk_path)
        verify_expected_certs(certs, args.expected_cert_sha256)
        if expected_certs is None:
            expected_certs = certs
        elif certs != expected_certs:
            raise RuntimeError(f"Signing certificate mismatch across APKs ({apk_path.name})")

        digest = compute_sha256(apk_path)
        size = apk_path.stat().st_size
        apks_by_abi[abi] = {
            "name": apk_path.name,
            "sha256": digest,
            "size": size,
        }
        sha256_entries.append((apk_path.name, digest))
        staged_paths.append(apk_path)

    missing_abis = [abi for abi in required_abis if abi not in apks_by_abi]
    if missing_abis:
        raise RuntimeError(f"Missing required ABI APK(s): {', '.join(missing_abis)}")

    assert expected_version_code is not None and expected_version_name is not None and expected_certs is not None

    output_dir.mkdir(parents=True, exist_ok=True)
    if args.copy_apks:
        for apk_path in staged_paths:
            dest = output_dir / apk_path.name
            if apk_path.resolve() != dest.resolve():
                shutil.copy2(apk_path, dest)

    metadata_doc = build_metadata_document(
        package_name=args.expected_package,
        version_name=expected_version_name,
        version_code=expected_version_code,
        prerelease=args.prerelease,
        apks_by_abi=apks_by_abi,
    )
    metadata_path = output_dir / "update-metadata.json"
    metadata_path.write_text(json.dumps(metadata_doc, indent=2) + "\n", encoding="utf-8")

    sha256_entries.sort(key=lambda item: item[0])
    sums_lines = [f"{digest}  {name}" for name, digest in sha256_entries]
    sums_path = output_dir / "SHA256SUMS.txt"
    sums_path.write_text("\n".join(sums_lines) + "\n", encoding="utf-8")

    summary_lines = [
        "### Verified Release Artifacts",
        "",
        f"- **Package**: `{args.expected_package}`",
        f"- **Version**: `{expected_version_name}` (`versionCode={expected_version_code}`)",
        f"- **Pre-release**: `{args.prerelease}`",
        f"- **Signing Cert SHA-256**: `{', '.join(expected_certs)}`",
        "",
        "| ABI | File | Size (bytes) | SHA-256 |",
        "| --- | --- | ---: | --- |",
    ]
    for abi in KNOWN_ABIS:
        if abi in apks_by_abi:
            entry = apks_by_abi[abi]
            summary_lines.append(
                f"| `{abi}` | `{entry['name']}` | {entry['size']} | `{entry['sha256']}` |"
            )

    summary_text = "\n".join(summary_lines) + "\n"
    print(summary_text)

    if args.summary_file:
        with args.summary_file.open("a", encoding="utf-8") as sf:
            sf.write(summary_text)

    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
