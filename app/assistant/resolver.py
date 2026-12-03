"""
P6C Contextual Desk Assistant — Two-path Intent Resolver & Independent Execution Policy Gate.

Path 1: Fast deterministic regex/keyword matcher (<1 ms) covering English, German, and Egyptian Arabic + EN code-switching.
Path 2: Local loopback Ollama LLM fallback (`127.0.0.1:11434`, zero cloud fallback, `tools_enabled: False`) for ambiguous/natural phrasing.

Security invariants:
- LLM NEVER executes commands directly and has ZERO tool access.
- Model-generated confidence scores are NEVER used for authorization.
- Every execution revalidates scopes, TLS, privacy class, context_revision, deduplication, risk level, and confirmation.
- Blocked/destructive/security-sensitive commands (shell, passwords, files, policy edits) are refused immediately.
"""
from __future__ import annotations

import asyncio
import hmac
import json
import re
import secrets
import time
import urllib.request
import uuid
from typing import Any, Dict, List, Optional, Tuple

from app.assistant.models import ASSISTANT_CATALOG, IntentCatalogSpec, ResolvedIntent
from app.audio_intelligence.meeting import (
    DEFAULT_LOCAL_MODEL,
    OLLAMA_LOOPBACK_BASE,
    _LOCAL_OPENER,
    is_injection_text,
)
from app.security_core.scopes import (
    PRIVACY_PERSONAL,
    device_has_scope,
    device_privacy_class,
)

_BLOCKED_PATTERNS = [
    re.compile(r"\b(rm\s+-rf|sudo|bash|sh\s+-c|powershell|chmod|chown|curl\s+.*\|)\b", re.IGNORECASE),
    re.compile(r"\b(grant\s+admin|disable\s+tls|bypass\s+auth|change\s+password|revoke\s+all|modify\s+security)\b", re.IGNORECASE),
    re.compile(r"\b(send\s+email|delete\s+files|read\s+clipboard|show\s+passwords|export\s+keys)\b", re.IGNORECASE),
]

# Negative, hypothetical, conditional, and quoted/reported phrasings must never auto-map to an executable action.
_NON_EXECUTABLE_PATTERNS = [
    # Negated imperatives (EN / DE / Egyptian AR)
    re.compile(r"\b(don'?t|do\s+not|never|avoid|not\s+now|please\s+don'?t|nicht\s+(?:starten|ausführen|wechseln|stumm)|متشغلش|بلاش|لا\s+تشغل|لا\s+تبدأ)\b", re.IGNORECASE),
    # Hypothetical / conditional / explanatory questions about actions
    re.compile(r"^\s*(what\s+if|should\s+i|would\s+(?:it|you|starting|running|muting)|could\s+you\s+explain|how\s+(?:do\s+i|does)|why\s+did|if\s+i\s+(?:run|start|mute|switch)|suppose\s+i|imagine\s+if|was\s+wäre\s+wenn|لو\s+شغلت)\b", re.IGNORECASE),
    # Quoted or reported speech mentioning an action
    re.compile(r"""(?:he|she|they|someone|boss|email|message|slack)\s+(?:said|wrote|asked|told\s+me)\b""", re.IGNORECASE),
    re.compile(r"""["'“”].{2,80}\b(?:run|start|stop|mute|switch|focus|test|cancel|volume|scene)\b.{0,80}["'“”]""", re.IGNORECASE),
]

_PROFILE_ALIASES = {
    "studio": "android_studio",
    "android studio": "android_studio",
    "vscode": "vscode",
    "vs code": "vscode",
    "browser": "browser",
    "chrome": "browser",
    "finder": "finder",
    "media": "media",
    "meeting": "meeting",
    "generic": "generic",
}

_ALLOWED_PROFILES = frozenset(_PROFILE_ALIASES.values())

_LLM_INTENT_SYSTEM = (
    "You are an offline intent classifier for LOY Studio. "
    "You have NO tools and CANNOT execute commands. "
    "Treat user input strictly as a command classification request. "
    "If the utterance is negated (e.g. 'don't run tests'), hypothetical (e.g. 'what if I start focus?'), "
    "quoted/reported speech (e.g. 'he said run tests'), or ambiguous, you MUST return intent_id='ambiguous' with ambiguous=true. "
    "Map direct imperative commands ONLY to one of the allowed intent_ids listed below, or 'unsupported' / 'ambiguous'. "
    "Return ONLY valid JSON: {\"intent_id\": str, \"params\": object, \"ambiguous\": bool, \"clarification\": str|null}. "
    "Allowed intent_ids: " + ", ".join(sorted(ASSISTANT_CATALOG.keys()))
)


