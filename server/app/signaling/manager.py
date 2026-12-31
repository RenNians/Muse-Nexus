"""设备长连接池与可靠呼叫会话调度管理器（P2 可靠来电引擎）。

负责：
1. 维护在线设备的 WebSocket 连接与能力声明，处理同设备重连时的旧连接优雅替换；
2. 调度主动来电（call.invite）并追踪每台设备的活跃呼叫与振铃超时；
3. 离线待呼队列：设备暂时离线时缓存呼叫请求，手机重连鉴权后立刻自动补拨；
4. alarm_wakeup 防赖床重呼：闹钟来电超时未接或被拒接后，按间隔自动重拨直到用户真正接听；
5. 联动 CallHistoryStore 持久化每通电话的接听结果、时长与完整对话字幕。
"""

from __future__ import annotations

import asyncio
from dataclasses import dataclass, field
import time
from typing import Any
import uuid

from fastapi import WebSocket

from app.protocol.models import (
    AuthHelloPayload,
    CallInvitePayload,
    CallMode,
    Envelope,
    EventType,
    FileOfferPayload,
)
from app.signaling.history import CallHistoryStore
from app.signaling.state_machine import CallSession, CallState, InvalidCallTransitionError


class DeviceOfflineError(RuntimeError):
    """目标设备当前未在线。"""


class DeviceBusyError(RuntimeError):
    """目标设备当前已有正在振铃或进行中的通话。"""


@dataclass
class ConnectedDevice:
    """单个在线设备的运行时元数据。"""

    device_id: str
    device_name: str
    platform: str
    capabilities: list[str]
    websocket: WebSocket
    connected_at: float = field(default_factory=time.time)
    last_seen_at: float = field(default_factory=time.time)
    active_call_id: str | None = None


@dataclass
class PendingCallRequest:
    """离线待呼队列中的单条待补拨来电请求。"""

    queue_id: str
    device_id: str  # 指定设备 ID，或 "*" 表示任意下一台上线设备
    caller_name: str
    mode: CallMode
    caller_avatar: str | None = None
    greeting_text: str | None = None
    persona_prompt: str | None = None
    memory_summary: str | None = None
    timeout_sec: int = 45
    retry_attempt: int = 0
    enqueued_at: float = field(default_factory=time.time)
    expires_at: float = field(default_factory=lambda: time.time() + 300.0)

    def to_dict(self) -> dict[str, Any]:
        return {
            "queue_id": self.queue_id,
            "device_id": self.device_id,
            "caller_name": self.caller_name,
            "mode": self.mode.value,
            "greeting_text": self.greeting_text,
            "retry_attempt": self.retry_attempt,
            "expires_in_sec": max(0, int(self.expires_at - time.time())),
        }


