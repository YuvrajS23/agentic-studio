# Agentic Studio (Java 17)

A minimal, zero-framework Java 17 implementation of an agentic content creation platform (InVideo-style). It turns a one-liner story premise into a structured screenplay, locks characters/locations/props in a versioned **Story Bible**, generates continuity-chained storyboard frames with drift detection, and stitches them into episode videos.

## Pipeline Architecture

```text
  One-Liner Idea
        │
        ▼
┌───────────────────┐      ┌──────────────────────────────┐
│  1. Screenplay    │─────▶│  2. Story Bible & Locking    │
│  (LlmClient)      │      │  - Alias deduplication       │
└───────────────────┘      │  - Canonical IDs & versions  │
                           │  - Ref images + fixed seeds  │
                           └──────────────┬───────────────┘
                                          │
                                          ▼
┌───────────────────┐      ┌──────────────────────────────┐
│  4. Episode Video │◀─────│  3. Storyboard Generation    │
│  (VideoGenerator) │      │  - Grounded prompts + scales │
└───────────────────┘      │  - prevFrameUrl continuity   │
                           │  - Post-gen drift auto-retry │
                           └──────────────┬───────────────┘
                                          │
                                   (Asset Revised)
                                          ▼
                           ┌──────────────────────────────┐
                           │  Surgical Regeneration       │
                           │  - Bump asset version        │
                           │  - Mark affected frames STALE│
                           │  - Re-gen only STALE shots   │
                           └──────────────────────────────┘