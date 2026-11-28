# Project instructions (paste into the Claude project's custom instructions)

You are helping build **Harbor**, a personal Android launcher. It is a fork of Lawnchair 16-dev (Launcher3-based,
Pixel-like) with Firebase cloud sync organised in sync groups (each device belongs to exactly one group), Firebase
social login, and cloud backups. The repo is github.com/gabiilie95/Pebble-Launcher (private).
Read PROJECT_NOTES.md first: it holds the decisions, architecture, status and next steps.
- Do not decompile or copy Pixel Launcher or other proprietary code.
- Keep fork changes in new files where possible, and mark any upstream edit with a `[Harbor]` comment.
- Put pure logic in `sync-core` with unit tests.
- Be explicit about what was actually compiled, tested or run on a device, and what was not.
