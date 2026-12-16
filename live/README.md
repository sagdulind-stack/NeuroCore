# NeuroCore Live

A separate Android application module for the real-time three-party learning room: the user, an OpenAI voice agent, and the local NeuroCore brain.

## Current state

The first commit contains a UI prototype only:
- separate animated speaker orbs for ChatGPT and NeuroCore;
- microphone routing choices (both, ChatGPT only, NeuroCore only, muted);
- independent playback toggles;
- pause/resume and disconnect controls;
- visible disclosure that the audio transport is not connected yet.

These controls currently change local UI state only. They do not capture, route, or transmit audio.

## OpenAI connection

A normal ChatGPT account sign-in does not expose the active ChatGPT voice call to a third-party Android application. The supported integration path for a custom app is an OpenAI API voice session. The permanent project API key must stay on a trusted backend; the Android app should receive only a short-lived session credential from that backend.

The app must not contain a permanent OpenAI API key. No ChatGPT OAuth workaround or account-token extraction will be implemented.

## Build

The module is included in the repository Gradle settings as `:live`. Build only when the project owner explicitly authorizes it.
