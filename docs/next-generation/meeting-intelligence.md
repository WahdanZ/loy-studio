# LOY Studio — Local Meeting Intelligence (P6B)

## 1. Pipeline Overview
`Saved P6A Transcript` → `Preparation & Prompt-Injection Screening` → `Bounded Local LLM Inference (Ollama 127.0.0.1)` → `Strict Structured JSON Validation & Owner/Deadline Grounding` → `Clickable Segment Evidence Linking` → `Explicit User Review, Editing & Action Confirmation`.

- **Long Meetings (30 / 60 / 120 min):** `chunk_segments()` splits transcripts at `9,000`-character segment boundaries with zero silent truncation; `merge_chunk_extractions()` preserves chronological order and deduplicates repeated decisions, action items, topics, and risks across chunks.
- **Resource Isolation:** `asyncio.Semaphore(1)` limits local LLM inference to one active job at a time with explicit cancellation (`POST .../generate/cancel`) so Flutter builds, live transcription, Touch Bar streaming, and macOS responsiveness remain smooth.
- **Ask This Meeting (Grounded Q&A):** Single-meeting local Q&A (`POST .../ask`) using full transcript when short and lexical top-40 segment selection when long (no vector database introduced). Returns `sufficient_evidence`, clickable `evidence` timestamps, and explicitly states when the transcript lacks sufficient information.
- **Privacy & Cross-Device Rules:** Private summaries never enter `EventStore` and never stream to TV, browser, `room_safe`, or 64×64 LED displays. Personal Android displays require BOTH `meeting.summary.view` scope AND `share_meeting_summaries_to_personal_displays=true` (both OFF by default), and never auto-display summaries on StandBy.
