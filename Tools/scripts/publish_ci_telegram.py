#!/usr/bin/env python3
"""Verify and upload ChiyoGram CI APK bundles to Telegram (@ChiyoGram_CI) via MTProto.

Why MTProto (Telethon + Bot Token) instead of HTTP Bot API?
  - Official HTTP Bot API (`api.telegram.org`) enforces a hard 50 MB upload cap.
  - ChiyoGram `arm64-v8a` Release APKs are ~50.6 MB (and `universal` APKs are larger).
  - Authenticating a Bot Token over MTProto supports up to 2 GB per file directly to
    Telegram without a self-hosted Bot API server or any personal user session.

Security properties:
  - Uses Telethon's `MemorySession()` so no `.session` file is written to runner disk.
  - Re-verifies every APK's containment inside `--bundle-dir`, exact byte size, and
    SHA-256 digest against `update-metadata.json` immediately before uploading.
  - Strict HTML escaping and UTF-16 <= 1024 code-unit enforcement for Telegram media captions.
  - Redacts `CI_BOT_TOKEN` and `TELEGRAM_APP_HASH` from all error/diagnostic output.
"""

from __future__ import annotations

import argparse
import asyncio
import hashlib
import html
import json
import mimetypes
import os
import re
import sys
import tempfile
from dataclasses import dataclass
from html.parser import HTMLParser
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple, Union

DEFAULT_CHANNEL = "@ChiyoGram_CI"
DEFAULT_EXPECTED_PACKAGE = "io.github.chiyomeow.ChiyoGram"
TELEGRAM_CAPTION_MAX_UTF16 = 1024

KNOWN_ABI_ORDER = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")
TELEGRAM_USERNAME_RE = re.compile(r"^@[A-Za-z][A-Za-z0-9_]{3,31}$")
TELEGRAM_NUMERIC_CHAT_RE = re.compile(r"^-?\d{5,20}$")
BOT_TOKEN_RE = re.compile(r"^\d{5,20}:[A-Za-z0-9_-]{20,}$")
APP_HASH_RE = re.compile(r"^[0-9a-fA-F]{32}$")
SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")
SAFE_FILENAME_RE = re.compile(r"^[A-Za-z0-9._-]+$")
HASHTAG_NON_WORD_RE = re.compile(r"[^A-Za-z0-9_]+")
SHORT_SHA_RE = re.compile(r"^[0-9a-fA-F]{7,40}$")
GITHUB_REPO_RE = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")


@dataclass(frozen=True)
class VerifiedApk:
    abi: str
    path: Path
    name: str
    size: int
    sha256: str


@dataclass(frozen=True)
class VerifiedBundle:
    package_name: str
    version_name: str
    version_code: int
    apks: Tuple[VerifiedApk, ...]


def compute_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(65536)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest().lower()


def resolve_channel_target(raw_channel: Optional[str]) -> Union[str, int]:
    """Normalize a Telegram channel target into either an integer chat_id or `@username`."""
    cleaned = (raw_channel or "").strip()
    if not cleaned:
        return DEFAULT_CHANNEL
    if TELEGRAM_NUMERIC_CHAT_RE.match(cleaned):
        return int(cleaned)
    normalized = cleaned if cleaned.startswith("@") else f"@{cleaned}"
    if TELEGRAM_USERNAME_RE.match(normalized):
        return normalized
    raise ValueError(
        "Invalid Telegram channel target (expected @username or numeric chat ID)"
    )


def validate_credentials(
    raw_app_id: Optional[str],
    raw_app_hash: Optional[str],
    raw_bot_token: Optional[str],
) -> Tuple[int, str, str]:
    app_id_str = (raw_app_id or "").strip()
    if not app_id_str.isdigit() or int(app_id_str) <= 0:
        raise ValueError("Missing or invalid TELEGRAM_APP_ID")
    app_hash = (raw_app_hash or "").strip()
    if not APP_HASH_RE.match(app_hash):
        raise ValueError("Missing or invalid TELEGRAM_APP_HASH")
    bot_token = (raw_bot_token or "").strip()
    if not BOT_TOKEN_RE.match(bot_token):
        raise ValueError("Missing or invalid CI_BOT_TOKEN")
    return int(app_id_str), app_hash, bot_token


