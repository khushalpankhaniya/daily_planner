# Document 1: Product Understanding & MVP Scope

## 1. Project Overview

**Daily Planner** (`com.example.dailyplanner`) is a native Android digital-paper planning application built with **Kotlin**, **Jetpack Compose (Material 3)**, **Room**, **Hilt**, **WorkManager**, **DataStore**, **Coil 3**, and **Supabase**.  
Instead of rigid, form-based to-do screens, the app combines printable-style planner layouts hosted dynamically on **Supabase** (background image artwork + JSON element coordinates) with direct in-place Android editing, offline-first persistence, calendar tracking, revision history, and scheduled local notifications.

---

## 2. Product Objective

1. Deliver a calm, tactile "write directly on a paper planner page" mobile experience for daily schedules, weekly spreads, habit trackers, journals, and vision boards.
2. Keep templates **100% backend-driven** so new planner designs, categories, and updates appear automatically from Supabase without shipping an APK update.
3. Guarantee **local-first reliability**: users can create, edit, save, check tasks, and manage reminders completely offline while background `WorkManager` sync uploads changes cleanly when connectivity returns.

---

## 3. Target Users

- **Students & Professionals** organizing daily time-blocked schedules, tasks, and deadlines.
- **Habit & Routine Builders** tracking recurring monthly habits (e.g., 31-day habit matrices) and weekly goals.
- **Visual & Reflective Planners** keeping daily journals, ratings, counters (such as water/focus trackers), and Vision Board collages with personal photos.

---

## 4. Problem Solved

Traditional mobile planner apps force users either into generic text lists that lose visual structure, or into static PDFs where text misaligns on small screens. Daily Planner solves this by:
- Rendering crisp template artwork paired with **template-defined JSON coordinate zones** (`CanvasZoneLayout`, `ZoomablePage`).
- Adapting input controls automatically to each zone type (inline borderless text fields on lines, checkboxes for checklists, `DatePickerDialog` for dates, `TimePicker` for times, photo picker for images).
- Supporting pinch-to-zoom (`1x–4x`), double-tap zoom, and automatic keyboard reveal (`revealZone`) so writing on small zones on a phone stays legible and accurate.

---

## 5. Main Application Functionality

1. **Startup & First-Launch Onboarding:** Branded AndroidX SplashScreen (`1.5s` max timeout) followed by a one-time 3-page Welcome carousel (`WelcomeScreen`) for brand-new installs.
2. **Dynamic Template Library (`TemplatesScreen`):** Fetches active templates from Supabase (`is_active = true`), caches metadata + validated JSON in Room, builds category tabs dynamically from live categories, supports combined search + category filtering, and previews template artwork before opening.
3. **Interactive Planner Editor (`EditorScreen`):** Renders 13 specialized element types (`text`, `lines`/`rows`, `checklist`, `schedule`, `habit`, `table`, `picker`, `counter`, `rating`, `date`, `time`, `image`, `area`) plus `UnknownElement` tolerance, with formatting toolbar, undo/redo, 1s draft auto-save, explicit revision commits, exit confirmation (`Save` / `Discard` / `Cancel`), and version history restore.
4. **Personal Dashboard (`HomeScreen`):** Dynamic morning/afternoon/evening greeting, completion progress ring for today's checklist tasks (clickable directly from Home), upcoming reminders, recent committed planners, and notification/background-data warning banners.
5. **Planner Management (`PlannersScreen`) & Monthly Calendar (`CalendarScreen`):** Dedicated filters (`All`, `In Progress`, `Completed`, `With Reminders`), edit/delete/rename flows, soft deletion cascading to linked reminders & alarms, and a Monday-first calendar grid showing color-coded planner and reminder indicators per day.
6. **Reminders & Notifications (`RemindersScreen`, `ReminderScheduler`, `NotificationHelper`):** General or planner-linked reminders (`None`, `Daily`, `Weekly`, `Monthly` recurrence), `AlarmManager` scheduling with exact/inexact fallback, lockscreen-private notifications with quick actions (**Open**, **Mark Completed**, **Dismiss**), reboot/timezone/force-stop reconciliation, and live Android permission recovery UI.
7. **Background Cloud Sync (`SyncRepository`, `SyncWorker`, `AuthRecoveryCoordinator`):** Anonymous Supabase Auth session management, Room transactional outbox queue ordered by foreign keys, automatic reconnect sync, and PostgreSQL error classification/recovery.

---

## 6. Core MVP Features

The implemented MVP focuses on proving the full end-to-end loop:
- **Open App → Welcome (first launch) → Home → Browse Backend Templates → Preview & Cache Template → Create & Edit Planner → Set Reminder → Explicit Save (Room + Outbox + History) → Sync to Supabase → Receive Alarm Notification → Open & Complete Items → Track on Calendar.**

---

## 7. Feature Classification (Actual Project Status)

### Must Have (Core Assignment Scope)
- Backend-driven template list, thumbnails, categories, and JSON schema (`TemplateRepository`, `TemplatesScreen`) — **Implemented**
- Template preview + validated download & offline Room cache (`TemplatePreviewScreen`, `TemplateValidator`) — **Implemented**
- Interactive multi-element Planner Editor with zoom, inline typing, checklists, schedule, habit grid, dates/times, formatting (`EditorScreen`, `ElementRegistry`) — **Implemented**
- Explicit Save, 1s working-copy draft isolation (`is_committed`), Exit dialog, and History snapshots (`EditorSaveCoordinator`, `EditorHistorySheet`) — **Implemented**
- Home dashboard, My Planners list, and Monthly Calendar (`HomeScreen`, `PlannersScreen`, `CalendarScreen`) — **Implemented**
- Reminders & Android Notifications with recurrence and permission handling (`RemindersScreen`, `ReminderScheduler`, `ReminderAlarmReceiver`) — **Implemented**
- Offline-first Room + Outbox + WorkManager sync with Supabase Anonymous Auth (`SyncRepository`, `SyncWorker`, `AuthRecoveryCoordinator`) — **Implemented**

