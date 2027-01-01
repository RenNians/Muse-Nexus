#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
# Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
"""按锁文件下载并校验 Nexus 构建所需的第三方模型。

默认只补齐缺失或校验失败的文件；--check 只检查、不联网也不改写文件。
脚本仅使用 Python 标准库，不执行下载内容，不自动提权。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import sys
import tarfile
import tempfile
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

CHUNK = 1024 * 1024
USER_AGENT = "Nexus-asset-fetcher/1 (https://github.com/RenNians/Muse-Nexus)"


def digest(path: Path) -> tuple[int, str]:
    sha = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        while chunk := stream.read(CHUNK):
            sha.update(chunk)
            size += len(chunk)
    return size, sha.hexdigest()


def matches(path: Path, expected: dict[str, Any]) -> bool:
    if not path.is_file():
        return False
    size, sha256 = digest(path)
    return size == expected["size"] and sha256 == expected["sha256"]


def download(url: str, destination: Path, expected: dict[str, Any]) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    print(f"[下载] {url}")
    with tempfile.NamedTemporaryFile(
        dir=destination.parent, prefix=destination.name + ".", suffix=".part", delete=False
    ) as output:
        temporary = Path(output.name)
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                total = expected["size"]
                written = 0
                last_report = -1
                while chunk := response.read(CHUNK):
                    written += len(chunk)
                    if written > total:
                        raise RuntimeError(f"响应超过预期大小 {total} 字节")
                    output.write(chunk)
                    percent = written * 100 // total
                    if percent >= last_report + 10:
                        print(f"  {percent:3d}% ({written}/{total} 字节)", flush=True)
                        last_report = percent
            output.flush()
            os.fsync(output.fileno())
        except BaseException:
            output.close()
            temporary.unlink(missing_ok=True)
            raise
    try:
        if not matches(temporary, expected):
            actual = digest(temporary)
            raise RuntimeError(
                f"SHA-256 或大小不匹配：期望 {expected['size']} / {expected['sha256']}，"
                f"实际 {actual[0]} / {actual[1]}"
            )
        os.replace(temporary, destination)
    finally:
        temporary.unlink(missing_ok=True)


def safe_member(archive: tarfile.TarFile, name: str) -> tarfile.TarInfo:
    member = archive.getmember(name)
    if not member.isfile():
        raise RuntimeError(f"归档成员不是普通文件：{name}")
    return member


def extract_members(archive_path: Path, archive: dict[str, Any], root: Path) -> None:
    with tarfile.open(archive_path, mode="r:bz2") as bundle:
        for part in archive["members"]:
            destination = root / part["path"]
            if matches(destination, part):
                print(f"[已就绪] {part['path']}")
                continue
            destination.parent.mkdir(parents=True, exist_ok=True)
            member = safe_member(bundle, part["member"])
            source = bundle.extractfile(member)
            if source is None:
                raise RuntimeError(f"无法读取归档成员：{part['member']}")
            with tempfile.NamedTemporaryFile(
                dir=destination.parent, prefix=destination.name + ".", suffix=".part", delete=False
            ) as output:
                temporary = Path(output.name)
                try:
                    with source:
                        shutil.copyfileobj(source, output, CHUNK)
                    output.flush()
                    os.fsync(output.fileno())
                except BaseException:
                    output.close()
                    temporary.unlink(missing_ok=True)
                    raise
            try:
                if not matches(temporary, part):
                    actual = digest(temporary)
                    raise RuntimeError(
                        f"模型校验失败：{part['path']}；期望 {part['size']} / {part['sha256']}，"
                        f"实际 {actual[0]} / {actual[1]}"
                    )
                os.replace(temporary, destination)
                print(f"[提取] {part['path']}")
            finally:
                temporary.unlink(missing_ok=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parents[1],
        help="仓库根目录（默认为脚本上一级）",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=None,
        help="归档缓存目录（默认 <repo>/.cache/third_party）",
    )
    parser.add_argument("--check", action="store_true", help="只校验本地文件，缺失或校验失败时返回 1")
    args = parser.parse_args()
    root = args.root.resolve()
    cache = (args.cache_dir or root / ".cache" / "third_party").resolve()
    lock_path = root / "third_party" / "assets.lock.json"
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    failures: list[str] = []

    for item in lock["files"]:
        destination = root / item["path"]
        if matches(destination, item):
            print(f"[已就绪] {item['path']}")
            continue
        if args.check:
            failures.append(item["path"])
            print(f"[缺失或校验失败] {item['path']}")
            continue
        try:
            download(item["url"], destination, item)
            print(f"[完成] {item['path']}")
        except (OSError, RuntimeError, urllib.error.URLError) as error:
            failures.append(item["path"])
            print(f"[失败] {item['path']}: {error}", file=sys.stderr)

    for archive in lock["archives"]:
        ready = all(matches(root / part["path"], part) for part in archive["members"])
        if ready:
            for part in archive["members"]:
                print(f"[已就绪] {part['path']}")
            continue
        if args.check:
            failures.extend(part["path"] for part in archive["members"] if not matches(root / part["path"], part))
            print(f"[缺失或校验失败] {archive['id']}")
            continue
        cached = cache / archive["cacheName"]
        try:
            if not matches(cached, archive):
                download(archive["url"], cached, archive)
            extract_members(cached, archive, root)
        except (OSError, RuntimeError, tarfile.TarError, urllib.error.URLError) as error:
            failures.extend(part["path"] for part in archive["members"])
            print(f"[失败] {archive['id']}: {error}", file=sys.stderr)

    if failures:
        print(f"共 {len(failures)} 项未就绪。请检查网络、代理或下载清单。", file=sys.stderr)
        return 1
    print("全部第三方模型已按锁文件通过大小与 SHA-256 校验。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
