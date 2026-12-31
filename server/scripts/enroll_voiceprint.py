"""离线声纹录入与状态检查脚本（基于 sherpa-onnx 3D-Speaker CAM++）。

用法示例（在 server/ 目录下运行）：
  python scripts/enroll_voiceprint.py --status
  python scripts/enroll_voiceprint.py --clear
  python scripts/enroll_voiceprint.py voice1.wav voice2.wav voice3.wav
"""

from __future__ import annotations

import argparse
from pathlib import Path
import sys

SERVER_DIR = Path(__file__).resolve().parent.parent
if str(SERVER_DIR) not in sys.path:
    sys.path.insert(0, str(SERVER_DIR))

from app.adapters.voice.pipeline.speaker import SherpaSpeakerVerifier, read_wav_pcm16_16k
from app.config import get_settings


def main() -> int:
    parser = argparse.ArgumentParser(description="灵响 RingAgent 主人声纹离线录入工具")
    parser.add_argument("wav_files", nargs="*", help="16kHz 单声道 16-bit WAV 语音文件路径（建议 3~5 条）")
    parser.add_argument("--status", action="store_true", help="仅查看当前模型与已录入声纹状态")
    parser.add_argument("--clear", action="store_true", help="清空已保存的主人声纹")
    parser.add_argument("--append", action="store_true", help="在现有声纹上追加样本（默认会先清空重录）")
    args = parser.parse_args()

    settings = get_settings()
    verifier = SherpaSpeakerVerifier(
        model_path=settings.resolve_server_path(settings.voiceprint_model_path),
        profile_path=settings.resolve_server_path(settings.voiceprint_profile_path),
        default_threshold=settings.voiceprint_threshold,
    )

    if args.status:
        print(f"模型就绪: {verifier.is_ready} ({verifier.load_error or 'OK'})")
        print(f"声纹文件: {verifier.profile_path}")
        print(f"已录入样本数: {verifier.enrolled_count}")
        return 0

    if args.clear:
        verifier.clear_enrollment()
        print("已清空本地保存的主人声纹。")
        return 0

    if not verifier.is_ready:
        print(f"[错误] {verifier.load_error}")
        return 1

    if not args.wav_files:
        parser.print_help()
        return 1

    if not args.append:
        verifier.clear_enrollment()

    for raw_path in args.wav_files:
        wav_path = Path(raw_path).resolve()
        pcm_bytes = read_wav_pcm16_16k(wav_path)
        count = verifier.enroll_pcm(pcm_bytes)
        print(f"[已录入] {wav_path.name} -> 当前累计样本数: {count}")

    print(f"声纹录入完成，已保存至：{verifier.profile_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
