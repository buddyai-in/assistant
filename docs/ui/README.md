# Yashika UI

- **Live mockups (view and comment):** https://claude.ai/artifact/EmxLTXAWLxd5zm7EjA7psN
- **Design rules, colours, fonts, safety rules per screen:** [`docs/specs/ui-direction.md`](../specs/ui-direction.md)
- **Mockup source:** [`mockups/`](mockups/), a snapshot of the canvas on 2026-12-09.

The mockups are design references for `dev-surfaces` (P3 web app, P8 native apps), not production
code. They are "design component" files (`.dc.html`) that render inside the design canvas, which
supplies `support.js`; they will not open directly in a browser. Build the real screens from
`ui-direction.md` and these files' structure, colours and copy.

| File | Screen |
|---|---|
| `Main.dc.html` | Desktop · Command Center |
| `AICore.dc.html` | Desktop · AI Core (models, privacy mode) |
| `Voice.dc.html` | Desktop · AI Voice (listening, speaking, phone calls) |
| `Settings.dc.html` | Desktop · Settings › Connections › Integrations |
| `Trust.dc.html` | Desktop · Trust Center (permissions, standing approvals, audit log, memory, devices) |
| `Phone.dc.html` | Phone · Core home |
| `PhoneApproval.dc.html` | Phone · Approval sheet |
| `Watch.dc.html` | Watch · Core, door alert, approval |
| `Tablet.dc.html` | Tablet · Shared kitchen display |
| `TopBar.dc.html`, `BottomBar.dc.html` | Shared desktop bars |
| `Globe.dc.html`, `VoiceCore.dc.html` | Shared AI core components |
| `canvas.json` | Canvas layout |

## Credit

Visual style adapted from "Jarvis New ui" by CRAZY M10's team (Figma Community), licensed
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Feature set informed by the public
Jarvis AI Assistant dashboard guide. Names, emblem, globe artwork and the approval flow are
Yashika's own. All data shown is sample data.
