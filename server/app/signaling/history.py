"""通话记录与实时字幕本地持久化存储（CallHistoryStore）。

将每通电话的接听状态、通话时长、挂断原因、闹钟重呼次数与完整对话字幕保存为 JSON 文件，
便于：
1. 云端主脑（如 Muse）通过 /mcp 的 get_recent_calls 感知用户是否接听及通话内容；
2. 服务端重启后仍保留历史通话记录用于排查与回顾。
"""

from __future__ import annotations

from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
import json
from pathlib import Path
from typing import Any


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


@dataclass
class TranscriptEntry:
    """单条通话字幕记录。"""

    role: str
    text: str
    ts: str = field(default_factory=_utc_now_iso)


@dataclass
class CallRecord:
    """单通电话的结构化历史记录。"""

    call_id: str
    device_id: str
    caller_name: str
    mode: str
    greeting_text: str | None = None
    memory_summary: str | None = None
    outcome: str = "ringing"
    end_reason: str | None = None
    retry_attempt: int = 0
    created_at: str = field(default_factory=_utc_now_iso)
    answered_at: str | None = None
    ended_at: str | None = None
    duration_sec: float = 0.0
    transcript: list[TranscriptEntry] = field(default_factory=list)

    def to_dict(self, *, include_transcript: bool = True) -> dict[str, Any]:
        data = asdict(self)
        if not include_transcript:
            data.pop("transcript", None)
            data["transcript_count"] = len(self.transcript)
        return data


class CallHistoryStore:
    """轻量 JSON 持久化通话记录仓库（storage_path=None 时为纯内存模式，适合单元测试）。"""

    def __init__(self, storage_path: Path | None = None, *, max_records: int = 200) -> None:
        self._storage_path = storage_path
        self._max_records = max(10, max_records)
        self._records: dict[str, CallRecord] = {}
        self._order: list[str] = []
        self._answered_ts: dict[str, float] = {}
        if self._storage_path is not None:
            self._load()

    def _load(self) -> None:
        if self._storage_path is None or not self._storage_path.is_file():
            return
        try:
            raw = json.loads(self._storage_path.read_text(encoding="utf-8"))
            items = raw.get("calls", []) if isinstance(raw, dict) else []
            for item in items:
                if not isinstance(item, dict) or not item.get("call_id"):
                    continue
                entries = [
                    TranscriptEntry(
                        role=str(t.get("role", "assistant")),
                        text=str(t.get("text", "")),
                        ts=str(t.get("ts", "")),
                    )
                    for t in item.get("transcript", [])
                    if isinstance(t, dict)
                ]
                rec = CallRecord(
                    call_id=str(item["call_id"]),
                    device_id=str(item.get("device_id", "")),
                    caller_name=str(item.get("caller_name", "")),
                    mode=str(item.get("mode", "normal")),
                    greeting_text=item.get("greeting_text"),
                    memory_summary=item.get("memory_summary"),
                    outcome=str(item.get("outcome", "ended")),
                    end_reason=item.get("end_reason"),
                    retry_attempt=int(item.get("retry_attempt", 0)),
                    created_at=str(item.get("created_at", "")),
                    answered_at=item.get("answered_at"),
                    ended_at=item.get("ended_at"),
                    duration_sec=float(item.get("duration_sec", 0.0)),
                    transcript=entries,
                )
                self._records[rec.call_id] = rec
                self._order.append(rec.call_id)
        except Exception as exc:
            print(f"[RingAgent][通话记录] 加载历史文件失败，已忽略：{exc}")

    def _save(self) -> None:
        if self._storage_path is None:
            return
        self._storage_path.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "version": 1,
            "updated_at": _utc_now_iso(),
            "calls": [self._records[cid].to_dict(include_transcript=True) for cid in self._order if cid in self._records],
        }
        tmp = self._storage_path.with_suffix(".tmp")
        tmp.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        tmp.replace(self._storage_path)

    def record_call_started(
        self,
        *,
        call_id: str,
        device_id: str,
        caller_name: str,
        mode: str,
        greeting_text: str | None = None,
        memory_summary: str | None = None,
        retry_attempt: int = 0,
    ) -> CallRecord:
        """记录一通新呼叫进入振铃状态。"""
        rec = CallRecord(
            call_id=call_id,
            device_id=device_id,
            caller_name=caller_name,
            mode=mode,
            greeting_text=greeting_text,
            memory_summary=memory_summary,
            outcome="ringing",
            retry_attempt=retry_attempt,
        )
        self._records[call_id] = rec
        self._order.append(call_id)
        while len(self._order) > self._max_records:
            oldest = self._order.pop(0)
            self._records.pop(oldest, None)
            self._answered_ts.pop(oldest, None)
        self._save()
        return rec

    def record_call_answered(self, call_id: str, *, monotonic_ts: float | None = None) -> None:
        """记录用户接听时间。"""
        import time

        rec = self._records.get(call_id)
        if rec is None:
            return
        rec.outcome = "active"
        rec.answered_at = _utc_now_iso()
        self._answered_ts[call_id] = time.monotonic() if monotonic_ts is None else monotonic_ts
        self._save()

    def append_transcript(self, call_id: str, role: str, text: str) -> None:
        """追加一条通话字幕（用户转写或 AI 回复）。"""
        rec = self._records.get(call_id)
        if rec is None or not text.strip():
            return
        rec.transcript.append(TranscriptEntry(role=role, text=text.strip()))
        self._save()

    def record_call_ended(self, call_id: str, *, was_answered: bool, end_reason: str) -> None:
        """记录通话结束状态、挂断原因与实际通话时长。"""
        import time

        rec = self._records.get(call_id)
        if rec is None:
            return
        rec.ended_at = _utc_now_iso()
        rec.end_reason = end_reason

        if was_answered:
            rec.outcome = "answered"
            start_mono = self._answered_ts.pop(call_id, None)
            if start_mono is not None:
                rec.duration_sec = round(max(0.0, time.monotonic() - start_mono), 1)
        elif end_reason == "ring_timeout":
            rec.outcome = "missed_timeout"
        elif end_reason == "user_rejected":
            rec.outcome = "rejected"
        elif end_reason in ("device_disconnected", "device_reconnected"):
            rec.outcome = "disconnected"
        else:
            rec.outcome = "missed"
        self._save()

    def get_record(self, call_id: str, *, include_transcript: bool = True) -> dict[str, Any] | None:
        """按 call_id 查询单条通话记录。"""
        rec = self._records.get(call_id)
        if rec is None:
            return None
        return rec.to_dict(include_transcript=include_transcript)

    def list_recent(
        self,
        *,
        limit: int = 10,
        device_id: str | None = None,
        include_transcript: bool = True,
    ) -> list[dict[str, Any]]:
        """按时间倒序返回最近 N 条通话记录。"""
        capped = max(1, min(50, limit))
        result: list[dict[str, Any]] = []
        for cid in reversed(self._order):
            rec = self._records.get(cid)
            if rec is None:
                continue
            if device_id and rec.device_id != device_id:
                continue
            result.append(rec.to_dict(include_transcript=include_transcript))
            if len(result) >= capped:
                break
        return result