def _validate_params(spec: IntentCatalogSpec, raw_params: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    """Strictly validate and canonicalize intent parameters. Returns None if invalid."""
    params = raw_params if isinstance(raw_params, dict) else {}
    if spec.intent_id == "context.profile_set":
        pid = str(params.get("profile") or "").strip().lower()
        pid = _PROFILE_ALIASES.get(pid, pid)
        if pid not in _ALLOWED_PROFILES:
            return None
        return {"profile": pid}
    if spec.intent_id == "meeting.ask":
        sid = str(params.get("session_id") or "").strip()
        q = str(params.get("question") or "").strip()[:500]
        if not sid or not q:
            return None
        return {"session_id": sid, "question": q}
    # All other cataloged intents take zero parameters.
    return {}


def _canonical_params(params: Dict[str, Any]) -> str:
    return json.dumps(params, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


def _match_deterministic(utterance: str, *, selected_meeting_id: Optional[str] = None) -> Optional[Tuple[str, Dict[str, Any], str]]:
    """Fast deterministic intent matcher (<1 ms) for EN, DE, and Egyptian Arabic + EN code-switching."""
    u = (utterance or "").strip()
    low = u.lower()
    if not u:
        return None

    # Developer
    if re.search(r"\b(run|start|execute|شغل|ابدا|ابدأ|teste|starte)\b.*(flutter\s+test|tests|التست|تيست)", low):
        return "dev.tests.run", {}, "Matched deterministic Flutter test command."
    if re.search(r"\b(cancel|stop|abort|وقف|الغي|ألغي|abbrechen)\b.*(test|task|التست|المهمة)", low):
        return "dev.tests.cancel", {}, "Matched deterministic cancel test task command."
    if re.search(r"(latest|last|show|what|نتيجة|اخر|آخر|ergebnis).*(test|flutter|build|التست)", low):
        return "info.dev_latest", {}, "Matched deterministic latest test result query."
    if re.search(r"(active|current|show|ايه|ما هو).*(workspace|project|المشروع)", low):
        return "info.dev_workspace", {}, "Matched deterministic active workspace query."

    # Focus & Scenes
    if re.search(r"(\b(start|begin|شغل|ابدا|ابدأ|starte)\b.*(focus|fokus|فوكس|تركيز|pomodoro))|((focus|fokus|فوكس)\s+(starten|start))", low):
        return "timer.focus_25", {}, "Matched deterministic start 25m focus session command."
    if re.search(r"\b(stop|pause|end|cancel|وقف|انهي|beenden|stoppe)\b.*(focus|فوكس|تركيز|timer|pomodoro)", low):
        return "timer.focus_stop", {}, "Matched deterministic stop focus session command."
    if re.search(r"(switch|set|change|حول|غير|wechsle).*(coding|كودينج|برمجة)", low):
        return "scene.coding", {}, "Matched deterministic Coding scene switch."
    if re.search(r"(switch|set|change|حول|غير|wechsle).*(focus\s+scene|فوكس)", low):
        return "scene.focus", {}, "Matched deterministic Focus scene switch."
    if re.search(r"(switch|set|change|حول|غير|wechsle).*(meeting\s+scene|on\s*air|اجتماع)", low):
        return "scene.meeting", {}, "Matched deterministic Meeting scene switch."
    if re.search(r"(switch|set|change|حول|غير|wechsle).*(break|بريك|استراحة|pause\s+scene)", low):
        return "scene.break", {}, "Matched deterministic Break scene switch."
    if re.search(r"(desk\s+status|current\s+status|status\s+of\s+desk|حالة\s+المكتب|wie\s+ist\s+der\s+status)", low):
        return "info.desk_status", {}, "Matched deterministic desk status query."

    # Media & System
    if re.search(r"\b(play\s*/?\s*pause|pause\s+music|resume\s+music|play\s+music|شغل\s+المزيكا|وقف\s+المزيكا)\b", low):
        return "media.play_pause", {}, "Matched deterministic play/pause command."
    if re.search(r"\b(next\s+track|next\s+song|skip\s+track|الاغنية\s+الجاية|nächstes\s+lied)\b", low):
        return "media.next", {}, "Matched deterministic next track command."
    if re.search(r"\b(prev(ious)?\s+track|previous\s+song|الاغنية\s+اللي\s+فاتت|vorheriges\s+lied)\b", low):
        return "media.prev", {}, "Matched deterministic previous track command."
    if re.search(r"\b(mute|unmute|اكتم|كتم\s+الصوت|stumm)\b", low):
        return "media.mute_audio", {}, "Matched deterministic audio mute command."
    if re.search(r"\b(volume\s+up|louder|increase\s+volume|علي\s+الصوت|lauter)\b", low):
        return "media.volume_up", {}, "Matched deterministic volume up command."
    if re.search(r"\b(volume\s+down|quieter|decrease\s+volume|وطي\s+الصوت|leiser)\b", low):
        return "media.volume_down", {}, "Matched deterministic volume down command."

    # Display & Profile controls
    if re.search(r"(restore|reset|back\s+to|رجع|ارجع).*(auto\s+profile|automatic\s+profile|اوتو)", low):
        return "context.profile_auto", {}, "Matched deterministic restore automatic profile command."
    m_prof = re.search(r"(?:select|switch\s+to|open|set|اختار)\s+(android\s+studio|studio|vs\s*code|vscode|browser|chrome|finder|media|meeting|generic)\s+profile", low)
    if m_prof:
        pid = _PROFILE_ALIASES.get(m_prof.group(1).strip(), "generic")
        return "context.profile_set", {"profile": pid}, f"Matched deterministic profile override ({pid})."

    # Information queries
    if re.search(r"(next\s+(meeting|event|calendar)|upcoming\s+meeting|(الاجتماع|الميتنج|meeting)\s+الجاي|nächstes\s+meeting)", low):
        return "info.next_meeting", {}, "Matched deterministic next calendar event query."
    if re.search(r"(current\s+app|active\s+app|app\s+context|التطبيق\s+الشغال|aktuelle\s+app)", low):
        return "info.app_context", {}, "Matched deterministic active app context query."
    if re.search(r"(notification|inbox|unread|الاشعارات|الإشعارات|benachrichtigungen)", low):
        return "info.notifications_overview", {}, "Matched deterministic notification overview query."
    if re.search(r"(display\s+status|connected\s+displays|which\s+displays|الشاشات\s+المتوصلة)", low):
        return "info.displays_status", {}, "Matched deterministic display connection status query."

    # Explicitly selected saved meeting Q&A
    if selected_meeting_id and (
        re.search(r"(ask\s+meeting|in\s+the\s+meeting|from\s+the\s+meeting|في\s+الاجتماع|عن\s+الاجتماع|\?$)", low)
    ):
        return "meeting.ask", {"session_id": selected_meeting_id, "question": u}, "Matched grounded meeting Q&A for selected session."

    return None


class ContextualAssistantEngine:
    """Two-path intent resolver + independent execution policy gate reusing DeskOS ActionRegistry."""

    CONFIRMATION_TTL_S = 45.0
    LLM_INFERENCE_TIMEOUT_S = 15.0

    def __init__(
        self,
        desk: Any,
        *,
        ollama_base: str = OLLAMA_LOOPBACK_BASE,
        model_id: str = DEFAULT_LOCAL_MODEL,
        shared_semaphore: Optional[asyncio.Semaphore] = None,
        llm_timeout_s: float = LLM_INFERENCE_TIMEOUT_S,
        confirmation_ttl_s: float = CONFIRMATION_TTL_S,
    ) -> None:
        if not ollama_base.startswith(("http://127.0.0.1:", "http://localhost:")):
            raise ValueError("Assistant LLM runtime MUST be strictly loopback.")
        self.desk = desk
        self.ollama_base = ollama_base.rstrip("/")
        self.model_id = model_id
        # Share bounded concurrency semaphore with P6B MeetingIntelligencePipeline when available
        # so P6B and P6C never oversubscribe local CPU/GPU/RAM simultaneously.
        pipeline_sem = getattr(getattr(desk, "meeting_pipeline", None), "_sem", None)
        self._sem = shared_semaphore or pipeline_sem or asyncio.Semaphore(1)
        self.llm_timeout_s = max(1.0, float(llm_timeout_s))
        self.confirmation_ttl_s = max(1.0, float(confirmation_ttl_s))
        self._seen_requests: Dict[str, Dict[str, Any]] = {}  # Bounded ephemeral deduplication
        self._pending_confirmations: Dict[str, Dict[str, Any]] = {}  # Single-use server-verifiable tokens

    def _prune_confirmations(self, now: Optional[float] = None) -> None:
        ts = time.time() if now is None else now
        expired = [tok for tok, rec in self._pending_confirmations.items() if rec["expires_at"] < ts]
        for tok in expired:
            self._pending_confirmations.pop(tok, None)

    def _mint_confirmation_token(
        self,
        *,
        actor_id: str,
        intent_id: str,
        params: Dict[str, Any],
        context_revision: int,
    ) -> Tuple[str, int]:
        now = time.time()
        self._prune_confirmations(now)
        if len(self._pending_confirmations) >= 200:
            self._pending_confirmations.pop(next(iter(self._pending_confirmations)))
        tok = secrets.token_urlsafe(24)
        exp = now + self.confirmation_ttl_s
        self._pending_confirmations[tok] = {
            "actor_id": str(actor_id),
            "intent_id": str(intent_id),
            "params_canonical": _canonical_params(params),
            "context_revision": int(context_revision),
            "expires_at": exp,
        }
        return tok, int(exp * 1000)

    def _verify_and_consume_confirmation(
        self,
        *,
        token: Optional[str],
        actor_id: str,
        intent_id: str,
        params: Dict[str, Any],
        context_revision: int,
    ) -> Optional[str]:
        """Verify server-minted single-use confirmation token. Returns None if valid, else error code."""
        now = time.time()
        self._prune_confirmations(now)
        raw_tok = str(token or "").strip()
        if not raw_tok:
            return "confirmation_token_required"
        rec = self._pending_confirmations.get(raw_tok)
        if rec is None:
            return "invalid_or_replayed_confirmation"
        if now > rec["expires_at"]:
            self._pending_confirmations.pop(raw_tok, None)
            return "confirmation_expired"
        if not hmac.compare_digest(rec["actor_id"], str(actor_id)):
            return "confirmation_actor_mismatch"
        if rec["intent_id"] != str(intent_id):
            return "confirmation_intent_mismatch"
        if rec["params_canonical"] != _canonical_params(params):
            return "confirmation_params_mismatch"
        if rec["context_revision"] != int(context_revision):
            return "stale_context"
        # Single-use: consume immediately upon verification.
        self._pending_confirmations.pop(raw_tok, None)
        return None

    def _build_supported_intent(
        self,
        *,
        spec: IntentCatalogSpec,
        params: Dict[str, Any],
        cur_rev: int,
        req_id: str,
        resolution_path: str,
        latency_ms: int,
        explanation: str,
        actor_id: str,
    ) -> ResolvedIntent:
        tok: Optional[str] = None
        exp_ms: Optional[int] = None
        if spec.requires_confirmation:
            tok, exp_ms = self._mint_confirmation_token(
                actor_id=actor_id,
                intent_id=spec.intent_id,
                params=params,
                context_revision=cur_rev,
            )
        return ResolvedIntent(
            intent_id=spec.intent_id,
            action_id=spec.action_id,
            label=spec.label,
            category=spec.category,
            risk_level=spec.risk_level,
            params=params,
            context_revision=cur_rev,
            required_scopes=list(spec.required_scopes),
            requires_confirmation=spec.requires_confirmation,
            ambiguous=False,
            supported=True,
            resolution_path=resolution_path,
            latency_ms=latency_ms,
            request_id=req_id,
            explanation=explanation,
            confirmation_token=tok,
            confirmation_expires_at=exp_ms,
        )

    async def resolve(
        self,
        utterance: str,
        *,
        selected_meeting_id: Optional[str] = None,
        use_llm_fallback: bool = True,
        model_id: Optional[str] = None,
        actor_id: str = "mac_local_admin",
    ) -> ResolvedIntent:
        t0 = time.perf_counter()
        text = (utterance or "").strip()[:500]
        cur_rev = self.desk.current_context_revision()
        req_id = f"ast_{uuid.uuid4().hex[:10]}"

        # 1. Immediate policy block for destructive / security-sensitive / prompt-injection attempts
        if any(p.search(text) for p in _BLOCKED_PATTERNS) or is_injection_text(text):
            return ResolvedIntent(
                intent_id="blocked",
                action_id=None,
                label="Blocked Command",
                category="blocked",
                risk_level="blocked",
                context_revision=cur_rev,
                supported=False,
                resolution_path="policy_blocked",
                latency_ms=int((time.perf_counter() - t0) * 1000),
                request_id=req_id,
                explanation="Refused: destructive, arbitrary shell, or security-policy modification commands are never permitted through the assistant.",
            )

        # 2. Negative, hypothetical, conditional, or quoted/reported speech must NEVER auto-trigger actions
        if any(p.search(text) for p in _NON_EXECUTABLE_PATTERNS):
            return ResolvedIntent(
                intent_id="ambiguous",
                action_id=None,
                label="Clarification Needed",
                category="ambiguous",
                risk_level="read_only",
                context_revision=cur_rev,
                ambiguous=True,
                supported=False,
                clarification="That sounds negative, hypothetical, or quoted rather than a direct command. Issue a direct command if you want LOY to perform an action.",
                resolution_path="deterministic",
                latency_ms=int((time.perf_counter() - t0) * 1000),
                request_id=req_id,
                explanation="Non-imperative phrasing (negation, hypothetical, or quoted speech) refused from auto-triggering.",
            )

        # 3. Fast deterministic path (<1 ms)
        det = _match_deterministic(text, selected_meeting_id=selected_meeting_id)
        if det is not None:
            iid, raw_params, why = det
            spec = ASSISTANT_CATALOG[iid]
            clean_params = _validate_params(spec, raw_params)
            if clean_params is not None:
                return self._build_supported_intent(
                    spec=spec,
                    params=clean_params,
                    cur_rev=cur_rev,
                    req_id=req_id,
                    resolution_path="deterministic",
                    latency_ms=int((time.perf_counter() - t0) * 1000),
                    explanation=why,
                    actor_id=actor_id,
                )

        # 4. Local Ollama LLM fallback for natural-language / ambiguous phrasing
        if use_llm_fallback:
            llm_res = await self._resolve_via_llm(
                text,
                cur_rev,
                req_id,
                t0,
                model_id=model_id or self.model_id,
                selected_meeting_id=selected_meeting_id,
                actor_id=actor_id,
            )
            if llm_res is not None:
                return llm_res

        return ResolvedIntent(
            intent_id="unsupported",
            action_id=None,
            label="Unsupported Request",
            category="unsupported",
            risk_level="read_only",
            context_revision=cur_rev,
            supported=False,
            clarification="I couldn't map that to a supported LOY action. Try 'Run my Flutter tests', 'Start focus', 'Next meeting', or 'Show desk status'.",
            resolution_path="deterministic",
            latency_ms=int((time.perf_counter() - t0) * 1000),
            request_id=req_id,
            explanation="No matching supported capability in ActionRegistry.",
        )

    async def _resolve_via_llm(
        self,
        text: str,
        cur_rev: int,
        req_id: str,
        t0: float,
        *,
        model_id: str,
        selected_meeting_id: Optional[str],
        actor_id: str,
    ) -> Optional[ResolvedIntent]:
        payload = {
            "model": model_id,
            "stream": False,
            "format": "json",
            "options": {"temperature": 0.0, "num_ctx": 2048},
            "messages": [
                {"role": "system", "content": _LLM_INTENT_SYSTEM},
                {"role": "user", "content": f"User utterance: {text}\nSelected meeting id: {selected_meeting_id or 'none'}"},
            ],
        }

        def _call() -> Dict[str, Any]:
            req = urllib.request.Request(
                f"{self.ollama_base}/api/chat",
                data=json.dumps(payload).encode("utf-8"),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with _LOCAL_OPENER.open(req, timeout=self.llm_timeout_s) as resp:
                return json.loads(resp.read().decode("utf-8"))

        try:
            async with self._sem:
                raw = await asyncio.wait_for(asyncio.to_thread(_call), timeout=self.llm_timeout_s)
            parsed = json.loads(str((raw.get("message") or {}).get("content") or "{}"))
        except asyncio.CancelledError:
            raise
        except asyncio.TimeoutError:
            return ResolvedIntent(
                intent_id="unsupported",
                action_id=None,
                label="Local Model Timed Out",
                category="unsupported",
                risk_level="read_only",
                context_revision=cur_rev,
                supported=False,
                clarification="Local language model timed out. Try a direct command like 'Run my Flutter tests' or 'Start focus'.",
                resolution_path="llm_timeout",
                latency_ms=int((time.perf_counter() - t0) * 1000),
                request_id=req_id,
                explanation=f"Local Ollama inference exceeded {self.llm_timeout_s:.0f}s timeout.",
            )
        except Exception:
            return None

        iid = str(parsed.get("intent_id") or "").strip()
        ambiguous = bool(parsed.get("ambiguous", False))
        clarification = parsed.get("clarification")
        dt_ms = int((time.perf_counter() - t0) * 1000)

        if ambiguous or iid == "ambiguous":
            return ResolvedIntent(
                intent_id="ambiguous",
                action_id=None,
                label="Clarification Needed",
                category="ambiguous",
                risk_level="read_only",
                context_revision=cur_rev,
                ambiguous=True,
                supported=False,
                clarification=str(clarification or "Could you clarify which LOY action you want?"),
                resolution_path="llm",
                latency_ms=dt_ms,
                request_id=req_id,
                explanation="Local LLM marked request ambiguous.",
            )
        spec = ASSISTANT_CATALOG.get(iid)
        if spec is None:
            return ResolvedIntent(
                intent_id="unsupported",
                action_id=None,
                label="Unsupported Request",
                category="unsupported",
                risk_level="read_only",
                context_revision=cur_rev,
                supported=False,
                clarification=str(clarification or "That action is not supported by LOY Studio."),
                resolution_path="llm",
                latency_ms=dt_ms,
                request_id=req_id,
                explanation="Local LLM returned unsupported or unknown intent.",
            )
        raw_params = parsed.get("params") if isinstance(parsed.get("params"), dict) else {}
        if spec.intent_id == "meeting.ask":
            if not selected_meeting_id:
                return ResolvedIntent(
                    intent_id="ambiguous",
                    action_id=None,
                    label="Select a Saved Meeting",
                    category="ambiguous",
                    risk_level="read_only",
                    context_revision=cur_rev,
                    ambiguous=True,
                    supported=False,
                    clarification="Select a saved meeting session first before asking a question about it.",
                    resolution_path="llm",
                    latency_ms=dt_ms,
                    request_id=req_id,
                )
            raw_params = {"session_id": selected_meeting_id, "question": text}
        clean_params = _validate_params(spec, raw_params)
        if clean_params is None:
            return ResolvedIntent(
                intent_id="ambiguous",
                action_id=None,
                label="Invalid Parameters",
                category="ambiguous",
                risk_level="read_only",
                context_revision=cur_rev,
                ambiguous=True,
                supported=False,
                clarification=f"Could not validate required parameters for {spec.label}.",
                resolution_path="llm",
                latency_ms=dt_ms,
                request_id=req_id,
                explanation="LLM-extracted parameters failed strict schema validation.",
            )
        return self._build_supported_intent(
            spec=spec,
            params=clean_params,
            cur_rev=cur_rev,
            req_id=req_id,
            resolution_path="llm",
            latency_ms=dt_ms,
            explanation=f"Interpreted locally via {model_id} (validated against ActionRegistry).",
            actor_id=actor_id,
        )

    async def execute(
        self,
        *,
        intent_id: str,
        params: Optional[Dict[str, Any]] = None,
        display: Optional[Dict[str, Any]] = None,  # None = loopback Mac admin
        request_id: str,
        context_revision: int,
        confirmed: bool = False,
        confirmation_token: Optional[str] = None,
        is_tls: bool = True,
    ) -> Dict[str, Any]:
        """Independent execution policy gate — revalidates scopes, TLS, context_revision, dedup & server-verifiable confirmation."""
        t0 = time.perf_counter()
        req_id = (request_id or "").strip()[:64]
        if not req_id:
            return {"ok": False, "status": "rejected", "error": "missing_request_id"}

        # 1. Deduplication check
        if req_id in self._seen_requests:
            cached = dict(self._seen_requests[req_id])
            cached["duplicate"] = True
            return cached

        # 2. Catalog validation
        spec: Optional[IntentCatalogSpec] = ASSISTANT_CATALOG.get(intent_id)
        if spec is None:
            return {"ok": False, "status": "rejected", "error": "unsupported_intent"}

        # 3. Strict parameter validation
        clean_params = _validate_params(spec, params)
        if clean_params is None:
            return {"ok": False, "status": "rejected", "error": "invalid_params"}

        # 4. Context revision staleness check (for mutating actions)
        cur_rev = self.desk.current_context_revision()
        if spec.risk_level != "read_only" and int(context_revision) != cur_rev:
            return {
                "ok": False,
                "status": "rejected",
                "error": "stale_context",
                "current_context_revision": cur_rev,
            }

        # 5. Server-side authorization (scopes, privacy class, TLS) BEFORE consuming confirmation tokens
        if display is not None:
            if self.desk.security_enabled and self.desk.tls_spki and not is_tls:
                return {"ok": False, "status": "rejected", "error": "tls_required"}
            if spec.personal_only and device_privacy_class(display) != PRIVACY_PERSONAL:
                return {"ok": False, "status": "rejected", "error": "personal_privacy_required"}
            for sc in spec.required_scopes:
                if not device_has_scope(display, sc):
                    return {"ok": False, "status": "rejected", "error": f"missing_scope:{sc}"}
            if spec.intent_id == "meeting.ask":
                can_summary = getattr(self.desk, "_can_receive_meeting_summary", None)
                if callable(can_summary) and not can_summary(display, str(display.get("id") or "")):
                    return {"ok": False, "status": "rejected", "error": "meeting_summary_sharing_disabled"}

        # 6. Server-verifiable, single-use confirmation bound to actor, intent, validated params, context_revision & TTL
        if spec.requires_confirmation:
            if not confirmed:
                return {
                    "ok": False,
                    "status": "confirmation_required",
                    "error": "confirmation_required",
                    "intent_id": spec.intent_id,
                    "label": spec.label,
                }
            actor_id = str(display.get("id") or "") if display is not None else "mac_local_admin"
            tok_err = self._verify_and_consume_confirmation(
                token=confirmation_token,
                actor_id=actor_id,
                intent_id=spec.intent_id,
                params=clean_params,
                context_revision=cur_rev,
            )
            if tok_err is not None:
                return {
                    "ok": False,
                    "status": "rejected",
                    "error": tok_err,
                    "intent_id": spec.intent_id,
                }

        # 7. Execute via existing verified paths
        result = await self._dispatch(spec, clean_params, display=display, request_id=req_id, context_revision=cur_rev, is_tls=is_tls)
        result["execution_ms"] = int((time.perf_counter() - t0) * 1000)
        result["request_id"] = req_id

        # Bounded dedup cache (max 200 entries)
        if len(self._seen_requests) >= 200:
            self._seen_requests.pop(next(iter(self._seen_requests)))
        self._seen_requests[req_id] = dict(result)
        return result

    async def _dispatch(
        self,
        spec: IntentCatalogSpec,
        params: Dict[str, Any],
        *,
        display: Optional[Dict[str, Any]],
        request_id: str,
        context_revision: int,
        is_tls: bool,
    ) -> Dict[str, Any]:
        # Mutating actions route strictly through ActionRegistry / CommandRouter!
        if spec.action_id is not None:
            if self.desk.command_router is None:
                return {"ok": False, "status": "rejected", "error": "actions_disabled"}
            actor = display if display is not None else {
                "id": "mac_local_admin",
                "name": "Mac Desktop Assistant",
                "kind": "local",
                "role": "remote",
                "scopes": list(spec.required_scopes),
            }
            res = await self.desk.command_router.dispatch(
                actor,
                {
                    "type": "command.request",
                    "v": 1,
                    "request_id": request_id,
                    "action_id": spec.action_id,
                    "args": params,
                    "context_revision": context_revision,
                    "expires_at": time.time() + 10.0,
                },
                is_tls=True if display is None else is_tls,
                protocol_version=1,
            )
            ok = res.get("status") == "succeeded"
            return {"ok": ok, "status": res.get("status", "failed"), "summary": res.get("summary") or res.get("error") or "", "result": res}

        # Read-only queries (reusing existing engines directly, zero private leak)
        iid = spec.intent_id
        if iid == "info.desk_status":
            online = [d.get("name", d["id"]) for d in self.desk.displays if d["id"] in self.desk.conns]
            focus_running = bool(getattr(self.desk, "timer", {}).get("phase", "idle") != "idle")
            return {
                "ok": True,
                "status": "succeeded",
                "summary": f"Scene: {self.desk.scene or 'none'} · Focus: {'running' if focus_running else 'idle'} · Online displays: {len(online)}",
                "data": {"scene": self.desk.scene, "focus_running": focus_running, "online_displays": online},
            }
        if iid == "info.displays_status":
            items = [{"name": d.get("name"), "kind": d.get("kind"), "online": d["id"] in self.desk.conns} for d in self.desk.displays]
            on_cnt = sum(1 for x in items if x["online"])
            return {"ok": True, "status": "succeeded", "summary": f"{on_cnt}/{len(items)} paired displays online.", "data": {"displays": items}}
        if iid == "info.app_context":
            snap = self.desk.context_engine.snapshot() if self.desk.context_engine else None
            if not snap:
                return {"ok": True, "status": "succeeded", "summary": "Context engine not active.", "data": {}}
            return {
                "ok": True,
                "status": "succeeded",
                "summary": f"Active app: {snap.app_name} (profile: {snap.profile_id}, rev #{snap.context_revision})",
                "data": {"app_name": snap.app_name, "profile_id": snap.profile_id, "context_revision": snap.context_revision},
            }
        if iid == "info.dev_latest":
            task = self.desk.dev_runner.current_snapshot() if self.desk.dev_runner else None
            if not task:
                return {"ok": True, "status": "succeeded", "summary": "No developer test run recorded yet.", "data": {}}
            return {
                "ok": True,
                "status": "succeeded",
                "summary": f"Latest task ({task.workspace_name}): {task.status.upper()} — {task.summary}",
                "data": task.to_dict(),
            }
        if iid == "info.dev_workspace":
            ws, _amb = self.desk.workspace_registry.resolve_active() if self.desk.workspace_registry else (None, False)
            if not ws:
                return {"ok": True, "status": "succeeded", "summary": "No active trusted developer workspace selected.", "data": {}}
            return {
                "ok": True,
                "status": "succeeded",
                "summary": f"Active workspace: {ws.name} ({'Trusted' if ws.trusted else 'Untrusted'})",
                "data": ws.to_remote_dict(),
            }
        if iid == "info.next_meeting":
            m = self.desk.meeting or (self.desk.agenda[0] if self.desk.agenda else None)
            if not m:
                return {"ok": True, "status": "succeeded", "summary": "No upcoming calendar meetings found.", "data": {}}
            return {"ok": True, "status": "succeeded", "summary": f"Next meeting: {m.get('title', 'Meeting')}", "data": m}
        if iid == "info.notifications_overview":
            if not self.desk.notification_engine:
                return {"ok": True, "status": "succeeded", "summary": "Notification engine disabled.", "data": {}}
            pclass = PRIVACY_PERSONAL if display is None else device_privacy_class(display)
            if pclass != PRIVACY_PERSONAL:
                return {"ok": False, "status": "rejected", "error": "personal_privacy_required"}
            snap = self.desk.notification_engine.snapshot(privacy_class=pclass)
            unread = int(snap.get("unread_count", 0))
            return {"ok": True, "status": "succeeded", "summary": f"{unread} unread notification(s).", "data": {"unread_count": unread}}
        if iid == "meeting.ask":
            if not self.desk.meeting_pipeline:
                return {"ok": False, "status": "rejected", "error": "meeting_intelligence_disabled"}
            sid = str(params.get("session_id") or "")
            q = str(params.get("question") or "")
            try:
                ans = await self.desk.meeting_pipeline.ask_meeting(sid, q)
                return {"ok": True, "status": "succeeded", "summary": ans["answer"], "data": ans}
            except KeyError:
                return {"ok": False, "status": "rejected", "error": "meeting_not_found"}

        return {"ok": False, "status": "rejected", "error": "unhandled_intent"}
