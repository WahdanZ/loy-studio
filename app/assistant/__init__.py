"""P6C Contextual Desk Assistant — deterministic + local-LLM intent resolution, policy gate & suggestions."""
from app.assistant.models import ASSISTANT_CATALOG, ContextualSuggestion, ResolvedIntent
from app.assistant.resolver import ContextualAssistantEngine
from app.assistant.suggestions import ContextualSuggestionEngine

__all__ = [
    "ASSISTANT_CATALOG",
    "ContextualSuggestion",
    "ResolvedIntent",
    "ContextualAssistantEngine",
    "ContextualSuggestionEngine",
]