def redact_secrets(text: str, secrets: Sequence[Optional[str]]) -> str:
    result = text
    for secret in secrets:
        if not secret:
            continue
        stripped = secret.strip()
        if len(stripped) >= 6:
            result = result.replace(stripped, "[REDACTED]")
            if ":" in stripped:
                # Also redact the token suffix after ':' in case a library logs only part of it.
                suffix = stripped.split(":", 1)[1]
                if len(suffix) >= 8:
                    result = result.replace(suffix, "[REDACTED]")
    return result


def verify_bundle(
    bundle_dir: Path,
    expected_package: str = DEFAULT_EXPECTED_PACKAGE,
) -> VerifiedBundle:
    resolved_dir = bundle_dir.resolve()
    if not resolved_dir.is_dir():
        raise FileNotFoundError(f"Bundle directory does not exist: {resolved_dir}")

    metadata_path = resolved_dir / "update-metadata.json"
    if not metadata_path.is_file():
        raise FileNotFoundError(f"Missing update-metadata.json in {resolved_dir}")

    doc = json.loads(metadata_path.read_text(encoding="utf-8"))
    if not isinstance(doc, dict):
        raise ValueError("Invalid update-metadata.json: root must be a JSON object")

    pkg = doc.get("package_name")
    if pkg != expected_package:
        raise ValueError(f"Package mismatch in metadata: expected {expected_package!r}, got {pkg!r}")

    version_name = str(doc.get("version_name") or "").strip()
    version_code = doc.get("version_code")
    if not version_name or not isinstance(version_code, int) or version_code <= 0:
        raise ValueError("Invalid version_name or version_code in update-metadata.json")

    raw_apks = doc.get("apks")
    if not isinstance(raw_apks, dict) or not raw_apks:
        raise ValueError("update-metadata.json contains no APKs")

    ordered_abis = [abi for abi in KNOWN_ABI_ORDER if abi in raw_apks]
    for abi in sorted(raw_apks.keys()):
        if abi not in ordered_abis:
            ordered_abis.append(abi)

    verified: List[VerifiedApk] = []
    for abi in ordered_abis:
        entry = raw_apks[abi]
        if not isinstance(entry, dict):
            raise ValueError(f"Invalid metadata entry for ABI {abi!r}")
        name = str(entry.get("name") or "")
        expected_sha = str(entry.get("sha256") or "").lower()
        expected_size = entry.get("size")

        if not name or not SAFE_FILENAME_RE.match(name) or not name.endswith(".apk"):
            raise ValueError(f"Unsafe or invalid APK filename in metadata: {name!r}")
        if not SHA256_HEX_RE.match(expected_sha):
            raise ValueError(f"Invalid SHA-256 in metadata for {name}")
        if not isinstance(expected_size, int) or expected_size <= 0:
            raise ValueError(f"Invalid size in metadata for {name}")

        candidate = resolved_dir / name
        if candidate.is_symlink():
            raise ValueError(f"Refusing to upload symlinked APK: {name}")
        resolved_apk = candidate.resolve()
        if resolved_apk.parent != resolved_dir or not resolved_apk.is_file():
            raise ValueError(f"APK path escapes bundle directory or does not exist: {name}")

        actual_size = resolved_apk.stat().st_size
        if actual_size != expected_size:
            raise ValueError(
                f"APK size mismatch for {name}: expected {expected_size}, actual {actual_size}"
            )
        actual_sha = compute_sha256(resolved_apk)
        if actual_sha != expected_sha:
            raise ValueError(
                f"APK SHA-256 mismatch for {name}: expected {expected_sha}, actual {actual_sha}"
            )
        verified.append(
            VerifiedApk(
                abi=abi,
                path=resolved_apk,
                name=name,
                size=actual_size,
                sha256=actual_sha,
            )
        )

    return VerifiedBundle(
        package_name=pkg,
        version_name=version_name,
        version_code=version_code,
        apks=tuple(verified),
    )


