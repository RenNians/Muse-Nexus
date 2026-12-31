"""灵响 RingAgent Android 客户端一键编译脚本（跨终端编码安全版）。

使用 Python 3 替代 PowerShell 5.1 承载核心构建逻辑，彻底规避 Windows PowerShell 5.1
读取无 BOM UTF-8 脚本时因 GBK 解码导致的中文引号解析崩溃问题。

用法：
    python scripts/build_android.py            # 仅编译 Debug APK
    python scripts/build_android.py --install  # 编译并通过 ADB 安装到手机
    python scripts/build_android.py --clean    # 清理缓存后重新编译
"""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path


def resolve_java_home() -> Path | None:
    """自动探测 JDK 17+（优先环境变量，其次扫描 Android Studio 内置 JBR）。"""
    env_java = os.environ.get("JAVA_HOME")
    if env_java and (Path(env_java) / "bin" / "java.exe").is_file():
        return Path(env_java)

    local_app_data = os.environ.get("LOCALAPPDATA", "")
    candidates = [
        Path(r"D:\jdk-21"),
        Path(r"C:\Program Files\Android\Android Studio\jbr"),
        Path(r"D:\Android\Android Studio\jbr"),
        Path(local_app_data) / "Programs" / "Android Studio" / "jbr",
    ]
    for path in candidates:
        if (path / "bin" / "java.exe").is_file():
            return path

    java_exe = shutil.which("java")
    if java_exe:
        return Path(java_exe).resolve().parent.parent
    return None


def resolve_android_sdk(android_dir: Path | None = None) -> Path | None:
    """自动探测本机 Android SDK 根目录（环境变量 -> local.properties -> 常见安装路径）。"""
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = os.environ.get(key)
        if val and Path(val).is_dir():
            return Path(val)

    if android_dir is not None:
        local_props = android_dir / "local.properties"
        if local_props.is_file():
            for line in local_props.read_text(encoding="utf-8", errors="ignore").splitlines():
                if line.strip().startswith("sdk.dir="):
                    raw = line.split("=", 1)[1].strip()
                    unescaped = raw.replace("\\\\", "\\").replace("\\:", ":")
                    if Path(unescaped).is_dir():
                        return Path(unescaped)

    local_app_data = os.environ.get("LOCALAPPDATA", "")
    user_profile = os.environ.get("USERPROFILE", "")
    candidates = [
        Path(local_app_data) / "Android" / "Sdk",
        Path(user_profile) / "AppData" / "Local" / "Android" / "Sdk",
        Path(r"C:\Users\Admin\AppData\Local\Android\Sdk"),
        Path(r"D:\Android\Sdk"),
        Path(r"C:\Android\Sdk"),
    ]
    for path in candidates:
        if path.is_dir():
            return path
    return None


def resolve_local_gradle() -> str | None:
    """自动查找可用的 Gradle（优先 PATH，其次扫描本机 ~/.gradle 缓存与常见安装目录）。"""
    global_gradle = shutil.which("gradle")
    if global_gradle:
        return global_gradle

    user_home = Path.home()
    search_roots = [
        user_home / ".gradle" / "wrapper" / "dists",
        Path(r"C:\Gradle"),
        Path(r"D:\Gradle"),
    ]
    found: list[Path] = []
    for root in search_roots:
        if not root.is_dir():
            continue
        for bat in root.rglob("gradle.bat"):
            if bat.parent.name.lower() == "bin":
                found.append(bat)

    if not found:
        return None

    # 优先选 8.x 及以上版本，避免旧版 Gradle 7.x 与 AGP 8.7 冲突
    preferred = [p for p in found if "gradle-8." in str(p) or "gradle-9." in str(p)]
    candidates = preferred if preferred else found
    candidates.sort(key=lambda p: str(p), reverse=True)
    return str(candidates[0])


def run_cmd(cmd: list[str], cwd: Path, env: dict[str, str]) -> int:
    """实时输出子进程日志并返回退出码。"""
    print(f"[执行] {' '.join(cmd)}")
    proc = subprocess.run(cmd, cwd=str(cwd), env=env)
    return proc.returncode


