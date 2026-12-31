"""校验 protocol/v1 目录下所有 JSON Schema 文件本身合法且可正确验证示例负载。"""

from __future__ import annotations

import json
from pathlib import Path

from jsonschema import Draft202012Validator

PROTOCOL_V1_DIR = Path(__file__).resolve().parents[2] / "protocol" / "v1"


def test_all_schema_files_are_valid_json_schema() -> None:
    """确保所有协议 Schema 文件语法正确，不存在非法 JSON Schema 关键字。"""
    schema_files = sorted(PROTOCOL_V1_DIR.glob("*.schema.json"))
    assert len(schema_files) == 5, f"预期 5 个协议文件，实际发现 {len(schema_files)} 个"

    for schema_path in schema_files:
        schema = json.loads(schema_path.read_text(encoding="utf-8"))
        Draft202012Validator.check_schema(schema)


def test_envelope_and_webhook_sample_validation() -> None:
    """验证标准信封与 Webhook 示例能够通过 Schema 校验。"""
    envelope_schema = json.loads((PROTOCOL_V1_DIR / "envelope.schema.json").read_text(encoding="utf-8"))
    webhook_schema = json.loads((PROTOCOL_V1_DIR / "webhook.schema.json").read_text(encoding="utf-8"))

    Draft202012Validator(envelope_schema).validate(
        {
            "v": "1.0",
            "id": "msg_test_001",
            "ts": 1798689600000,
            "type": "call.invite",
            "payload": {"call_id": "call_001"},
        }
    )

    Draft202012Validator(webhook_schema).validate(
        {
            "device_id": "oneplus-ace3",
            "caller_name": "AI 管家",
            "mode": "alarm_wakeup",
            "greeting_text": "早安，该起床啦！",
        }
    )
