"""网关安全校验模块：负责上游 Webhook 的 HMAC-SHA256 验签与设备令牌校验。

签名规则：
    客户端计算 HMAC_SHA256(key=WEBHOOK_SECRET, msg=f"{timestamp}.{raw_body}")，
    并在请求头中携带：
        X-OBC-Timestamp: Unix 秒级时间戳字符串
        X-OBC-Signature: sha256=<十六进制摘要>
"""

from __future__ import annotations

import hashlib
import hmac
import time


def compute_webhook_signature(secret: str, timestamp: str, raw_body: bytes) -> str:
    """根据密钥、时间戳和原始请求体字节流计算标准签名字符串。"""
    signing_input = f"{timestamp}.".encode("utf-8") + raw_body
    digest = hmac.new(secret.encode("utf-8"), signing_input, hashlib.sha256).hexdigest()
    return f"sha256={digest}"


def verify_webhook_signature(
    *,
    secret: str,
    timestamp_header: str | None,
    signature_header: str | None,
    raw_body: bytes,
    max_skew_sec: int = 300,
    now_ts: float | None = None,
) -> tuple[bool, str]:
    """校验 Webhook 请求签名与时间戳窗口，防止伪造请求与重放攻击。

    返回 (是否通过, 失败原因或 'ok')。
    """
    if not timestamp_header or not signature_header:
        return False, "缺少签名请求头 X-OBC-Timestamp 或 X-OBC-Signature"

    try:
        req_ts = int(timestamp_header)
    except ValueError:
        return False, "X-OBC-Timestamp 必须为整数 Unix 秒级时间戳"

    current = int(time.time()) if now_ts is None else int(now_ts)
    if abs(current - req_ts) > max_skew_sec:
        return False, "请求时间戳超出允许窗口，疑似过期或重放请求"

    expected = compute_webhook_signature(secret, timestamp_header, raw_body)
    # 使用常量时间比较，避免时序侧信道攻击
    if not hmac.compare_digest(expected, signature_header.strip()):
        return False, "HMAC 签名校验失败"

    return True, "ok"


def verify_device_token(token: str, allowed_tokens: set[str]) -> bool:
    """使用常量时间比较校验设备接入令牌是否合法。"""
    if not token or not allowed_tokens:
        return False
    return any(hmac.compare_digest(token, allowed) for allowed in allowed_tokens)