def main() -> int:
    parser = argparse.ArgumentParser(description="灵响 RingAgent Android 一键编译脚本")
    parser.add_argument("--install", "-i", action="store_true", help="编译成功后通过 ADB 覆盖安装到手机")
    parser.add_argument("--clean", "-c", action="store_true", help="编译前先执行 clean 清理缓存")
    args = parser.parse_args()

    repo_root = Path(__file__).resolve().parent.parent
    android_dir = repo_root / "android"
    dist_dir = repo_root / "dist"

    print("=== 灵响 RingAgent · Android 一键编译 ===")
    if not android_dir.is_dir():
        print(f"[错误] 未找到 android 目录：{android_dir}")
        return 1

    # 1. 探测 JDK
    java_home = resolve_java_home()
    if java_home is None:
        print("[错误] 未检测到 JDK 17+，也未找到 Android Studio 内置 JBR。")
        print("请先安装 JDK 17 或 Android Studio 后重试。")
        return 1

    # 2. 探测 Android SDK 并生成 android/local.properties
    sdk_dir = resolve_android_sdk(android_dir)
    if sdk_dir is None:
        print("[错误] 未检测到 Android SDK。")
        print("请先用 Android Studio 安装 Android SDK，或设置环境变量 ANDROID_HOME。")
        return 1

    env = os.environ.copy()
    env["JAVA_HOME"] = str(java_home)
    env["ANDROID_HOME"] = str(sdk_dir)
    env["PATH"] = f"{java_home / 'bin'}{os.pathsep}{env.get('PATH', '')}"

    print(f"[环境] JAVA_HOME    = {java_home}")
    print(f"[环境] ANDROID_HOME = {sdk_dir}")

    escaped_sdk = str(sdk_dir).replace("\\", "\\\\").replace(":", "\\:")
    (android_dir / "local.properties").write_text(f"sdk.dir={escaped_sdk}\n", encoding="ascii")
    print("[配置] 已更新 android/local.properties")

    # 3. 确定 Gradle 执行器（优先 gradlew.bat，其次全局或本机 ~/.gradle 缓存）
    gradlew_bat = android_dir / "gradlew.bat"
    wrapper_jar = android_dir / "gradle" / "wrapper" / "gradle-wrapper.jar"
    gradle_exe = resolve_local_gradle()

    if not gradlew_bat.is_file():
        if not gradle_exe:
            print("[错误] 当前仓库尚无 gradlew.bat，且本机未检测到 Gradle（含 ~/.gradle 缓存）。")
            print("解决方式（二选一）：")
            print("  1) 用 Android Studio 打开 D:\\项目\\Muse实时通讯\\android 同步一次（最省事，会自动下载 Gradle）；")
            print("  2) 从 Gradle 官网下载 gradle-8.10.2-bin.zip 解压到 C:\\Gradle 后重新运行本脚本。")
            return 1
        print(f"[环境] 检测到本机 Gradle = {gradle_exe}")
        if not wrapper_jar.is_file():
            print("[初始化] 首次编译，正在使用本机已有 Gradle 自动生成 Wrapper...")
            code = run_cmd([gradle_exe, "wrapper"], android_dir, env)
            if code != 0:
                print(f"[警告] 自动生成 Wrapper 返回退出码 {code}，将直接使用本机 Gradle 继续编译。")

    tasks = (["clean"] if args.clean else []) + [":app:assembleDebug"]
    builder = str(gradlew_bat) if gradlew_bat.is_file() else str(gradle_exe)
    code = run_cmd([builder, *tasks], android_dir, env)
    if code != 0:
        print(f"[失败] Gradle 编译失败，退出码：{code}")
        return code

    # 4. 拷贝产出的 APK 到 dist/ 目录
    apk_src = android_dir / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
    if not apk_src.is_file():
        print(f"[错误] 编译显示成功，但未在预期路径找到 APK：{apk_src}")
        return 1

    dist_dir.mkdir(parents=True, exist_ok=True)
    apk_dst = dist_dir / "RingAgent-P0-debug.apk"
    shutil.copy2(apk_src, apk_dst)
    print(f"\n[成功] APK 已生成：{apk_dst}")

    # 5. 可选：通过 ADB 自动覆盖安装到手机
    if args.install:
        adb_exe = sdk_dir / "platform-tools" / "adb.exe"
        adb_cmd = str(adb_exe) if adb_exe.is_file() else shutil.which("adb")
        if not adb_cmd:
            print("[提示] 未找到 adb，请手动把 APK 发到手机安装。")
            return 0
        print("[安装] 正在通过 ADB 覆盖安装到已连接手机...")
        install_code = run_cmd([adb_cmd, "install", "-r", str(apk_dst)], repo_root, env)
        if install_code == 0:
            print("[完成] 已成功安装到手机！")
        else:
            print("[提示] ADB 安装未成功，请确认手机已开启 USB 调试并授权电脑。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
