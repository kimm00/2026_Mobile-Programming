# AGENTS.md — FocusTrace

Android app that records phone use during a focus session. **Kotlin + XML Views + Material 3** (no Compose).
Before coding, read `docs/schema.md` (data) or `README.md` (project info) when relevant.

## UI
- Build every screen with an XML layout in res/layout. Do not use Jetpack Compose or create views in Kotlin code.
- Access views with View Binding (as taught in class). Do not use findViewById.

## Architecture

### Packages
| Package | What goes here |
|---|---|
| `ui/` | Activities and screens, including the calendar screen and `report/` subpackage |
| `data/db/` | Room entities, DAOs, `AppDatabase` |
| `data/repo/` | Repositories (the only way screens reach data) |
| `data/remote/` | Firestore clients: personal board (Journal), session backup |
| `data/model/` | Plain data classes for screens and reports (not Room entities) |
| `domain/` | Pure Kotlin calculations, e.g. `ReportCalculator` |
| `detection/` | `FocusService`, `EpisodeAnalyzer`, receivers (screen, earphone) |
| `ai/` | AI requests and responses |
| `widget/` | App widget |
| `tile/` | Quick Settings tile |
| `mission/` | Stretching mission |
| `sample/` | Sample data for development only |

### Rules
- Screens call Repository functions only, never a DAO or Firestore directly.
- `detection/` writes episodes, device states, and refocus alerts through `SessionDao` directly. Session start and end go through the repository.
- Use coroutines for database and network work, and Flow for data that screens observe.
- `EpisodeAnalyzer` and everything in `domain/` are pure Kotlin (no Android imports).
- Changes to entities, DAOs, or `AppDatabase` need A's review (Room schema owner).

## Detection rules (tested on device — do not change without a new test)
1. Unlock = `ACTION_USER_PRESENT`, receiver registered with `ContextCompat.RECEIVER_EXPORTED` (NOT_EXPORTED does not receive it).
2. Episode = unlock → `ACTION_SCREEN_OFF`. Analyze 1.5 s after screen off, reading usage events from 1 s before unlock.
3. App time = its `ACTIVITY_RESUMED` → next app's resume, clipped to unlock time. Merge consecutive same app.
4. Exclude FocusTrace, home launcher, `com.android.systemui`.
5. App resumed within 0.5 s of unlock = auto. Auto app left within 2 s = pass (not counted). User-opened apps always count.
6. Kind: none counted → `UNLOCK_ONLY`; only allowed → `ALLOWED_ONLY`; else → `CHECK`.
7. Session start counts as unlock. Start/end episodes with only FocusTrace are not saved.
8. Foreground Service type `specialUse`, started only through `startSession` (START button, widget, or tile), never on its own.

## Session rules
- Only one session can be RUNNING. `startSession` closes any leftover RUNNING session as UNFINISHED.
- At the goal time, FocusService ends the session as COMPLETED with `endAt = startAt + goalMinutes`. Before that, only Early Stop can end it.
- To end a session: stop FocusService, wait for RESULT_OK (last episode saved), then call `endSession`.
- `endSession` returns without error if the session is missing or no longer RUNNING.
- The running session is the RUNNING row in the database, not a value held in memory.
- FocusService follows that row: it switches on START with a new session id and resumes it after a restart.
- Opening the app while a session is RUNNING goes to that session, not to Prepare.
- Screens get the repository with `context.sessionRepository` instead of creating one.

## Dependencies & secrets
- Allowed: AndroidX, Material 3, Room, Firebase Auth, Credential Manager (Google Sign-In), Firebase AI Logic, Firebase Firestore, MPAndroidChart, CameraX. (Note: WorkManager is currently not included/used). Ask before adding others.
- New permissions (e.g. `BLUETOOTH_CONNECT` for F-17) change the shared manifest. Ask before adding them.
- Never commit or print keys, tokens, or passwords.

## Firestore
- Personal board / Journal posts: `users/{uid}/posts`. Each user reads and writes only their own posts. Linked with local sessions via `journalPostId`.
- Session backup & sync: when a session ends and the user is logged in, `uploadSession` backs up session metadata and details (including events, app usages, device states, stretch mission, plan, reflection, photo state) to `users/{uid}/sessions`.
- Restore & Sync: syncs with `users/{uid}/sessions` and deleted session tombstones in `users/{uid}/deleted`.
- Deleting a session in the app also deletes its Firestore backup via `remote.deleteSessionBackup(uid, startAt)` and writes a tombstone to `users/{uid}/deleted`.
- Repositories call Firestore through `data/remote/`. Screens never call Firestore directly.

## Features
Prompts refer to these IDs. Build only the feature the prompt names.
- F-01 Prepare & session: subject, target time, one-line plan → START; remaining time on the session screen and in the ongoing notification; ends automatically at the goal time (COMPLETED); no pause
- F-02 Detection: unlock + app usage → `CHECK` / `ALLOWED_ONLY` / `UNLOCK_ONLY` (see Detection rules)
- F-03 Allow List: user picks study apps; recorded but not counted
- F-04 Early Stop: reason + optional memo
- F-05 Wrap-up & Report: session result, Focus Timeline, reflection; daily/weekly/monthly stats (MPAndroidChart)
- F-06 AI Insight: Gemini via Firebase AI Logic, rule-based fallback, home recommendation card
- F-08 Completion photo (CameraX) + share intent
- F-09 Weekly Report (WorkManager) — not implemented (no WorkManager dependency)
- F-10 App Widget: start session, remaining time, today's phone checks
- F-11 Vibration on each stretch — implemented (`Vibrator` API in FinishActivity & FocusService)
- F-12 Stretching mission: 10 arm stretches with the accelerometer, skippable
- F-13 Refocus alert: same non-allowed app over 3 min → one notification
- F-14 Quick Settings tile: start a session
- F-15 Calendar: in-app CalendarView in Report that marks study days; tap a day to list its sessions
- F-16 Personal board / Journal: the user's own posts (e.g. study notes) in Firestore; create, read, update, delete; requires login (`JournalActivity`)
- F-17 Earphone detection: record Bluetooth earphone (e.g. AirPods) connect/disconnect during a session in `device_states`
- F-18 Flip to focus: record when the phone lies face down during a session in `device_states`
- F-19 Earphone start suggestion: when earphones connect and no session is running, suggest starting one (opt-in, at most once every few hours)
- F-20 Session backup & restore: Firestore upload when a session ends; restore and sync on a new phone / reinstall
