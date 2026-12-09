# UI direction

- Status: chosen by the owner, 2026-12-09. Built from P3 (`surface-web` PWA) and P8 (native apps).
- Mockups: https://claude.ai/artifact/EmxLTXAWLxd5zm7EjA7psN (desktop, phone home, phone approval, watch, tablet).
- Owner: `tl-orchestration` / `dev-surfaces`.

## Credit

The visual style is adapted from **"Jarvis New ui"** by CRAZY M10's team, Figma Community
(https://www.figma.com/community/file/1621584099640748476/jarvis-new-ui), licensed
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Keep this credit in the app's
About screen and in the README when the UI ships. Do not use the names "Jarvis" or "NEXUS";
the assistant is Yashika.

## Look

A dark command-centre style: navy ground, thin glowing panels, a central animated ring.

| Token | Value | Use |
|---|---|---|
| Background | `#060c13` | Page |
| Panel | `#0a1520`, border `#16344a`, radius 14–16 px | Cards and panels |
| Accent (cyan) | `#22d3ee` | Core ring, active state, primary action |
| User bubble (purple) | `#19142e` / border `#4b3d7a` | Owner's messages |
| Attention (amber) | `#f5b13d` on `#1d1709` | Approvals waiting, alerts, untrusted text |
| OK (green) | `#34d399` | Locked, online, clear |
| Danger | `#ffb4bf` on `#1a0d11` | Decline |
| Text / muted | `#e6f1f8` / `#8fa7b8` | Body / secondary (both pass 4.5:1 on panels) |
| Fonts | Orbitron (titles, labels), Inter (body), JetBrains Mono (status, data) | |

## The core ring

Yashika's live state, the same on every device: **standby, listening, thinking, speaking,
waiting for approval** (amber pulse). It is the one decorative element; motion must respect
the OS "reduce motion" setting.

## Rules that override the original design

1. **Readability first.** Body text at least 14 px on phone, 15 px in approval cards; labels
   at least 11 px with 4.5:1 contrast. The original's tiny grey monospace labels are not used
   for anything the owner must act on.
2. **Approval cards are plain.** They show the action, the exact recipient, the full text,
   untrusted parts highlighted in amber with a plain-language warning, the connector and
   plugin hash, and the time left. Primary button: "Approve with Face ID" (or the platform's
   biometric). Editing creates a new approval.
3. **Shared screens hide personal data.** The tablet and any shared display never show
   message content or other people's names from messages.
4. **Lock-screen and watch notifications** say what kind of event it is, not the message text.
5. Touch targets at least 44 px; every control is a real button, link or input.

## Screens per device

| Device | Layout |
|---|---|
| Desktop / laptop (PWA) | Top status bar · left: home and devices · centre: core ring and pending approvals · right: conversation · bottom dock (Chat, Messages, Home, Devices, Approvals, Memory, Activity, Settings). Later: menu-bar / tray icon with a global hotkey. |
| Phone | Header · core ring · swipeable status cards (approval first) · conversation · quick chips · input with mic · 5-tab bar (Chat, Home, Approvals, Memory, More). |
| Phone approval | Full-screen sheet as in rule 2. |
| Watch | Status face (ring + pending approvals) · alert face (door, approval) with two large buttons. Door unlock from the watch needs the phone nearby. |
| Tablet (shared, kitchen wall) | Clock and weather · household notices · home tiles · family calendar · "Talk to Yashika". No personal messages. |

## Not designed yet

Memory screen ("what Yashika knows", with forget), activity and audit history, setup wizard,
connectors and capability matrix, household members, settings, empty/error/offline states,
light mode, Hindi and other languages.