class _VisibleTextExtractor(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: List[str] = []
        self.open_tags: List[str] = []

    def handle_starttag(self, tag: str, attrs: List[Tuple[str, Optional[str]]]) -> None:
        self.open_tags.append(tag)

    def handle_endtag(self, tag: str) -> None:
        if not self.open_tags or self.open_tags[-1] != tag:
            raise ValueError(f"Unbalanced HTML tag </{tag}>")
        self.open_tags.pop()

    def handle_data(self, data: str) -> None:
        self.parts.append(data)


def html_visible_utf16_len(markup: str) -> int:
    """Measure Telegram caption length in UTF-16 code units (excluding HTML tags) and check tag balance."""
    parser = _VisibleTextExtractor()
    parser.feed(markup)
    parser.close()
    if parser.open_tags:
        raise ValueError(f"Unclosed HTML tags: {parser.open_tags}")
    visible = "".join(parser.parts)
    return len(visible.encode("utf-16-le")) // 2


def parse_changelog_lines(raw_text: str) -> Tuple[List[Tuple[str, str]], int]:
    """Parse tab-separated `<sha>\\t<subject>` lines plus optional `#TOTAL:<n>` footer."""
    commits: List[Tuple[str, str]] = []
    declared_total: Optional[int] = None
    for raw_line in raw_text.lstrip("\ufeff").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if line.startswith("#TOTAL:"):
            val = line[len("#TOTAL:") :].strip()
            if val.isdigit():
                declared_total = int(val)
            continue
        if "\t" in line:
            sha, subject = line.split("\t", 1)
        elif " " in line:
            sha, subject = line.split(" ", 1)
        else:
            continue
        sha = sha.strip()[:12]
        subject = " ".join(subject.strip().split())
        if sha and subject:
            commits.append((sha, subject))
    total = declared_total if declared_total is not None and declared_total >= len(commits) else len(commits)
    return commits, total


def _truncate_text(text: str, max_chars: int) -> str:
    if max_chars <= 0:
        return ""
    if len(text) <= max_chars:
        return text
    if max_chars <= 1:
        return "…"
    return text[: max_chars - 1].rstrip() + "…"


def _format_size_mb(size_bytes: int) -> str:
    return f"{size_bytes / (1024 * 1024):.2f} MB"


def _sanitize_hashtag(raw: str) -> str:
    cleaned = HASHTAG_NON_WORD_RE.sub("_", (raw or "").strip()).strip("_")
    if not cleaned:
        return "build"
    if cleaned[0].isdigit():
        cleaned = f"b_{cleaned}"
    return cleaned[:32]


def _render_caption(
    bundle: VerifiedBundle,
    branch: str,
    commit_sha: str,
    repo: str,
    run_id: str,
    run_number: str,
    note: str,
    commits: Sequence[Tuple[str, str]],
    total_commits: int,
    include_full_sha256: bool = True,
) -> str:
    esc = html.escape
    short_sha = commit_sha[:7] if commit_sha else "unknown"
    safe_repo = repo if GITHUB_REPO_RE.match(repo or "") else "ChiyoMeow/ChiyoGram"
    commit_url = f"https://github.com/{safe_repo}/commit/{commit_sha}" if SHORT_SHA_RE.match(commit_sha or "") else ""
    run_url = f"https://github.com/{safe_repo}/actions/runs/{run_id}" if (run_id or "").isdigit() else ""

    lines: List[str] = [
        f"<b>ChiyoGram CI</b> · <code>{esc(bundle.version_name)}</code> (<code>{bundle.version_code}</code>)",
        "",
        f"<b>Branch:</b> <code>{esc(branch or 'unknown')}</code>",
    ]
    if commit_url:
        lines.append(f'<b>Commit:</b> <a href="{esc(commit_url, quote=True)}"><code>{esc(short_sha)}</code></a>')
    else:
        lines.append(f"<b>Commit:</b> <code>{esc(short_sha)}</code>")

    if run_url:
        run_label = f"Run #{run_number}" if (run_number or "").isdigit() else "GitHub Actions"
        lines.append(f'<b>Build:</b> <a href="{esc(run_url, quote=True)}">{esc(run_label)}</a>')

    clean_note = " ".join((note or "").strip().split())
    if clean_note:
        lines.append(f"<b>Note:</b> {esc(clean_note)}")

    if commits:
        lines.append("")
        lines.append("<b>Recent Changes:</b>")
        for c_sha, c_subject in commits:
            lines.append(f"• <code>{esc(c_sha)}</code> {esc(c_subject)}")
        omitted = max(0, total_commits - len(commits))
        if omitted > 0:
            lines.append(f"• <i>… (+{omitted} more commit{'s' if omitted != 1 else ''})</i>")

    lines.append("")
    lines.append("<b>SHA-256:</b>")
    for apk in bundle.apks:
        digest_text = apk.sha256 if include_full_sha256 else apk.sha256[:16] + "…"
        lines.append(
            f"• <code>{esc(apk.abi)}</code> ({_format_size_mb(apk.size)}): <code>{esc(digest_text)}</code>"
        )

    branch_tag = _sanitize_hashtag(branch)
    lines.append("")
    lines.append(f"#ChiyoGram #CI #{branch_tag}")
    return "\n".join(lines)


def build_caption(
    bundle: VerifiedBundle,
    branch: str,
    commit_sha: str,
    repo: str,
    run_id: str = "",
    run_number: str = "",
    note: str = "",
    commits: Sequence[Tuple[str, str]] = (),
    total_commits: Optional[int] = None,
    max_utf16: int = TELEGRAM_CAPTION_MAX_UTF16,
) -> str:
    """Build an HTML Telegram caption guaranteed to fit strictly within Telegram's 1024 UTF-16 limit."""
    effective_total = total_commits if total_commits is not None and total_commits >= len(commits) else len(commits)
    capped_commits = [(sha[:7], _truncate_text(subj, 72)) for sha, subj in list(commits)[:8]]
    clean_note = _truncate_text(" ".join((note or "").strip().split()), 200)

    # Progressively shrink commit count while keeping full SHA-256 hashes intact.
    for keep in range(len(capped_commits), -1, -1):
        candidate = _render_caption(
            bundle=bundle,
            branch=branch,
            commit_sha=commit_sha,
            repo=repo,
            run_id=run_id,
            run_number=run_number,
            note=clean_note,
            commits=capped_commits[:keep],
            total_commits=effective_total,
            include_full_sha256=True,
        )
        if html_visible_utf16_len(candidate) <= max_utf16:
            return candidate

    # If still over budget (e.g. long note + many ABIs), shrink note before touching hashes.
    for note_limit in (120, 60, 0):
        candidate = _render_caption(
            bundle=bundle,
            branch=branch,
            commit_sha=commit_sha,
            repo=repo,
            run_id=run_id,
            run_number=run_number,
            note=_truncate_text(clean_note, note_limit),
            commits=(),
            total_commits=0,
            include_full_sha256=True,
        )
        if html_visible_utf16_len(candidate) <= max_utf16:
            return candidate

    # Last-resort fallback for extreme multi-ABI bundles: abbreviate SHA-256 to 16 hex prefix.
    candidate = _render_caption(
        bundle=bundle,
        branch=branch,
        commit_sha=commit_sha,
        repo=repo,
        run_id=run_id,
        run_number=run_number,
        note="",
        commits=(),
        total_commits=0,
        include_full_sha256=False,
    )
    if html_visible_utf16_len(candidate) > max_utf16:
        raise ValueError("Unable to fit Telegram caption within UTF-16 budget")
    return candidate


async def upload_to_telegram(
    bundle: VerifiedBundle,
    caption: str,
    channel_target: Union[str, int],
    api_id: int,
    api_hash: str,
    bot_token: str,
) -> List[int]:
    from telethon import TelegramClient
    from telethon.errors import FloodWaitError
    from telethon.sessions import MemorySession

    # Ensure minimal Linux runners always tag APKs with the standard Android package MIME type.
    mimetypes.add_type("application/vnd.android.package-archive", ".apk")

    client = TelegramClient(
        MemorySession(),
        api_id,
        api_hash,
        request_retries=3,
        connection_retries=3,
        timeout=60,
    )
    await client.start(bot_token=bot_token)
    try:
        entity = await client.get_input_entity(channel_target)
        apk_files = [str(apk.path) for apk in bundle.apks]
        last_pct = [-1]

        def _on_progress(sent_bytes: int, total_bytes: int) -> None:
            if total_bytes <= 0:
                return
            pct = int(sent_bytes * 100 // total_bytes)
            bucket = (pct // 25) * 25
            if bucket > last_pct[0]:
                last_pct[0] = bucket
                print(
                    f"Upload progress: {pct}% ({_format_size_mb(sent_bytes)} / {_format_size_mb(total_bytes)})",
                    flush=True,
                )

        async def _send() -> object:
            last_pct[0] = -1
            if len(apk_files) == 1:
                return await client.send_file(
                    entity,
                    file=apk_files[0],
                    caption=caption,
                    parse_mode="html",
                    force_document=True,
                    progress_callback=_on_progress,
                )
            captions = [""] * (len(apk_files) - 1) + [caption]
            return await client.send_file(
                entity,
                file=apk_files,
                caption=captions,
                parse_mode="html",
                force_document=True,
                progress_callback=_on_progress,
            )

        try:
            sent = await _send()
        except FloodWaitError as flood:
            if flood.seconds > 60:
                raise RuntimeError(f"Telegram FloodWait too long ({flood.seconds}s)") from None
            print(f"Hit Telegram FloodWait ({flood.seconds}s); waiting once before retry...", file=sys.stderr)
            await asyncio.sleep(flood.seconds + 1)
            sent = await _send()

        if isinstance(sent, list):
            return [int(msg.id) for msg in sent]
        return [int(getattr(sent, "id", 0))]
    finally:
        await client.disconnect()


def run_self_test() -> int:
    # 1) Channel target normalization & validation
    assert resolve_channel_target(None) == "@ChiyoGram_CI"
    assert resolve_channel_target("") == "@ChiyoGram_CI"
    assert resolve_channel_target("   ") == "@ChiyoGram_CI"
    assert resolve_channel_target("ChiyoGram_CI") == "@ChiyoGram_CI"
    assert resolve_channel_target("@ChiyoGram_CI") == "@ChiyoGram_CI"
    assert resolve_channel_target("-1001234567890") == -1001234567890
    for bad_channel in ("https://t.me/foo", "@ab", "@bad name", "123", "../etc"):
        try:
            resolve_channel_target(bad_channel)
        except ValueError:
            pass
        else:
            raise AssertionError(f"Expected ValueError for bad channel: {bad_channel!r}")

    # 2) Credential validation & secret redaction
    fake_hash = "0123456789abcdef0123456789abcdef"
    fake_token = "123456789:AABBCCDDEEFFGGHHIIJJKKLLMMNNOOPP"
    assert validate_credentials("987654", fake_hash, fake_token) == (987654, fake_hash, fake_token)
    redacted = redact_secrets(
        f"Failed auth hash={fake_hash} token={fake_token} suffix=AABBCCDDEEFFGGHHIIJJKKLLMMNNOOPP",
        [fake_hash, fake_token],
    )
    assert fake_hash not in redacted
    assert fake_token not in redacted
    assert "AABBCCDDEEFFGGHHIIJJKKLLMMNNOOPP" not in redacted

    # 3) Bundle verification (valid, tampered SHA-256, path traversal)
    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        apk_name = "ChiyoGram-v13.4.6-Fraisier-df16a25-1270-arm64-v8a.apk"
        apk_path = tmp_dir / apk_name
        apk_bytes = b"PK\x03\x04fake-chiyogram-ci-apk-bytes"
        apk_path.write_bytes(apk_bytes)
        apk_sha = hashlib.sha256(apk_bytes).hexdigest()

        meta = {
            "schema_version": 1,
            "package_name": DEFAULT_EXPECTED_PACKAGE,
            "version_name": "13.4.6-Fraisier-df16a25",
            "version_code": 1270,
            "prerelease": True,
            "apks": {
                "arm64-v8a": {
                    "name": apk_name,
                    "sha256": apk_sha,
                    "size": len(apk_bytes),
                }
            },
        }
        (tmp_dir / "update-metadata.json").write_text(json.dumps(meta), encoding="utf-8")
        bundle = verify_bundle(tmp_dir)
        assert bundle.version_code == 1270
        assert len(bundle.apks) == 1 and bundle.apks[0].sha256 == apk_sha

        # Tampered APK bytes must fail closed!
        apk_path.write_bytes(b"PK\x03\x04tampered-chiyogram-ci-apk-by")
        try:
            verify_bundle(tmp_dir)
        except ValueError:
            pass
        else:
            raise AssertionError("Expected ValueError on tampered APK bytes")

        # Path traversal filename must fail closed!
        meta["apks"]["arm64-v8a"]["name"] = "../escape.apk"
        (tmp_dir / "update-metadata.json").write_text(json.dumps(meta), encoding="utf-8")
        try:
            verify_bundle(tmp_dir)
        except ValueError:
            pass
        else:
            raise AssertionError("Expected ValueError on path-traversal APK filename")

    # 4) Caption escaping, changelog parsing (including UTF-8 BOM), and UTF-16 <= 1024 budget enforcement (1-ABI & 3-ABI!)
    commits, total = parse_changelog_lines(
        "\ufeffdf16a25\tfix(translator): handle <tag> & \"quotes\" 🚀\n"
        "2e216c4\tfeat(ci): automate @ChiyoGram_CI uploads\n"
        "#TOTAL:12\n"
    )
    assert len(commits) == 2 and total == 12 and commits[0][0] == "df16a25"

    three_apks = tuple(
        VerifiedApk(
            abi=abi,
            path=Path(f"/tmp/ChiyoGram-{abi}.apk"),
            name=f"ChiyoGram-v13.4.6-Fraisier-df16a25-1270-{abi}.apk",
            size=53 * 1024 * 1024,
            sha256=f"{i}" * 64,
        )
        for i, abi in enumerate(("arm64-v8a", "armeabi-v7a", "universal"), start=1)
    )
    heavy_bundle = VerifiedBundle(
        package_name=DEFAULT_EXPECTED_PACKAGE,
        version_name="13.4.6-Fraisier-df16a25",
        version_code=1270,
        apks=three_apks,
    )
    many_commits = [
        (f"abc{i:04d}", f"fix(core): long commit message <script>&\"中文测试🚀 #{i} " + ("x" * 60))
        for i in range(20)
    ]
    caption = build_caption(
        bundle=heavy_bundle,
        branch="refactor/architecture-migration",
        commit_sha="df16a25a70000000000000000000000000000000",
        repo="ChiyoMeow/ChiyoGram",
        run_id="123456789",
        run_number="42",
        note="测试版本 <Phase 5C.2.3> & 自动构建 🎉 " + ("说明" * 60),
        commits=many_commits,
        total_commits=56,
    )
    utf16_len = html_visible_utf16_len(caption)
    assert utf16_len <= TELEGRAM_CAPTION_MAX_UTF16, f"Caption too long: {utf16_len}"
    assert "<script>" not in caption
    assert "&lt;script&gt;" in caption or "Recent Changes:" not in caption
    assert "1" * 64 in caption and "2" * 64 in caption and "3" * 64 in caption
    assert "#refactor_architecture_migration" in caption

    print(f"SELF_TEST_PASSED (heavy_3abi_caption_utf16={utf16_len})")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify and publish ChiyoGram CI APKs to Telegram.")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit self-tests and exit.")
    parser.add_argument("--bundle-dir", type=Path, help="Directory containing update-metadata.json and verified APKs.")
    parser.add_argument("--expected-package", default=DEFAULT_EXPECTED_PACKAGE)
    parser.add_argument("--channel", default=None, help="Telegram @username or numeric chat ID (defaults to CI_CHANNEL_ID or @ChiyoGram_CI).")
    parser.add_argument("--branch", default=os.environ.get("BRANCH_NAME", ""))
    parser.add_argument("--commit-sha", default=os.environ.get("COMMIT_SHA", ""))
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", "ChiyoMeow/ChiyoGram"))
    parser.add_argument("--run-id", default=os.environ.get("GITHUB_RUN_ID", ""))
    parser.add_argument("--run-number", default=os.environ.get("GITHUB_RUN_NUMBER", ""))
    parser.add_argument("--note", default=os.environ.get("BUILD_NOTE", ""))
    parser.add_argument("--changelog-file", type=Path, default=None, help="Optional file with `<sha>\\t<subject>` lines.")
    parser.add_argument("--dry-run", action="store_true", help="Verify bundle and print caption without uploading.")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if not args.bundle_dir:
        parser.error("--bundle-dir is required unless --self-test is set.")

    raw_app_id = os.environ.get("TELEGRAM_APP_ID")
    raw_app_hash = os.environ.get("TELEGRAM_APP_HASH")
    raw_bot_token = os.environ.get("CI_BOT_TOKEN")
    secrets_to_redact = [raw_app_hash, raw_bot_token]

    try:
        channel_target = resolve_channel_target(
            args.channel if args.channel is not None else os.environ.get("CI_CHANNEL_ID")
        )
        bundle = verify_bundle(args.bundle_dir, expected_package=args.expected_package)

        commits: List[Tuple[str, str]] = []
        total_commits = 0
        if args.changelog_file and args.changelog_file.is_file():
            commits, total_commits = parse_changelog_lines(
                args.changelog_file.read_text(encoding="utf-8-sig", errors="replace")
            )

        caption = build_caption(
            bundle=bundle,
            branch=args.branch,
            commit_sha=args.commit_sha,
            repo=args.repo,
            run_id=args.run_id,
            run_number=args.run_number,
            note=args.note,
            commits=commits,
            total_commits=total_commits,
        )
        utf16_len = html_visible_utf16_len(caption)
        print(
            f"Verified {len(bundle.apks)} APK(s) for {bundle.version_name} ({bundle.version_code}); "
            f"target={channel_target}; caption_utf16={utf16_len}/{TELEGRAM_CAPTION_MAX_UTF16}"
        )

        if args.dry_run:
            print("--- DRY RUN CAPTION (HTML) ---")
            print(caption)
            print("--- END CAPTION ---")
            return 0

        api_id, api_hash, bot_token = validate_credentials(raw_app_id, raw_app_hash, raw_bot_token)
        msg_ids = asyncio.run(
            upload_to_telegram(
                bundle=bundle,
                caption=caption,
                channel_target=channel_target,
                api_id=api_id,
                api_hash=api_hash,
                bot_token=bot_token,
            )
        )
        print(f"Published CI build to {channel_target} successfully (message_ids={msg_ids}).")
        return 0
    except Exception as exc:
        safe_msg = redact_secrets(f"{type(exc).__name__}: {exc}", secrets_to_redact)
        print(f"ERROR: {safe_msg}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
