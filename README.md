<div align="center">

# Portable Programming Suite

### A whole development setup in your pocket, with Claude Code running on the phone itself

**PP Suite puts a small Linux system inside an Android app and runs the official Claude Code in it.** Chat with
Claude about your project, approve every change it makes, edit code, run it, preview websites, commit and push to
GitHub, and set several AI agents to work on one project together. No computer needed.

![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)
![Tests](https://img.shields.io/badge/tests-109%20green-2ea44f)
![Claude Code](https://img.shields.io/badge/Claude%20Code-on%20device-D97757)
![Linux](https://img.shields.io/badge/Linux-Alpine%20via%20proot-0D597F?logo=alpinelinux&logoColor=white)
![Version](https://img.shields.io/badge/version-0.5.0-blue)

<img src="docs/screenshots/chat.png" width="30%" alt="Chat with Claude"/>
<img src="docs/screenshots/approve.png" width="30%" alt="Approving a change"/>
<img src="docs/screenshots/editor.png" width="30%" alt="Code editor"/>

</div>

---

> **You stay in charge.** Claude asks before it changes a file or runs a command, unless you choose otherwise. There
> is no "skip every approval" switch, and a lost connection never counts as a yes. PP Suite is not made by or
> affiliated with Anthropic. Claude Code is downloaded unmodified from Anthropic's own package repository, and you
> sign in with your own Claude account.

## What it does

- **Claude Code, for real, on the phone.** Not a remote control for a computer: the official Claude Code runs in an
  Alpine Linux system inside the app, with your projects stored on the phone.
- **A touch-first chat.** Each step Claude takes shows as a card (read, change, run) with its status. Changes show
  as a diff with **Allow** and **Deny**, questions show as buttons, and code blocks have **Copy**.
- **Four ways to work.** *Ask first*, *Accept edits*, *Plan* and *Auto*. The mode only changes once Claude Code
  confirms it.
- **Photos and files.** Attach screenshots, photos or any file to a message.
- **Pick the model** in the chat, from the ones your account has.
- **Speak instead of typing.** The microphone fills the message box using the phone's own speech recognition, so you
  can check the words before you send.
- **Keeps going in the background.** A notification keeps Claude working while you switch apps, and old chats can be
  opened again.

## Write, run and fix

<img src="docs/screenshots/fix-it.png" align="right" width="27%" alt="Ask Claude to fix it"/>

- **Code editor** with syntax colours, line numbers, undo and redo, find and replace, several open files, and a row
  of coding keys above the keyboard. It saves by itself, keeps
  unsaved typing even if Android closes the app, and warns you before overwriting a file Claude changed.
- **Run** works out the command for your project (Node, Python, C and Make, Go, Rust, plain websites) and runs it in
  a real terminal you can type into. **Stop** ends everything it started.
- **Ask Claude to fix it.** When a run fails, one tap sends the command and the end of its output to Claude.
- **Preview** shows a website running on the phone, at phone or desktop width. Page errors appear above it, with a
  button to send them to Claude. Links to other sites open in your browser.
- **Files** lets you create, rename, move, copy and delete files and folders, bring files in from the phone, save them
  back to it, and look at pictures.
- **Search** the whole project as you type. Tap a match to open the file at that line.
- **Terminal** gives you a full Linux shell with Esc, Tab, Ctrl, Alt, Enter and arrow keys.
- **Tools** adds C and C++, Go or Rust when you need them, and removes them again (full version only).

<br clear="right"/>

<div align="center">
<img src="docs/screenshots/preview.png" width="23%" alt="Website preview"/>
<img src="docs/screenshots/find.png" width="23%" alt="Find and replace"/>
<img src="docs/screenshots/question.png" width="23%" alt="Claude asking a question"/>
<img src="docs/screenshots/search.png" width="23%" alt="Project search"/>
</div>

## Settings, themes and backup

<img src="docs/screenshots/settings.png" align="right" width="27%" alt="Settings"/>

- **Theme:** match the phone, or always dark or light. The code editor and terminal follow it.
- **Text size** for the code editor and the terminal, with a live preview. You can also pinch to zoom in a terminal.
- **Default mode** for new chats: Ask first, Accept edits, Plan only or Auto. There is still no "skip every approval" option.
- **Back up all** saves every project with its Git history and chats, and your settings, in one ordinary zip file. **Restore**
  brings them back and never overwrites a project you already have. Sign-ins are never in it.
- **Update** gets the newest Claude Code and tools (full version), and **Repair Linux** puts in a clean system and keeps your
  projects, chats and sign-ins.
- **Storage** shows what is using space on the phone, plus the app and Claude Code versions and open-source licences.

<br clear="right"/>

## Git and GitHub

<img src="docs/screenshots/git.png" align="right" width="27%" alt="Git tab"/>

- **Changes** tab shows every file changed since the last commit, as a diff.
- **Git** tab: commit, branches, history, pull and push. Sign in with GitHub's own phone sign-in (copy the code and
  open GitHub), then clone your private repositories, put a new project on GitHub, and open pull requests.
- **Backup:** export any project as a zip that keeps its Git history.

<br clear="right"/>

## Start from a template

New projects can start blank or from a working starter: **Website** (a page with its own style and script),
**Node** (a small web server with a test), **Python** (a program and a test) or **C** (a program and a Makefile).
Android and Flipper Zero templates are coming.

## Swarm: several AI agents on one project

<img src="docs/screenshots/swarm.png" align="right" width="27%" alt="Setting up a swarm"/>

Describe the goal, choose 2 or 3 agents and give each one a job, then watch them work side by side.

| Job | What it does |
|---|---|
| **Builder** | Writes the code that reaches the goal, and tells the others when something is ready to test or review |
| **Tester** | Writes and runs tests for what the others make, and reports exactly what fails |
| **Reviewer** | Reads the others' work for bugs, security holes and needless complexity, and tells the author |

- Agents can be **Claude** or **Google Antigravity**, each with its own model.
- Every agent works in its **own copy** of the project, so they never overwrite each other. Each one has a live
  terminal, and they can message each other.
- They **think together**: a map of the project to start from, notes that reach everyone, and one list of tasks where nobody
  can take the same work, or the same file, twice. What a team learned is kept for the next one.
- They work **behind a wall**. Agents get a separate copy of the project's history, and can't see your real project, your other
  projects, your other chats or your GitHub and SSH sign-ins. It keeps agents to their job. It isn't a cage for hostile programs:
  they share the Linux system, the network and Claude's own sign-in.
- You get the exact set of changes you reviewed, and nothing added after that.
- When they finish, PP Suite **combines** their work (Claude can help with clashes), runs the tests, and shows you one
  set of changes. Nothing reaches your project until you **Accept** it, and **Throw away** undoes the lot.
- **Stop all** ends every agent at once. A swarm uses your plan's limits faster than a single chat.

<br clear="right"/>

## What's next

Building Android apps and Flipper Zero apps on the phone is coming. Java, Gradle, Google's resource tool and the
Flipper build tools have already been proven to run on a Pixel 9 Pro inside PP Suite. A first-run guide comes after.

## Download Android APK

Download **PP Suite v0.3.0** from the
[GitHub release](https://github.com/plusmalias/portable-programming-suite/releases/download/v0.3.0/PPSuite-0.3.0.apk).

1. Install it (Android 8.0 or newer, 64-bit ARM). It is a test build, so Android may ask you to allow installing
   from your browser or files app.
2. Open it. It downloads its Linux system and Claude Code, a few hundred MB.
3. Sign in to Claude through Claude Code's own sign-in, then start a project.

Updating over an older copy keeps your projects. **Uninstalling deletes them**, so export anything you want to keep
first.

## Build

```bash
# 1. Pure-JVM tests for the engine (chat protocol, Git, swarm, templates, backup)
./gradle.sh :core:test

# 2. Build the app
./gradle.sh :app:assembleFullDebug

# 3. Install on an attached phone, keeping its data
adb install -r app/build/outputs/apk/full/debug/app-full-debug.apk

# The code editor is a CodeMirror 6 bundle; rebuild it after changing editor/
cd editor && npm install && npm test && npm run build
```

There are two versions, one for downloading directly and one for Google Play. [docs/RELEASE.md](docs/RELEASE.md) says how they
differ and how to make each.

## Repository layout

| Path | What's there |
|---|---|
| `core/` | Pure-Kotlin engine with JVM tests: Claude Code's stream-json protocol, chat state, Git, search, backup, templates, swarm |
| `app/src/full`, `app/src/play` | What differs between the two versions |
| `app/` | The Android app: Compose screens, the Linux installer, terminals, runner, voice, GitHub and swarm wiring |
| `editor/` | The CodeMirror 6 editor bundle loaded by the app |
| `native/` | Build scripts and checks for proot and talloc, and the script that packs Linux for the Play version |

## Credits

Uses [proot](https://github.com/termux/proot) (GPL-2.0), [talloc](https://talloc.samba.org) (LGPL-3.0), Termux's
terminal-view and terminal-emulator (Apache-2.0), [CodeMirror 6](https://codemirror.net) (MIT) and
[Alpine Linux](https://alpinelinux.org). Claude Code is Anthropic's, and Antigravity is Google's. Each is downloaded
from its maker and used under that maker's terms.
