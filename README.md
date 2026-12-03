# FocusTrace

> **See when your focus breaks.**

FocusTrace is an Android app that tracks **when and how users interact with their phones during study sessions** and helps them improve their focus habits through personalized analysis.

Instead of simply blocking smartphone usage, FocusTrace follows a cycle of:

**Record → Recognize → Analyze → Improve**

---

## About FocusTrace

People often check their phones unconsciously while studying without realizing how frequently their focus is interrupted.

Unlike traditional focus apps that mainly provide timers or app blocking, FocusTrace records smartphone interactions **only during intentional focus sessions**.

Users can review when their focus was interrupted, understand their usage patterns, and receive AI-based recommendations for future study sessions.

---

## Main Features

### Login & Onboarding
- Sign in with Google or email (required before using the app)
- Step-by-step permission guide (usage access, notifications, camera, battery optimization)
- Clear local account data and confirmation flow on sign-out

### Focus Session
- Set a subject, a target focus time, and a one-line study plan
- Start a session from the app, the home-screen widget, or the Quick Settings tile
- No pause: a session ends either by completion or by Early Stop
- Detect phone checks in real time: a phone check is counted only when the user unlocks the phone and opens an app. Unlocking without opening an app, using only allowed apps, and using FocusTrace itself are recorded but not counted.
- Allow List: apps the user needs for studying are recorded but not counted as phone checks
- Refocus notification after using the same non-allowed app for more than 3 minutes
- Earphone detection: record Bluetooth earphone connect/disconnect during a session
- Flip to focus: record when the phone lies face down during a session
- Earphone start suggestion: suggest starting a focus session when earphones connect while no session is running
- Record completed and early-stopped sessions, with a reason and an optional memo for Early Stop
- Growing stone mascot on Home, Prepare, Session, and Finish screens

### Wrap-up & Completion Photo
- Review session results and the Focus Timeline
- Write a short reflection and save to the Journal
- Completion photo (CameraX) with a custom session stamp and share intent
- Stretching mission after a completed session: stretch your arm 10 times, counted with the accelerometer (can be skipped), with vibration feedback

### Report & Calendar
- View daily, weekly, and monthly statistics (MPAndroidChart)
- In-app Calendar: mark study days on the calendar and tap a day to view its session list
- Track focus time, phone checks, app usage, and goal completion
- Analyze Early Stop frequency and reasons

### AI Focus Insight
- Analyze focus-session data with Gemini (Firebase AI Logic)
- Recommend appropriate focus durations (with 40-minute fallback)
- Provide personalized comments and feedback, including Early Stop patterns
- Show an AI recommendation card on the home screen
- Use a rule-based recommendation if the AI is unavailable

### Personal Board / Journal
- User's own posts (e.g., study notes, reflections) stored in Firestore (`users/{uid}/posts`)
- Create, read, update, and delete journal posts; link posts directly with focus sessions

### Session Backup & Sync
- Automatic Firestore upload when a session ends (`users/{uid}/sessions`)
- Full bidirectional synchronization across devices, including event details, device states, and stretch missions
- Tombstone-based deletion sync (`users/{uid}/deleted`) when deleting sessions in the app

### App Widget & System UI
- App Widget: start a session directly from the home screen, view remaining time and today's phone checks
- Quick Settings Tile: start a focus session from the system notification panel

---

## Session Flow

**Prepare → Focus Session → Wrap-up (or Early Stop) → Report**

**Prepare**  
Set the subject, target time, and a one-line study plan (or select an AI-recommended focus time).

**Focus Session**  
Tracking begins when the user starts the session. A foreground service keeps running and shows remaining time in a notification. Phone unlocks, app usage, earphone state, and face-down state are recorded.

**Early Stop**  
If the user ends the session early, they select a reason and can add a memo.

**Wrap-up**  
Review the Focus Timeline and session results, write a reflection, take a stamped completion photo (CameraX), and complete an optional stretching mission.

**Report & Journal**  
Review daily, weekly, and monthly statistics, check the calendar, read AI insights, and manage journal entries.

---

## Tech Stack

| Category | Technology |
|---|---|
| Language / UI | Kotlin, XML Views (Fragment, RecyclerView, View Binding) |
| Local Database | Room |
| Cloud Database | Firebase Firestore (Journal & Session Backup/Sync) |
| Focus Tracking | Foreground Service (`specialUse`), BroadcastReceiver (`USER_PRESENT`), UsageStatsManager |
| Notifications | Ongoing session notification, refocus notification, earphone suggestion notification |
| Authentication | Firebase Auth (Google Sign-In, Email) |
| AI | Gemini via Firebase AI Logic |
| Camera | CameraX |
| Sensors | SensorManager (linear acceleration for stretch, gravity for face-down detection) |
| Haptics | Vibrator API (stretching feedback) |
| Visualization | MPAndroidChart |
| Home Screen & System UI | App Widget (`AppWidgetProvider`), Quick Settings Tile (`TileService`) |

---

## Development Environment

- Android Studio Quail 3 (2026.1.3)
- Android Gradle Plugin **9.3 or lower** (do not upgrade)
- Min SDK: 35 (Android 15)
- Gradle JDK: Android Studio's embedded JBR

