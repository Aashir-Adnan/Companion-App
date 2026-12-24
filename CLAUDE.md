# Companion App

A desk companion: a phone app + desktop app that turns your phone into a visual surface for desktop things. First (and for now only) module: **SoundDeck** (phone = pad deck for the desktop Sound Deck Studio soundboard). Future modules (Claude task status, Spotify visual, ...) plug in later; do not build them now.

First, every session: read `.claude/state/session.md`.

Layout: `android/` (Kotlin app), `desktop/` (Rust/Tauri companion), `docs/` (wire protocol, shared by both). Scaffold in `.claude/` is local and gitignored: `knowledge/`, `rules/`, `skills/`, `state/`. Read the relevant knowledge file before working in an area; keep the scaffold current when finishing work.
