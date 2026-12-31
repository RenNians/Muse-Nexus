#!/usr/bin/env bash
# 灵响 RingAgent Bridge 一键傻瓜式部署脚本（Ubuntu / Debian Linux）
#
# 功能：
# 1. 自动创建隔离 Python 虚拟环境并安装服务端依赖；
# 2. 首次部署自动生成 3 套独立的 32 字节强随机密钥（MCP / Webhook / 设备令牌），权限锁定 600；
# 3. 默认仅监听 127.0.0.1（不裸奔公网端口），通过 systemd 守护进程开机自启、崩溃自动拉起；
# 4. 可选传入 --tunnel-token，为无公网 IP 主机一键配置 Cloudflare Tunnel。
#
# 用法示例：
#   bash scripts/install-server.sh --port 8765 --domain ring.lanyuapi.live

set -euo pipefail

APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER_DIR="${APP_DIR}/server"
VENV_DIR="${SERVER_DIR}/.venv"
ENV_FILE="${SERVER_DIR}/.env"
SERVICE_NAME="ringagent-bridge"
LISTEN_PORT="8765"
PUBLIC_DOMAIN=""
TUNNEL_TOKEN=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --port) LISTEN_PORT="$2"; shift 2 ;;
    --domain) PUBLIC_DOMAIN="$2"; shift 2 ;;
    --tunnel-token) TUNNEL_TOKEN="$2"; shift 2 ;;
    *) echo "[错误] 未知参数：$1"; exit 1 ;;
  esac
done

echo "=== 灵响 RingAgent · 服务端一键部署 ==="
echo "[路径] ${SERVER_DIR}"
echo "[监听] 127.0.0.1:${LISTEN_PORT}"

# 1. 确保 python3-venv 可用并建立独立虚拟环境
if ! python3 -m venv --help >/dev/null 2>&1; then
  echo "[安装] 正在补齐 python3-venv..."
  apt-get update -qq && apt-get install -y -qq python3-venv
fi

if [[ ! -d "${VENV_DIR}" ]]; then
  echo "[环境] 创建 Python 虚拟环境..."
  python3 -m venv "${VENV_DIR}"
fi

echo "[依赖] 安装/更新 ringagent-bridge..."
"${VENV_DIR}/bin/pip" install -q --upgrade pip
"${VENV_DIR}/bin/pip" install -q -e "${SERVER_DIR}"

# 2. 首次部署自动生成强随机安全密钥（已存在 .env 则保留不覆盖）
mkdir -p "${SERVER_DIR}/data"
if [[ ! -f "${ENV_FILE}" ]]; then
  echo "[安全] 生成首次 .env 配置与 3 套独立强随机密钥..."
  WEBHOOK_SEC="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
  MCP_TOK="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
  DEV_TOK="$(python3 -c 'import secrets; print(secrets.token_urlsafe(24))')"

  cat > "${ENV_FILE}" <<EOF
# 灵响 RingAgent 生产配置（由 install-server.sh 自动生成，权限 600）
APP_NAME=RingAgent Bridge
APP_HOST=127.0.0.1
APP_PORT=${LISTEN_PORT}
ENABLE_API_DOCS=false

# 三套完全独立的强随机密钥（切勿泄露）
WEBHOOK_SECRET=${WEBHOOK_SEC}
WEBHOOK_MAX_SKEW_SEC=300
MCP_BEARER_TOKEN=${MCP_TOK}
DEVICE_TOKENS=${DEV_TOK}
HEARTBEAT_TIMEOUT_SEC=60

# 语音引擎与主脑策略（默认 muse_link 防夺舍；未配主脑地址时绝不静默切裸模型）
VOICE_ADAPTER=pipeline
LLM_PROVIDER=muse_link
MUSE_LINK_MODE=mcp_http
MUSE_BRIDGE_URL=
MUSE_BRIDGE_TOKEN=
MUSE_CHAT_ID=
MUSE_TOOL_NAME=muse_chat_ask

# 阿里云百炼语音（ASR / 自定义音色 TTS；填写后即可启用自定义音色链路）
DASHSCOPE_API_KEY=
DASHSCOPE_WS_URL=
ASR_PROVIDER=dashscope
DASHSCOPE_ASR_URL=
ASR_MODEL=qwen-audio-4-asr
TTS_PROVIDER=dashscope
TTS_MODEL=qwen-audio-4-tts
TTS_VOICE=longanhuan_v4

# 声纹锁默认由安卓手机本地端侧执行，服务端保持关闭省资源降延迟
VAD_PROVIDER=energy
VAD_ENERGY_THRESHOLD=120
VAD_SILENCE_MS=700
VAD_BARGE_IN_FRAMES=3
VOICEPRINT_ENABLED=false

# P2 可靠来电与历史持久化
CALL_HISTORY_PATH=data/call_history.json
OFFLINE_QUEUE_TTL_SEC=300
ALARM_MAX_RETRIES=3
ALARM_RETRY_DELAY_SEC=30
EOF
  chmod 600 "${ENV_FILE}"
else
  chmod 600 "${ENV_FILE}"
  echo "[配置] 检测到已有 ${ENV_FILE}，保持原密钥与配置不变。"
fi

# 3. 安装并启动 systemd 守护进程
cat > "/etc/systemd/system/${SERVICE_NAME}.service" <<EOF
[Unit]
Description=RingAgent Bridge Service (Personal AI Call & Butler Gateway)
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
WorkingDirectory=${SERVER_DIR}
EnvironmentFile=${ENV_FILE}
ExecStart=${VENV_DIR}/bin/uvicorn app.main:app --host 127.0.0.1 --port ${LISTEN_PORT} --proxy-headers --forwarded-allow-ips='127.0.0.1'
Restart=always
RestartSec=3
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable "${SERVICE_NAME}" >/dev/null 2>&1
systemctl restart "${SERVICE_NAME}"

# 4. 可选：无公网 IP 主机一键配置独立 cloudflared 隧道
if [[ -n "${TUNNEL_TOKEN}" ]]; then
  if ! command -v cloudflared >/dev/null 2>&1; then
    echo "[隧道] 未检测到 cloudflared，正在自动安装..."
    curl -fsSL https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64 -o /usr/local/bin/cloudflared
    chmod +x /usr/local/bin/cloudflared
  fi
  cloudflared service install "${TUNNEL_TOKEN}" >/dev/null 2>&1 || true
  systemctl enable --now cloudflared >/dev/null 2>&1 || true
fi

# 5. 本机健康探活验证
sleep 1.5
HEALTH_OUT="$(curl -fsS "http://127.0.0.1:${LISTEN_PORT}/health")"
echo "[探活] ${HEALTH_OUT}"
echo ""
echo "=== 部署成功！ ==="
if [[ -n "${PUBLIC_DOMAIN}" ]]; then
  echo "公网健康检查：https://${PUBLIC_DOMAIN}/health"
  echo "Muse MCP 端点：https://${PUBLIC_DOMAIN}/mcp"
  echo "手机 WSS 地址：wss://${PUBLIC_DOMAIN}/ws/v1/device"
fi
echo "密钥文件位置：${ENV_FILE}（权限 600，仅 root 可读）"
