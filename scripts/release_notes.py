#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
# Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
"""从 CHANGELOG.md 抽取指定版本的发布说明，版本不存在或为空时返回非零。"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path


def extract_notes(changelog: str, version: str) -> str:
    heading = re.compile(r"^## \[([^\]]+)\]\s+-\s+\d{4}-\d{2}-\d{2}\s*$")
    lines = changelog.splitlines()
    collecting = False
    result: list[str] = []
    for line in lines:
        match = heading.match(line)
        if match:
            if collecting:
                break
            collecting = match.group(1) == version
            continue
        if collecting:
            if line.strip() == "---":
                break
            result.append(line)
    return "\n".join(result).strip()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version", help="不带 v 前缀的版本号，例如 0.7.0-beta")
    parser.add_argument("--changelog", type=Path, default=Path(__file__).resolve().parents[1] / "CHANGELOG.md")
    parser.add_argument("--output", type=Path, help="写入文件；缺省输出到标准输出")
    args = parser.parse_args()
    text = extract_notes(args.changelog.read_text(encoding="utf-8"), args.version)
    if not text:
        print(f"CHANGELOG 中没有版本 {args.version} 的条目", file=sys.stderr)
        return 1
    if args.output:
        args.output.write_text(text + "\n", encoding="utf-8", newline="\n")
    else:
        print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
