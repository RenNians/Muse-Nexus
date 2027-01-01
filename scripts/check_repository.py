#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
# Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
"""开源发布门禁：核对许可证、离线文档、第三方锁文件、断链、密钥与禁止入库的制品。

只读脚本，不联网，不修改仓库。发现问题时逐项打印并返回 1。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def read(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


def check_required(errors: list[str]) -> None:
    required = [
        "LICENSE", "NOTICE", "COMMERCIAL-LICENSE.md", "CLA.md", "README.md", "README.en.md",
        "PRIVACY.md", "CONTRIBUTING.md", "CODE_OF_CONDUCT.md", "SECURITY.md", "SUPPORT.md",
        "CONTRIBUTORS.md", "CHANGELOG.md", "THIRD_PARTY_NOTICES.md", "docs/architecture.md",
        "docs/third-party-and-licensing.md", "docs/release-and-ci.md", "docs/muse-tools.md",
        ".github/workflows/ci.yml", ".github/workflows/release.yml", ".github/PULL_REQUEST_TEMPLATE.md",
        ".github/ISSUE_TEMPLATE/bug_report.yml", ".github/ISSUE_TEMPLATE/feature_request.yml",
        "third_party/assets.lock.json", "scripts/fetch_third_party_assets.py",
        "android/app/src/main/assets/kws_zh/hanzi_tokens.tsv",
    ]
    for relative in required:
        path = ROOT / relative
        if not path.is_file() or path.stat().st_size < 32:
            errors.append(f"必需文件缺失或为空：{relative}")
    text = read("LICENSE")
    if "GNU AFFERO GENERAL PUBLIC LICENSE" not in text or "Version 3, 19 November 2007" not in text:
        errors.append("LICENSE 不是 AGPL-3.0 原文")
    if "AGPL-3.0-only" not in read("NOTICE") or "RenNian" not in read("COMMERCIAL-LICENSE.md"):
        errors.append("NOTICE/商业授权未正确声明版权与 SPDX")


def check_synced_docs(errors: list[str]) -> None:
    pairs = [
        ("PRIVACY.md", "android/app/src/main/assets/licenses/PRIVACY.md"),
        ("THIRD_PARTY_NOTICES.md", "android/app/src/main/assets/licenses/THIRD_PARTY_NOTICES.md"),
        ("COMMERCIAL-LICENSE.md", "android/app/src/main/assets/COMMERCIAL-LICENSE.md"),
    ]
    for source, mirror in pairs:
        if not (ROOT / mirror).is_file() or sha256(ROOT / source) != sha256(ROOT / mirror):
            errors.append(f"离线声明与仓库正文不一致：{source} != {mirror}")


def check_assets(errors: list[str]) -> None:
    lock = json.loads(read("third_party/assets.lock.json"))
    seen: set[str] = set()
    for section in ("files", "archives"):
        for item in lock[section]:
            if not item["url"].startswith("https://github.com/k2-fsa/sherpa-onnx/releases/"):
                errors.append(f"第三方下载源不在锁定上游：{item['url']}")
            if not re.fullmatch(r"[0-9a-f]{64}", item["sha256"]) or item["size"] <= 0:
                errors.append(f"第三方锁文件哈希/大小非法：{item['id']}")
            parts = item["members"] if section == "archives" else [item]
            for part in parts:
                target = part["path"]
                if target.startswith("/") or ".." in Path(target).parts or target in seen:
                    errors.append(f"第三方文件路径非法或重复：{target}")
                seen.add(target)
                if section == "files" and (ROOT / target).exists():
                    if (ROOT / target).stat().st_size != part["size"] or sha256(ROOT / target) != part["sha256"]:
                        errors.append(f"第三方文件与锁文件不匹配：{target}")
    aar = ROOT / "android/app/libs/sherpa-onnx.aar"
    expected = "8b2b8403eac82ed2804cbf8baeaa3883f45e119d9c9e756fb9fe5e8d5365059d"
    if not aar.is_file() or sha256(aar) != expected:
        errors.append("sherpa-onnx.aar 不是已审计的官方 v1.12.21 产物")
    if "8b2b8403eac82ed2804cbf8baeaa3883f45e119d9c9e756fb9fe5e8d5365059d" not in read("THIRD_PARTY_NOTICES.md"):
        errors.append("THIRD_PARTY_NOTICES 未记录实际 AAR 哈希")


def check_version(errors: list[str], tag: str | None) -> None:
    gradle = read("android/app/build.gradle.kts")
    version = re.search(r'versionName\s*=\s*"([^"]+)"', gradle)
    code = re.search(r"versionCode\s*=\s*(\d+)", gradle)
    if not version or not code or not re.fullmatch(r"\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?", version.group(1)):
        errors.append("build.gradle.kts 的 versionName/versionCode 缺失或不符合 SemVer")
        return
    name = version.group(1)
    if not re.search(rf"^## \[{re.escape(name)}\] - \d{{4}}-\d{{2}}-\d{{2}}$", read("CHANGELOG.md"), re.M):
        errors.append(f"CHANGELOG 缺少当前版本 {name} 的日期条目")
    if tag is not None and tag != f"v{name}":
        errors.append(f"标签 {tag} 与 versionName {name} 不一致")
    if not read(".github/workflows/release.yml").count("prerelease"):
        errors.append("发布工作流缺少预发布处理")


def git_lines(*args: str) -> list[str]:
    result = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if result.returncode != 0:
        raise RuntimeError(result.stderr.strip() or "git 命令失败")
    return [line for line in result.stdout.splitlines() if line]


def check_tracked(errors: list[str]) -> None:
    try:
        tracked = git_lines("-c", "core.quotepath=false", "ls-files")
    except (OSError, RuntimeError) as error:
        errors.append(f"无法读取 Git 跟踪文件：{error}")
        return
    forbidden_suffix = (".apk", ".aab", ".jks", ".keystore", ".onnx", ".pyc", ".idsig")
    forbidden_names = {".env", "local.properties", "google-services.json", "_diag_private_history.json"}
    for name in tracked:
        path = Path(name)
        if name.endswith(forbidden_suffix) or path.name in forbidden_names or name.startswith(".maintainer/"):
            errors.append(f"禁止入库的制品/私档：{name}")
        if re.match(r"(rg_|nexus_).*\.(png|jpg|jpeg)$", path.name, re.I) and not name.startswith("android/app/src/main/res/"):
            errors.append(f"疑似临时截图入库：{name}")
    if "android/app/libs/sherpa-onnx.aar" not in tracked:
        errors.append("官方 sherpa-onnx.aar 未纳入 Git 跟踪")
    if any(name.startswith("android/app/src/main/assets/models/") for name in tracked):
        errors.append("模型权重应通过锁定脚本获取，不得入库")


def check_secrets(errors: list[str]) -> None:
    # 模式拆开拼接，避免本脚本自身被误判为泄露。
    patterns = {
        "GitHub Token": re.compile(r"\bgh[pousr]_[A-Za-z0-9]{30,}\b"),
        "GitHub PAT": re.compile(r"\bgithub_pat_[A-Za-z0-9_]{30,}\b"),
        "私钥": re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE" + r" KEY-----"),
        "云访问密钥": re.compile(r"\bAKIA[0-9A-Z]{16}\b"),
        "Google API Key": re.compile(r"\bAIza[0-9A-Za-z_-]{30,}\b"),
    }
    skip_dirs = {".git", ".gradle", ".kotlin", ".cache", ".maintainer", "build", "__pycache__", "models", "dist"}
    for base, dirs, files in os.walk(ROOT):
        dirs[:] = [name for name in dirs if name not in skip_dirs]
        for filename in files:
            path = Path(base) / filename
            if path.suffix.lower() in {".png", ".jpg", ".jpeg", ".webp", ".gif", ".ttf", ".otf", ".onnx", ".aar", ".apk", ".jar", ".zip", ".jks", ".keystore"}:
                continue
            try:
                text = path.read_text(encoding="utf-8")
            except (UnicodeDecodeError, OSError):
                continue
            for label, pattern in patterns.items():
                if pattern.search(text):
                    errors.append(f"疑似 {label}：{path.relative_to(ROOT).as_posix()}")


def check_links(errors: list[str]) -> None:
    link = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
    docs = [ROOT / name for name in (
        "README.md", "README.en.md", "PRIVACY.md", "CONTRIBUTING.md", "CODE_OF_CONDUCT.md", "SECURITY.md",
        "SUPPORT.md", "CHANGELOG.md", "THIRD_PARTY_NOTICES.md", "CLA.md", "COMMERCIAL-LICENSE.md", "NOTICE",
    )]
    docs += sorted((ROOT / "docs").glob("*.md")) + sorted((ROOT / ".github").rglob("*.md"))
    checked = 0
    for document in docs:
        if not document.is_file():
            continue
        text = document.read_text(encoding="utf-8")
        in_fence = False
        for line in text.splitlines():
            if line.lstrip().startswith("```"):
                in_fence = not in_fence
                continue
            if in_fence:
                continue
            for raw in link.findall(line):
                target = raw.strip().strip("<>")
                if not target or target.startswith(("#", "https://", "http://", "mailto:")):
                    continue
                relative = target.split("#", 1)[0].split("?", 1)[0]
                if not relative:
                    continue
                checked += 1
                resolved = (document.parent / relative).resolve()
                try:
                    resolved.relative_to(ROOT.resolve())
                except ValueError:
                    errors.append(f"链接越出仓库：{document.relative_to(ROOT)} -> {target}")
                    continue
                if not resolved.exists():
                    errors.append(f"断链：{document.relative_to(ROOT)} -> {target}")
    print(f"已核对 {checked} 个本地 Markdown 链接。")


ROOT = Path(__file__).resolve().parents[1]


def main() -> int:
    global ROOT
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--tag", help="发布标签（含 v），用于核对 versionName")
    args = parser.parse_args()
    ROOT = args.root.resolve()
    errors: list[str] = []
    check_required(errors)
    check_synced_docs(errors)
    check_assets(errors)
    check_version(errors, args.tag)
    check_tracked(errors)
    check_secrets(errors)
    check_links(errors)
    if errors:
        print(f"开源门禁失败，共 {len(errors)} 项：", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        return 1
    print("开源门禁通过：版权/离线声明、第三方锁定、版本与本地链接均一致。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