### Should Have
- First-launch splash & 3-page onboarding (`MainActivity`, `StartupViewModel`, `WelcomeStore`, `WelcomeScreen`) — **Implemented**
- Vision Board shaped `area` containers accepting both clipped photos & text (`AreaElementView`) — **Implemented**
- Duplicate option identity (`selectedIndex`) for compact pickers like `"M T W T F S S"` (`PickerElement`) — **Implemented**
- `Today` & `This week (Monday start)` filters on `My Planners` (`PlannersScreen` currently provides `All`, `In Progress`, `Completed`, `With Reminders`) — **Missing**
- `"New planner"` button directly from `CalendarScreen` (`CalendarScreen` currently provides `"Add reminder"` with preset date) — **Missing**
- Remote upload of picked photos to Supabase `planner_assets` table (photos currently stay local in `filesDir/planner_images/`) — **Missing**

### Nice to Have / Out of Scope
- Freehand drawing / pen ink canvas (`draw`) — **Missing (Intentionally Excluded)**
- Movable/resizable/rotatable free-layer stickers (`sticker`, `move`, `resize`, `duplicate`) — **Missing (Intentionally Excluded)**
- Export/Save rendered planner page as gallery image (`save to gallery`) — **Missing (Intentionally Excluded)**

---

## 8. Actual Implemented Features vs. Partial vs. Missing Summary

- **Implemented:** Splash + first-launch Welcome, dynamic Supabase Templates + versioned `?v=` cache, Preview + strict schema validation (`TemplateValidator`), all 13 template zone renderers, EXIF-aware photo import (`<= 1600px` JPEG), formatting toolbar (5 Google Fonts, size, 8 colors, bold, italic, alignment, bullets, numbered lists), 50-step Undo/Redo on elements, 1s draft auto-save + `ON_STOP` flush + baseline dirty checking, Save/Discard/Cancel Exit dialog, 20-version `planner_history` viewer & restore, Home today-task toggling, My Planners soft delete + reminder cascade, Calendar monthly navigation, General/Planner reminders + Monthly/Weekly/Daily/None alarms + permission restoration reconciliation, Anonymous Auth + RLS-compliant Supabase outbox sync.
- **Partially Implemented:**
  - *Add text / images:* Works inside template-defined zones (`text`, `lines`, `image`, `area`), not as free-floating user-added layers.
  - *Delete:* Supports deleting saved planners, reminders, and images inside `area`/`image` zones; cannot delete template-defined zones.
  - *Undo/Redo:* Tracks element and style mutations, but does not track title edits (`EditorViewModel.updateTitle`), records text changes per emission, and hides toolbar on non-text taps.
  - *Reminders completion:* Fired one-time reminders stay in `"Overdue"` until completed via notification action or UI checkbox rather than auto-completing on ring.
  - *Offline & sync polish:* Outbox does not enforce a max-retry cap on permanent non-22P02 errors, and the Editor overflow menu relies on `friendlySyncMessage()` for user text while `Open app` template update (`NeedsAppUpdate`) shows a generic error string.
- **Intentionally Excluded / Missing:** Freehand drawing (`draw`), free-layer stickers (`sticker`), dragging/moving (`move`), resizing (`resize`), element/planner duplication (`duplicate`), gallery image export (`save to gallery`), `planner_assets` cloud image upload, `My Planners` `Today`/`This week` filters, and `Calendar` `"New planner"` shortcut.

---

## 9. Assumptions & Limitations

1. **Portrait-first shell with Editor rotation:** `MainActivity` locks orientation to portrait (`AndroidManifest.xml`), while `EditorScreen` temporarily unlocks `SCREEN_ORIENTATION_SENSOR` (useful for landscape Habit Tracker templates) and restores portrait when leaving.
2. **Local-only user photos:** User-imported photos are stored in internal app storage (`context.filesDir/planner_images/<uuid>.jpg`) without uploading binaries to Supabase Storage or populating `planner_assets`; reinstalling the app or switching devices will not carry image binaries over.
3. **Device power-management limits:** `DeviceRestrictionHelper.isIgnoringBatteryOptimizations()` checks standard Android Doze exemption, which cannot detect manufacturer-specific background killers (e.g., ColorOS/MIUI/One UI sleeping-app lists).
4. **Live device runtime verification pending:** Unit tests (`90/90` passing on JVM) cover domain logic, sync recovery, templates, history, and permissions; physical device execution (`connectedDebugAndroidTest`) was blocked during QA by a locked phone screen (`NOT VERIFIED` on-device).

---

## 10. Why This MVP Approach Works Well

Instead of spending engineering time building fragile freehand Canvas graphics that compete with text legibility on small phone screens, this MVP focuses on **deterministic backend templates + native Material 3 Compose inputs + local-first Room/Outbox reliability**. This guarantees:
- Evaluators or content creators can add a brand-new template on Supabase with zero Kotlin changes.
- Users never lose edits or reminders offline or during app kills (`is_committed` + `baseline_snapshot_json` + `outbox`).
- Clear architectural boundaries (`UI -> ViewModel -> Repository -> Room / WorkManager / Supabase`) make every feature easy to test, maintain, and extend cleanly.
