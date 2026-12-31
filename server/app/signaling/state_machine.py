"""通话有限状态机（FSM）。

严格约束单通呼叫的合法状态流转，杜绝“未响铃直接接听”、“挂断后重复推流”
或“已结束通话残留僵尸状态”等并发问题。
"""

from __future__ import annotations

import time
from dataclasses import dataclass, field
from enum import StrEnum

from app.protocol.models import CallMode


class CallState(StrEnum):
    """单通呼叫的生命周期状态。"""

    RINGING = "ringing"   # 已向设备下发 call.invite，等待接听
    ACTIVE = "active"     # 设备已接听，正在进行语音会话
    ENDED = "ended"       # 通话已结束（接听后挂断、拒接、超时或断线）


# 允许的状态流转白名单，超出白名单一律抛出异常
_ALLOWED_TRANSITIONS: dict[CallState, set[CallState]] = {
    CallState.RINGING: {CallState.ACTIVE, CallState.ENDED},
    CallState.ACTIVE: {CallState.ENDED},
    CallState.ENDED: set(),
}


class InvalidCallTransitionError(RuntimeError):
    """非法通话状态切换异常。"""


@dataclass
class CallSession:
    """记录单通呼叫的完整运行时上下文。"""

    call_id: str
    device_id: str
    caller_name: str
    mode: CallMode
    greeting_text: str | None = None
    persona_prompt: str | None = None
    memory_summary: str | None = None
    caller_avatar: str | None = None
    timeout_sec: int = 45
    retry_attempt: int = 0
    state: CallState = CallState.RINGING
    created_at: float = field(default_factory=time.time)
    answered_at: float | None = None
    ended_at: float | None = None
    end_reason: str | None = None

    def transition_to(self, target: CallState, reason: str | None = None) -> None:
        """执行受控状态切换，并在进入终态或接听态时自动打时间戳。"""
        if target not in _ALLOWED_TRANSITIONS[self.state]:
            raise InvalidCallTransitionError(
                f"呼叫 {self.call_id} 不允许从 {self.state.value} 切换到 {target.value}"
            )
        self.state = target
        now = time.time()
        if target == CallState.ACTIVE:
            self.answered_at = now
        elif target == CallState.ENDED:
            self.ended_at = now
            self.end_reason = reason