---

## Team Roles

### A. Detection & Session — 김병찬
- Foreground Service and ongoing notification (remaining time)
- Unlock detection (`USER_PRESENT` receiver) and app-usage classification (`UsageEvents`)
- Allow List (F-03) and Refocus notification (F-13)
- Completion photo (F-08, CameraX & PhotoStampHelper)
- Earphone detection (F-17, `device_states`) & Flip to focus (F-18, `FaceDownDetector`)
- Earphone start suggestion (F-19, `EarphoneSuggestionReceiver`)
- Session Backup & Sync (F-20, `SessionBackupRemote`, bidirectional sync with tombstones)
- Stone mascot growth logic (`StoneGrowth`)
- Room schema & DAO design, Session repository functions

### B. Results, Report & AI — 김도이
- Early Stop screen (F-04, reason + memo)
- Wrap-up screen (F-05, results, Focus Timeline, reflection)
- Daily / weekly / monthly reports and statistics (MPAndroidChart)
- In-app Calendar (F-15, `CustomCalendarView`, `CalendarSessionAdapter`)
- AI recommendations and insights (F-06, Firebase AI Logic with rule-based fallback)
- Home AI recommendation card
- Stretching mission (F-12, `StretchMotionDetector`) & Vibration feedback (F-11)
- Demo Data Seeder (`DemoDataSeeder`) & debug controls
- System splash screen

### C. App Entry & UX — 김경윤
- Login & Auth (Google + email, Firebase Auth, sign-out flow & data clearing)
- Onboarding & step-by-step permission guide (usage access, notifications, camera, battery optimization)
- Prepare screen (F-01, subject, target time, one-line plan)
- Personal Board / Journal (F-16, `JournalActivity`, `FirestoreJournalRepository`, `JournalPostRemote`)
- App Widget (F-10, main entry point & session status refresh)
- Quick Settings tile (F-14, `FocusTileService`)
- Common navigation, shared bottom navigation layout, theme & system insets handling
- Git rules and project documentation

---

## Schedule

| Date | Milestone |
|---|---|
| 10/20 | Proposal presentation |
| 11/10 | Work-in-progress meeting |
| 11/29 | Feature freeze |
| 12/6 | Final presentation video, slides, and project submission |
| 12/8 | Team interview |

---

## Git Rules

### Branches

| Branch | Purpose | Example |
|---|---|---|
| `main` | Always builds and runs. **Never push directly.** | |
| `feature/<feature>` | Feature development | `feature/f01-prepare-screen` |
| `fix/<description>` | Bug fixes | `fix/tile-lock-screen` |
| `test/<test-id>` | Feasibility tests. **Never merged into `main`.** | `test/t8-tile` |

- One feature per branch. Keep branches small and merge them quickly.
- Reimplement anything learned in a `test/` branch inside a `feature/` branch.

### Commit Messages

Format: `type(scope): description`

- Types: `feat`, `fix`, `test`, `refactor`, `docs`, `chore`
- Example: `feat(F-01): add target time input to the prepare screen`
- **Commit small and often.** Pushing all of your code in a single day does not count as development history.

### Pull Requests

- Open a PR into `main` when your work is done.
- In the PR description, write what you did and how you tested it. If you used the agent, add the agent-log entry (e.g., `Agent log: W1 – Prepare screen`).
- The PR author merges their own PR.
- Use **"Create a merge commit"**. Do not squash, so each member's commit history is kept.
- Before merging, make sure the latest `main` builds.

### Do Not Change Without Team Agreement

- `gradle/libs.versions.toml`, `gradle/wrapper/gradle-wrapper.properties`, and the AGP version
- If you need a new library, tell the team first and add it in a separate PR.

### Avoiding Conflicts

- Pull `main` before you start working.
- Tell the team before editing shared files such as `AndroidManifest.xml` or the Room schema.

---

## Agent Usage

- **Use Android Studio Agent Mode (Gemini in Android Studio) only.** Other agent IDEs and coding agents (e.g., Antigravity, Cursor, Claude Code, Copilot) are not allowed for project code.
- **Review every change before accepting it.** Each member must be able to explain any part of the code in the team interview.
- Never commit secrets (API keys, access tokens, keystore passwords).

### Team Files

| File | Location |
|---|---|
| Agent rules | `AGENTS.md` (project root) |
| Team skills | `.agents/skills/` |
| MCP settings (tokens removed) | `docs/agent-tools/mcp.redacted.json` |
| Files hidden from the agent | `.aiexclude` (`local.properties`, `google-services.json`, keystore files) |
| Database Schema | `docs/schema.md` |

- Make sure `.gitignore` does not exclude `AGENTS.md`, `.agents/`, or other agent rule files.
- Each member adds their own MCP tokens locally.

### Individual Agent Logs

- Each member writes and submits their own weekly agent log. Logs are not stored in this repository.
- Record agent use per feature: goal, key prompts (in the language you used), and why each prompt worked or didn't.
- Never copy a teammate's log.


**FocusTrace — See when your focus breaks.**
