#!/usr/bin/env python3
"""Generate Mihon TachiyomiX v2 index.json, repo.json, and legacy index.min.json."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
from pathlib import Path


def compute_source_id(name: str, lang: str, version_id: int = 1) -> int:
    key = f"{name.lower()}/{lang}/{version_id}".encode("utf-8")
    digest = hashlib.md5(key).digest()
    return int.from_bytes(digest[:8], byteorder="big", signed=False) & 0x7FFFFFFFFFFFFFFF


def extract_signing_cert_sha256(apk_path: Path, explicit_sha256: str | None = None) -> str:
    if explicit_sha256:
        cleaned = re.sub(r"[^0-9a-fA-F]", "", explicit_sha256).lower()
        if len(cleaned) != 64:
            raise ValueError(f"Invalid SHA-256 fingerprint: {explicit_sha256}")
        return cleaned

    # Try apksigner first (available in Android SDK build-tools on GitHub Actions)
    apksigner = shutil.which("apksigner")
    if not apksigner:
        android_home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        if android_home:
            build_tools = Path(android_home) / "build-tools"
            if build_tools.is_dir():
                for version_dir in sorted(build_tools.iterdir(), reverse=True):
                    candidate = version_dir / "apksigner"
                    if candidate.is_file():
                        apksigner = str(candidate)
                        break

    if apksigner:
        out = subprocess.check_output(
            [apksigner, "verify", "--print-certs", str(apk_path)],
            text=True,
            stderr=subprocess.STDOUT,
        )
        m = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", out)
        if m:
            return re.sub(r"[^0-9a-fA-F]", "", m.group(1)).lower()

    # Fallback to keytool -printcert -jarfile
    out = subprocess.check_output(
        ["keytool", "-printcert", "-jarfile", str(apk_path)],
        text=True,
        stderr=subprocess.STDOUT,
    )
    m = re.search(r"SHA256:\s*([0-9a-fA-F:]+)", out)
    if not m:
        raise RuntimeError(f"Unable to extract SHA-256 signing certificate from {apk_path}:\n{out}")
    return re.sub(r"[^0-9a-fA-F]", "", m.group(1)).lower()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True, type=Path, help="Path to signed release APK")
    parser.add_argument("--icon", required=True, type=Path, help="Path to extension PNG icon")
    parser.add_argument("--out-dir", required=True, type=Path, help="Output directory for repo branch")
    parser.add_argument("--repo-owner", required=True, help="GitHub owner, e.g. Elainaicey")
    parser.add_argument("--repo-name", required=True, help="GitHub repo name, e.g. NeoKoma")
    parser.add_argument("--repo-branch", default="repo", help="Branch serving extension store files")
    parser.add_argument("--version-code", type=int, default=1)
    parser.add_argument("--version-name", default="1.6.1")
    parser.add_argument("--ext-lib", default="1.6")
    parser.add_argument("--signing-sha256", default=None)
    args = parser.parse_args()

    ext_name = "NeoSekai"
    pkg_name = "eu.kanade.tachiyomi.extension.all.neosekai"
    lang = "all"
    apk_filename = f"neosekai-v{args.version_name}.apk"
    icon_filename = f"{pkg_name}.png"
    source_id = compute_source_id(ext_name, lang, version_id=1)
    signing_key = extract_signing_cert_sha256(args.apk, args.signing_sha256)

    raw_base = f"https://raw.githubusercontent.com/{args.repo_owner}/{args.repo_name}/{args.repo_branch}"
    website = f"https://github.com/{args.repo_owner}/{args.repo_name}"
    apk_url = f"{raw_base}/apk/{apk_filename}"
    icon_url = f"{raw_base}/icon/{icon_filename}"

    out_dir: Path = args.out_dir
    (out_dir / "apk").mkdir(parents=True, exist_ok=True)
    (out_dir / "icon").mkdir(parents=True, exist_ok=True)

    shutil.copy2(args.apk, out_dir / "apk" / apk_filename)
    shutil.copy2(args.icon, out_dir / "icon" / icon_filename)

    # TachiyomiX v2 index.json (native format for Mihon 0.20.1+ / Komikku / TachiyomiSY)
    index_v2 = {
        "name": args.repo_name,
        "badgeLabel": args.repo_name,
        "signingKey": signing_key,
        "contact": {
            "website": website,
            "discord": None,
        },
        "iconUrl": icon_url,
        "extensionList": {
            "extensions": [
                {
                    "name": ext_name,
                    "packageName": pkg_name,
                    "resources": {
                        "apkUrl": apk_url,
                        "iconUrl": icon_url,
                    },
                    "extensionLib": args.ext_lib,
                    "versionCode": args.version_code,
                    "versionName": args.version_name,
                    "contentWarning": "MIXED",
                    "sources": [
                        {
                            "id": source_id,
                            "name": ext_name,
                            "language": lang,
                            "homeUrl": "https://neosek.ai",
                            "mirrorUrls": [
                                "https://api.neosek.ai",
                            ],
                            "message": None,
                        }
                    ],
                }
            ]
        },
        "extensionListUrl": None,
    }

    # Legacy repo.json redirecting Mihon/forks to index_v2
    repo_json = {
        "index_v2": f"{raw_base}/index.json",
        "meta": {
            "name": args.repo_name,
            "website": website,
            "signingKeyFingerprint": signing_key,
        },
    }

    # Legacy index.min.json for older repository URL entry compatibility
    index_min_json = [
        {
            "name": f"Tachiyomi: {ext_name}",
            "pkg": pkg_name,
            "apk": apk_filename,
            "lang": lang,
            "code": args.version_code,
            "version": args.version_name,
            "nsfw": 1,
            "sources": [
                {
                    "name": ext_name,
                    "lang": lang,
                    "id": str(source_id),
                    "baseUrl": "https://neosek.ai",
                }
            ],
        }
    ]

    (out_dir / "index.json").write_text(
        json.dumps(index_v2, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    (out_dir / "repo.json").write_text(
        json.dumps(repo_json, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    (out_dir / "index.min.json").write_text(
        json.dumps(index_min_json, ensure_ascii=False, separators=(",", ":")) + "\n",
        encoding="utf-8",
    )

    print(f"Generated store index in {out_dir}")
    print(f"  source_id   = {source_id}")
    print(f"  signingKey  = {signing_key}")
    print(f"  index.json  = {raw_base}/index.json")


if __name__ == "__main__":
    main()
