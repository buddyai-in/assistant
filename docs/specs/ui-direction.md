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

## The AI core

Yashika's core is a holographic wireframe globe: latitude and longitude lines, one amber and one
cyan orbit, star points, and a ring platform with a light beam underneath, labelled
"YASHIKA · AI CORE · version". Beside it, a **system diagnostics** list (AI model, providers,
voice, connected apps, memory, audit chain, uptime) and under it a **voice core panel**: Yashika
emblem (hexagon with a Y), live voice wave, and the states **listening, thinking, planning,
acting**. Waiting for approval shows as an amber "Needs you" item, not a core state.

It is drawn in code (SVG and CSS), not from images, as two components: `Globe` (one `size`
prop, scales from 116 px on the watch to 300 px on the tablet) and `VoiceCore` (`state` prop).
The look was inspired by the Jarvis AI Assistant's core artwork; none of that product's images,
name or emblem are used. Motion must respect the OS "reduce motion" setting.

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

## Desktop app structure

The feature set follows the public Jarvis AI Assistant dashboard guide
(https://jarvis.institute/dashboard-guide/) as a reference, adapted to Yashika's safety model.
Layout and art are our own; no assets from that product are used.

| Screen | Contents |
|---|---|
| Top bar (shared component) | Logo and date · tabs: Command Center, AI Core, AI Voice, Settings, Trust Center · system status · notifications · Trust Center shortcut · help · owner profile |
| Bottom bar (shared component) | Version, weather, mesh status · **Talk to Yashika** · text box · toggles: Auto-run safe actions, Speak replies, Hands-free "Hey Yashika" · Connect phone |
| Command Center | Left: system overview with health score, channels and devices, today's schedule, important alerts · Centre: system intelligence readout, AI core ring, voice wave, states (listening, thinking, planning, acting) · Right: active tasks, running jobs, **Needs you** (Review opens the approval sheet), right now, recent activity with undo · Far right: quick actions, model status, example phrases, **Stop everything** and Take control |
| AI Core | Active model per data class, provider cards (Ollama, OpenAI-compatible, Anthropic, Gemini, OpenAI), "what goes where" table, privacy mode (This home only / Private stays home / Ask me each time), cloud spend limit |
| AI Voice | Listening, speaking and wake-word status · language, voice, microphone and level test · listening engines (on-device Whisper, cloud) · speaking voices (Piper, cloud) · phone calls: telephony provider, mandatory AI opening line, call screening as a revocable standing approval, shareable facts |
| Settings › Connections | Tabs: Workspace, Connections, Assistant, Household, Help & data, Developer; Simple/Power view · sub-tabs Integrations, Plugins, MCP servers, Devices · counts, credentials in broker, setup progress · connector cards with status and what each may do · storage status |
| Trust Center | Permission tiers (high-impact always asks, cannot be turned off) · standing approvals with revoke · activity log with chain verification, undo, export · memory with source and trust, confirm and forget · devices, passkeys and recovery codes · Skill-Builder plugins with pinned hash |

### Deliberate differences from the reference

- No "auto-approve everything" switch. The reference turns auto-approve on by default; Yashika
  only auto-runs read and reversible actions, and every outside or physical action always asks.
- No one-click Approve in lists. "Needs you" items open the full approval sheet.
- Emergency stop never stops Home Assistant safety automations (fire egress, leak shut-off).
- No "Full access" privacy mode. Private data never goes to a cloud model.

## Not designed yet

Setup wizard, household members, Plugins / MCP servers / Devices sub-tabs, empty/error/offline
states, light mode, Hindi and other languages. The phone, watch and tablet screens still use the
