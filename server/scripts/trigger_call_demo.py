"""P0 联调脚本：模拟上游 Muse 定时任务，发送带 HMAC 签名的主动来电请求。

用法示例：
    python scripts/trigger_call_demo.py --device-id oneplus-ace3 --caller-name 念念 --mode alarm_wakeup
"""

from __future__ import annotations

import argparse
import http.client
import json
import os
import time

from app.gateway.security import compute_webhook_signature


def main() -> None:
    parser = argparse.ArgumentParser(description="向 RingAgent 桥接服务发送一次 P0 测试来电")
    parser.add_argument("--host", default="127.0.0.1", help="服务端主机地址")
    parser.add_argument("--port", type=int, default=8000, help="服务端端口")
    parser.add_argument("--device-id", default="oneplus-ace3", help="目标手机设备 ID")
    parser.add_argument("--caller-name", default="念念", help="来电显示名称")
    parser.add_argument("--mode", choices=["normal", "alarm_wakeup"], default="normal", help="来电模式")
    parser.add_argument("--greeting", default="灵响 P0 链路测试来电已接通！", help="开场提示文案")
    parser.add_argument(
        "--secret",
        default=os.getenv("WEBHOOK_SECRET", "dev-webhook-secret-change-me"),
        help="Webhook HMAC 密钥（默认读取环境变量 WEBHOOK_SECRET）",
    )
    args = parser.parse_args()

    payload = {
        "device_id": args.device_id,
        "caller_name": args.caller_name,
        "mode": args.mode,
        "greeting_text": args.greeting,
    }
    raw_body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    ts = str(int(time.time()))
    sig = compute_webhook_signature(args.secret, ts, raw_body)

    conn = http.client.HTTPConnection(args.host, args.port, timeout=10)
    conn.request(
        "POST",
        "/api/v1/trigger/call",
        body=raw_body,
        headers={
            "Content-Type": "application/json",
            "X-OBC-Timestamp": ts,
            "X-OBC-Signature": sig,
        },
    )
    resp = conn.getresponse()
    body = resp.read().decode("utf-8", errors="replace")
    print(f"HTTP {resp.status}: {body}")


if __name__ == "__main__":
    main()