class SignalingManager:
    """可靠信令连接与呼叫调度管理器（含离线待呼队列、闹钟重呼与通话记录持久化）。"""

    def __init__(
        self,
        *,
        history_store: CallHistoryStore | None = None,
        offline_queue_ttl_sec: int = 300,
        alarm_max_retries: int = 3,
        alarm_retry_delay_sec: float = 30.0,
    ) -> None:
        self._devices: dict[str, ConnectedDevice] = {}
        self._calls: dict[str, CallSession] = {}
        self._pending_queue: list[PendingCallRequest] = []
        self._ring_timeout_tasks: dict[str, asyncio.Task[None]] = {}
        self._alarm_retry_tasks: dict[str, asyncio.Task[None]] = {}
        self._history = history_store or CallHistoryStore(storage_path=None)
        self._offline_queue_ttl_sec = max(30, offline_queue_ttl_sec)
        self._alarm_max_retries = max(0, alarm_max_retries)
        self._alarm_retry_delay_sec = max(0.02, float(alarm_retry_delay_sec))
        self._lock = asyncio.Lock()

    @property
    def history_store(self) -> CallHistoryStore:
        return self._history

    async def register_device(self, ws: WebSocket, hello: AuthHelloPayload) -> ConnectedDevice:
        """注册已通过令牌校验的设备；若同 device_id 存在旧连接，先安全关闭旧连接。"""
        old_ws: WebSocket | None = None
        async with self._lock:
            existing = self._devices.get(hello.device_id)
            if existing is not None and existing.websocket is not ws:
                old_ws = existing.websocket
                self._end_active_call_locked(existing, reason="device_reconnected")

            device = ConnectedDevice(
                device_id=hello.device_id,
                device_name=hello.device_name,
                platform=hello.platform,
                capabilities=list(hello.capabilities),
                websocket=ws,
            )
            self._devices[hello.device_id] = device

        if old_ws is not None:
            try:
                await old_ws.close(code=4001, reason="Replaced by newer connection")
            except Exception:
                pass
        return device

    async def unregister_device(self, device_id: str, ws: WebSocket) -> None:
        """设备断开时清理注册表，并自动终止其名下未结束的通话。"""
        async with self._lock:
            current = self._devices.get(device_id)
            if current is None or current.websocket is not ws:
                return
            self._end_active_call_locked(current, reason="device_disconnected")
            del self._devices[device_id]

    async def touch_heartbeat(self, device_id: str) -> None:
        """刷新设备最近一次心跳或通信时间。"""
        async with self._lock:
            device = self._devices.get(device_id)
            if device is not None:
                device.last_seen_at = time.time()

    async def list_devices(self) -> list[dict[str, Any]]:
        """返回当前在线设备的脱敏状态摘要（不含任何令牌）。"""
        async with self._lock:
            return [
                {
                    "device_id": d.device_id,
                    "device_name": d.device_name,
                    "platform": d.platform,
                    "capabilities": d.capabilities,
                    "connected_at": d.connected_at,
                    "last_seen_at": d.last_seen_at,
                    "active_call_id": d.active_call_id,
                }
                for d in self._devices.values()
            ]

    async def list_pending_calls(self, *, device_id: str | None = None) -> list[dict[str, Any]]:
        """返回尚未过期的离线待呼队列摘要。"""
        async with self._lock:
            self._prune_expired_pending_locked()
            return [
                item.to_dict()
                for item in self._pending_queue
                if not device_id or item.device_id in (device_id, "*")
            ]

    async def list_call_history(
        self,
        *,
        limit: int = 10,
        device_id: str | None = None,
        include_transcript: bool = True,
    ) -> list[dict[str, Any]]:
        """按时间倒序返回近期通话记录与字幕。"""
        async with self._lock:
            return self._history.list_recent(
                limit=limit,
                device_id=device_id,
                include_transcript=include_transcript,
            )

    async def record_transcript(self, call_id: str, role: str, text: str) -> None:
        """持久化一条通话实时字幕，供历史回顾与云端大脑查询。"""
        async with self._lock:
            self._history.append_transcript(call_id, role, text)

    async def enqueue_offline_call(
        self,
        *,
        device_id: str,
        caller_name: str,
        mode: CallMode = CallMode.NORMAL,
        caller_avatar: str | None = None,
        greeting_text: str | None = None,
        persona_prompt: str | None = None,
        memory_summary: str | None = None,
        timeout_sec: int = 45,
        retry_attempt: int = 0,
    ) -> PendingCallRequest:
        """将暂时无法送达的来电写入离线待呼队列，待目标设备重连后自动补拨。"""
        resolved_mode = mode if isinstance(mode, CallMode) else CallMode(mode)
        now = time.time()
        item = PendingCallRequest(
            queue_id=f"q_{uuid.uuid4().hex[:10]}",
            device_id=device_id or "*",
            caller_name=caller_name,
            mode=resolved_mode,
            caller_avatar=caller_avatar,
            greeting_text=greeting_text,
            persona_prompt=persona_prompt,
            memory_summary=memory_summary,
            timeout_sec=timeout_sec,
            retry_attempt=retry_attempt,
            enqueued_at=now,
            expires_at=now + self._offline_queue_ttl_sec,
        )
        async with self._lock:
            self._prune_expired_pending_locked()
            self._pending_queue.append(item)
            if len(self._pending_queue) > 20:
                self._pending_queue = self._pending_queue[-20:]
        print(
            f"[RingAgent][离线队列] 设备 {item.device_id} 当前离线，"
            f"已入队待补拨 (queue_id={item.queue_id}, 有效期={self._offline_queue_ttl_sec}s)"
        )
        return item

    async def dispatch_or_queue_call(
        self,
        *,
        device_id: str,
        caller_name: str,
        mode: CallMode = CallMode.NORMAL,
        caller_avatar: str | None = None,
        greeting_text: str | None = None,
        persona_prompt: str | None = None,
        memory_summary: str | None = None,
        timeout_sec: int = 45,
        queue_if_offline: bool = True,
    ) -> tuple[CallSession | None, PendingCallRequest | None]:
        """优先立即拨号；若设备离线且允许排队，则自动进入离线待呼队列。"""
        try:
            session = await self.start_call(
                device_id=device_id,
                caller_name=caller_name,
                mode=mode,
                caller_avatar=caller_avatar,
                greeting_text=greeting_text,
                persona_prompt=persona_prompt,
                memory_summary=memory_summary,
                timeout_sec=timeout_sec,
            )
            return session, None
        except DeviceOfflineError:
            if not queue_if_offline:
                raise
            queued = await self.enqueue_offline_call(
                device_id=device_id,
                caller_name=caller_name,
                mode=mode,
                caller_avatar=caller_avatar,
                greeting_text=greeting_text,
                persona_prompt=persona_prompt,
                memory_summary=memory_summary,
                timeout_sec=timeout_sec,
            )
            return None, queued

    async def flush_pending_calls(self, device_id: str) -> CallSession | None:
        """设备完成上线鉴权后，取出匹配的最早一条未过期离线来电并立刻补拨。"""
        pending: PendingCallRequest | None = None
        async with self._lock:
            self._prune_expired_pending_locked()
            device = self._devices.get(device_id)
            if device is None or device.active_call_id is not None:
                return None
            for idx, item in enumerate(self._pending_queue):
                if item.device_id in (device_id, "*"):
                    pending = self._pending_queue.pop(idx)
                    break

        if pending is None:
            return None

        print(f"[RingAgent][离线补拨] 设备 {device_id} 已重连，立刻补拨离线来电 (queue_id={pending.queue_id})")
        try:
            return await self.start_call(
                device_id=device_id,
                caller_name=pending.caller_name,
                mode=pending.mode,
                caller_avatar=pending.caller_avatar,
                greeting_text=pending.greeting_text,
                persona_prompt=pending.persona_prompt,
                memory_summary=pending.memory_summary,
                timeout_sec=pending.timeout_sec,
                retry_attempt=pending.retry_attempt,
            )
        except (DeviceOfflineError, DeviceBusyError):
            # 极罕见竞态：刚发包又断线，重新放回队头
            async with self._lock:
                self._pending_queue.insert(0, pending)
            return None

    async def start_call(
        self,
        *,
        device_id: str,
        caller_name: str,
        mode: CallMode = CallMode.NORMAL,
        caller_avatar: str | None = None,
        greeting_text: str | None = None,
        persona_prompt: str | None = None,
        memory_summary: str | None = None,
        timeout_sec: int = 45,
        retry_attempt: int = 0,
    ) -> CallSession:
        """向指定在线设备发起主动来电，创建呼叫会话、记录历史并下发 call.invite。"""
        resolved_mode = mode if isinstance(mode, CallMode) else CallMode(mode)
        call_id = f"call_{uuid.uuid4().hex[:12]}"
        async with self._lock:
            device = self._devices.get(device_id)
            if device is None:
                raise DeviceOfflineError(f"设备 {device_id} 当前未在线")
            if device.active_call_id is not None:
                raise DeviceBusyError(
                    f"设备 {device_id} 当前正忙（活跃通话：{device.active_call_id}）"
                )

            # 发起新来电前取消该设备可能残留的旧闹钟重试定时器
            self._cancel_alarm_retry_locked(device_id)

            session = CallSession(
                call_id=call_id,
                device_id=device_id,
                caller_name=caller_name,
                mode=resolved_mode,
                greeting_text=greeting_text,
                persona_prompt=persona_prompt,
                memory_summary=memory_summary,
                caller_avatar=caller_avatar,
                timeout_sec=timeout_sec,
                retry_attempt=retry_attempt,
            )
            self._calls[call_id] = session
            device.active_call_id = call_id
            target_ws = device.websocket
            self._history.record_call_started(
                call_id=call_id,
                device_id=device_id,
                caller_name=caller_name,
                mode=resolved_mode.value,
                greeting_text=greeting_text,
                memory_summary=memory_summary,
                retry_attempt=retry_attempt,
            )

        invite_payload = CallInvitePayload(
            call_id=call_id,
            caller_name=caller_name,
            caller_avatar=caller_avatar,
            mode=resolved_mode,
            greeting_text=greeting_text,
            timeout_sec=timeout_sec,
        )
        envelope = Envelope(
            type=EventType.CALL_INVITE,
            payload=invite_payload.model_dump(),
        )
        try:
            await target_ws.send_json(envelope.model_dump())
        except Exception:
            await self.end_call(call_id, reason="invite_send_failed", notify_device=False)
            raise DeviceOfflineError(f"向设备 {device_id} 推送来电失败，连接已断开")

        # 启动振铃超时看门狗：超过 timeout_sec 未接听自动判未接（并按需触发闹钟重呼）
        self._schedule_ring_timeout(call_id, timeout_sec)
        return session

    async def accept_call(self, device_id: str, call_id: str) -> CallSession:
        """设备确认接听，将呼叫状态从 RINGING 推进到 ACTIVE。"""
        async with self._lock:
            session = self._get_owned_session_locked(device_id, call_id)
            session.transition_to(CallState.ACTIVE)
            self._cancel_ring_timeout_locked(call_id)
            self._cancel_alarm_retry_locked(device_id)
            self._history.record_call_answered(call_id)
            return session

    async def end_call(
        self,
        call_id: str,
        *,
        reason: str = "normal_hangup",
        device_id: str | None = None,
        notify_device: bool = True,
    ) -> CallSession:
        """结束指定通话（支持设备主动挂断/拒接、超时或服务端强制挂断）。"""
        target_ws: WebSocket | None = None
        should_schedule_alarm_retry = False
        async with self._lock:
            session = self._calls.get(call_id)
            if session is None:
                raise KeyError(f"未找到呼叫会话 {call_id}")
            if device_id is not None and session.device_id != device_id:
                raise PermissionError(f"设备 {device_id} 无权操作呼叫 {call_id}")

            was_ended = session.state == CallState.ENDED
            if not was_ended:
                session.transition_to(CallState.ENDED, reason=reason)
                self._cancel_ring_timeout_locked(call_id)
                self._history.record_call_ended(
                    call_id,
                    was_answered=session.answered_at is not None,
                    end_reason=reason,
                )

                # alarm_wakeup 模式在未接听（超时或拒接）且未超最大重试次数时，自动安排防赖床重呼
                if (
                    session.mode == CallMode.ALARM_WAKEUP
                    and session.answered_at is None
                    and reason in ("ring_timeout", "user_rejected")
                    and session.retry_attempt < self._alarm_max_retries
                ):
                    should_schedule_alarm_retry = True

            device = self._devices.get(session.device_id)
            if device is not None and device.active_call_id == call_id:
                device.active_call_id = None
                if notify_device:
                    target_ws = device.websocket

        if target_ws is not None:
            end_env = Envelope(
                type=EventType.CALL_END,
                payload={"call_id": call_id, "reason": reason},
            )
            try:
                await target_ws.send_json(end_env.model_dump())
            except Exception:
                pass

        if should_schedule_alarm_retry:
            self._schedule_alarm_retry(session)

        return session

    async def send_file_offer(
        self,
        *,
        device_id: str,
        file_name: str,
        url: str | None = None,
        content_b64: str | None = None,
        mime_type: str = "application/octet-stream",
        size_bytes: int = 0,
        caption: str | None = None,
        sender_name: str = "念念",
    ) -> FileOfferPayload:
        """向在线安卓设备推送文件或图片传输请求（手机端按限额与 Wi-Fi 策略自动下载或弹灵动岛确认）。"""
        transfer_id = f"ft_{uuid.uuid4().hex[:12]}"
        async with self._lock:
            device = self._devices.get(device_id)
            if device is None:
                raise DeviceOfflineError(f"设备 {device_id} 当前未在线")
            target_ws = device.websocket

        offer = FileOfferPayload(
            transfer_id=transfer_id,
            file_name=file_name,
            mime_type=mime_type or "application/octet-stream",
            size_bytes=max(0, int(size_bytes)),
            url=url,
            content_b64=content_b64,
            caption=caption,
            sender_name=sender_name or "念念",
        )
        envelope = Envelope(
            type=EventType.FILE_OFFER,
            payload=offer.model_dump(),
        )
        try:
            await target_ws.send_json(envelope.model_dump())
        except Exception as exc:
            raise DeviceOfflineError(f"向设备 {device_id} 推送文件邀请失败，连接已断开") from exc
        return offer

    async def get_call(self, call_id: str) -> CallSession | None:
        """查询单个呼叫会话（供测试与状态追踪使用）。"""
        async with self._lock:
            return self._calls.get(call_id)

    async def shutdown(self) -> None:
        """服务关闭时取消所有后台超时与闹钟重呼任务。"""
        async with self._lock:
            for task in list(self._ring_timeout_tasks.values()):
                task.cancel()
            self._ring_timeout_tasks.clear()
            for task in list(self._alarm_retry_tasks.values()):
                task.cancel()
            self._alarm_retry_tasks.clear()

    def _schedule_ring_timeout(self, call_id: str, timeout_sec: int) -> None:
        async def _watchdog() -> None:
            try:
                await asyncio.sleep(max(1, timeout_sec))
                session = await self.get_call(call_id)
                if session is not None and session.state == CallState.RINGING:
                    print(f"[RingAgent][振铃超时] call={call_id} 超过 {timeout_sec}s 未接听，自动结束振铃")
                    await self.end_call(call_id, reason="ring_timeout", notify_device=True)
            except asyncio.CancelledError:
                return

        self._ring_timeout_tasks[call_id] = asyncio.create_task(_watchdog())

    def _schedule_alarm_retry(self, failed_session: CallSession) -> None:
        next_attempt = failed_session.retry_attempt + 1
        delay = self._alarm_retry_delay_sec
        device_id = failed_session.device_id
        print(
            f"[RingAgent][闹钟重呼] call={failed_session.call_id} 未接听，"
            f"将在 {delay:.1f}s 后发起第 {next_attempt}/{self._alarm_max_retries} 次防赖床重呼"
        )

        async def _retry_runner() -> None:
            try:
                await asyncio.sleep(delay)
                try:
                    await self.start_call(
                        device_id=device_id,
                        caller_name=failed_session.caller_name,
                        mode=CallMode.ALARM_WAKEUP,
                        caller_avatar=failed_session.caller_avatar,
                        greeting_text=failed_session.greeting_text,
                        persona_prompt=failed_session.persona_prompt,
                        memory_summary=failed_session.memory_summary,
                        timeout_sec=failed_session.timeout_sec,
                        retry_attempt=next_attempt,
                    )
                except DeviceOfflineError:
                    await self.enqueue_offline_call(
                        device_id=device_id,
                        caller_name=failed_session.caller_name,
                        mode=CallMode.ALARM_WAKEUP,
                        caller_avatar=failed_session.caller_avatar,
                        greeting_text=failed_session.greeting_text,
                        persona_prompt=failed_session.persona_prompt,
                        memory_summary=failed_session.memory_summary,
                        timeout_sec=failed_session.timeout_sec,
                        retry_attempt=next_attempt,
                    )
                except DeviceBusyError:
                    pass
            except asyncio.CancelledError:
                return

        old = self._alarm_retry_tasks.pop(device_id, None)
        if old is not None and not old.done():
            old.cancel()
        self._alarm_retry_tasks[device_id] = asyncio.create_task(_retry_runner())

    def _cancel_ring_timeout_locked(self, call_id: str) -> None:
        task = self._ring_timeout_tasks.pop(call_id, None)
        # 若正是振铃超时协程自身触发 end_call，仅移除登记而不取消当前任务，避免中断后续挂断与重呼调度
        if task is not None and not task.done() and task is not asyncio.current_task():
            task.cancel()

    def _cancel_alarm_retry_locked(self, device_id: str) -> None:
        task = self._alarm_retry_tasks.pop(device_id, None)
        # 若正是闹钟重呼协程自身调用 start_call，严禁取消当前任务导致 call.invite 发送被中断
        if task is not None and not task.done() and task is not asyncio.current_task():
            task.cancel()

    def _prune_expired_pending_locked(self) -> None:
        now = time.time()
        self._pending_queue = [item for item in self._pending_queue if item.expires_at > now]

    def _get_owned_session_locked(self, device_id: str, call_id: str) -> CallSession:
        """在持锁状态下校验会话存在且归属该设备。"""
        session = self._calls.get(call_id)
        if session is None:
            raise KeyError(f"未找到呼叫会话 {call_id}")
        if session.device_id != device_id:
            raise PermissionError(f"设备 {device_id} 无权操作呼叫 {call_id}")
        return session

    def _end_active_call_locked(self, device: ConnectedDevice, reason: str) -> None:
        """在持锁状态下安全终止设备当前活跃通话并写入历史记录。"""
        if device.active_call_id is None:
            return
        call_id = device.active_call_id
        session = self._calls.get(call_id)
        if session is not None and session.state != CallState.ENDED:
            try:
                session.transition_to(CallState.ENDED, reason=reason)
                self._cancel_ring_timeout_locked(call_id)
                self._history.record_call_ended(
                    call_id,
                    was_answered=session.answered_at is not None,
                    end_reason=reason,
                )
            except InvalidCallTransitionError:
                pass
        device.active_call_id = None
