# 架构设计概览

## 总体链路

```text
用户偏好 / 官方配对 / 通知白名单
              │
        Android Nexus App
              │  官方 Muse Gadget SDK（BLE 配对 → Noise XX 常驻加密通道）
              ▼
          云端 Muse
  对话、记忆、工具决策、官方语音
```

Nexus 是纯客户端，不运行自建后端，不代理、不录制、不转存官方语音。手机与云端 Muse 之间只有官方通道。

## 官方消息、生成状态与语音

- `MuseChatPresentation` 解析官方 history / live 事件中的文本、选项控件、入站图片与语音引用；`RingChatAndFeedStore` 保存消息和本机展示状态。生成中的 `delta` 只进入临时流式区，最终消息以官方消息 ID 对齐，不用本地时间戳伪造完成顺序。
- `MuseTurnActivityTracker` 只为本机已发送且拿到有效官方回执的消息建立跟踪，并由官方 `MuseTurn` 消费 `agent.status`、工具活动和回复状态。账号内其他会话或后台任务不会被当成当前聊天这一轮；正常轮次不靠超时强行结束，仅在没有可用回执、或官方长时间未进入忙碌也未产出回复时使用有限兜底。断线清空瞬时状态，重连后由新事件重建。
- 用户选图先复制到应用私有待发目录，支持系统照片选择器多选、逐张移除和文字同发；只有确认发送才进入发送队列。官方附件限制在发送前由本机处理，超过限制会明确提示。
- 聊天页的官方语音气泡和 Muse 回复语音共用 `ChatVoicePlayer` 单实例：官方回复音频由云端生成，客户端只缓存收到的音频并调用 Android `MediaPlayer` 播放、暂停、拖动与倍速，不自行合成或改写音色。文字稿来自官方回复字段，并不表示在本机做了 ASR。

## Android 模块边界

- `app`：应用壳与核心能力。包括官方 SDK 控制（`MuseGadgetController`）、常驻前台服务与来电会话（`NexusForegroundService`）、灵动岛、通知监听与白名单转发、设备端声纹锁、偏好与提示词生成。
- `core-media`：官方通话使用的音频路由与 PCM 播放等基础能力。
- `feature-call`：全屏来电界面与通话控制 UI。
- `feature-wakeup`：快捷入口、磁贴与离线唤醒。
- `feature-root`：可选 Root 增强，与无 Root 核心隔离。

## 工具注册与透明化

`MuseToolCatalog` 是工具目录的唯一事实来源。官方 `device.skills` 注册、App 内工具手册、默认给 Muse 的提示词速查均从该目录取值；开源文档 `docs/muse-tools.md` 与其保持一致，并由单元测试校验。新增或修改工具只需改目录定义，再补齐对应执行实现与测试。

## 声纹锁

`OnDeviceVoiceprintEngine` 在本机完成 VAD 与声纹比对。通话时处于官方上行链路：只有匹配的音频片段会发给官方实时语音通道，旁人声音在本机丢弃。声纹锁只作用于官方实时通话上行，与聊天里的云端回复语音播放是两条独立链路。

## 提示词与偏好

`MuseExperienceStore` 只在本机保存用户偏好与提示词手改稿。提示词由模板、偏好与工具速查生成，在 App 内以代码块展示，用户可编辑、复制后自行粘贴到 Muse 对话。Nexus 不会自动写入云端记忆，是否重拨电话也由 Muse 根据用户设定决定，App 不维护重呼状态机。

## 已移除的旧架构

旧版自建 WebSocket 桥接、MCP/Webhook 网关、自定义克隆音色链路及服务端协议目录已随 `core-network`、`core-protocol` 模块一并移除。历史发布物不再代表当前架构。
