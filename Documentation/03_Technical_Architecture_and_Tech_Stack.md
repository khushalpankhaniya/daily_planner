
# Document 3: Technical Architecture & Tech Stack

## 1. High-Level Application Architecture

Daily Planner follows a **Single-Activity, Local-First MVVM + Repository Architecture**. It uses Hilt for dependency injection, Room (`SQLite`) as the local source of truth for application data, WorkManager with an outbox table for background cloud synchronization, and Supabase as the backend.

The architecture is designed to keep the main planner features available offline while synchronizing local changes when an internet connection becomes available.

```mermaid
flowchart LR
    UI["Jetpack Compose Screens<br/>Home, Templates, Preview, Editor,<br/>Planners, Calendar, Reminders, Welcome"]

    VM["@HiltViewModel Classes<br/>HomeViewModel, EditorViewModel,<br/>PlannersViewModel, CalendarViewModel,<br/>ReminderViewModel, StartupViewModel"]

    Repo["Repositories<br/>SyncRepository, TemplateRepository,<br/>ReminderRepository"]

    Room["Room Database<br/>daily_planner.db<br/>templates, planners, reminders,<br/>planner_history, outbox"]

    WM["WorkManager<br/>SyncWorker via HiltWorkerFactory"]

    Alarm["AlarmManager + BroadcastReceivers<br/>ReminderScheduler,<br/>ReminderAlarmReceiver,<br/>ReminderBootReceiver"]

    Supa["Supabase Backend<br/>Auth, PostgREST Tables,<br/>Templates Storage Bucket"]

    UI --> VM
    VM --> Repo
    VM --> Room
    Room --> UI
    Repo --> Room
    Repo --> WM
    Repo --> Alarm
    WM --> Repo
    Repo --> Supa
```

### Main Architectural Responsibilities

| Layer / Component | Responsibility |
|---|---|
| UI Layer | Displays screens and handles user interactions using Jetpack Compose. |
| ViewModel Layer | Manages screen state and coordinates user actions. |
| Repository Layer | Handles data operations, local transactions, and cloud synchronization. |
| Room Database | Stores templates, planners, reminders, history, and pending sync operations. |
| WorkManager | Runs background synchronization when network constraints are satisfied. |
| AlarmManager | Schedules local reminder notifications. |
| Supabase | Provides authentication, cloud database operations, and template assets. |
| Hilt | Provides dependency injection across application components. |

---

## 2. Technology Stack

The following versions are listed in the project configuration files, including `gradle/libs.versions.toml` and `app/build.gradle.kts`.

| Technology | Version | Purpose |
|---|---|---|
| Kotlin | `2.2.10` | Primary programming language. |
| Android Gradle Plugin (AGP) | `9.5.3` | Android build configuration and packaging. |
| KSP | `2.3.15` | Annotation processing for dependencies such as Room and Hilt. |
| Jetpack Compose + Material 3 | Compose BOM `2026.02.01` | Declarative UI development and Material Design components. |
| Navigation Compose | `2.10.2` | Single-activity navigation using `NavHost` and `PlannerRoutes`. |
| AndroidX Core SplashScreen | `1.2.0` | Android splash-screen integration using `installSplashScreen`. |
| Hilt | `2.61` / `1.4.0` | Dependency injection for repositories, ViewModels, DAOs, and workers. |
| Room | `2.8.5` | Local SQLite database, reactive queries, transactions, and migrations. |
| Preferences DataStore | `1.3.0` | Stores lightweight preferences such as the welcome-screen completion state. |
| WorkManager | `2.12.0` | Background synchronization with network constraints and retry support. |
| Supabase Kotlin SDK | BOM `3.6.0` | Anonymous authentication and PostgREST database operations. |
| Ktor Android | `3.4.3` | HTTP requests for downloading template JSON. |
| Coil 3 | `3.4.0` | Asynchronous loading of template thumbnails and planner background images. |
| kotlinx.serialization | Kotlin `2.2.10` | JSON serialization and deserialization for planner elements and sync payloads. |

---

## 3. MVVM, Dependency Injection & Repository Layers

### 3.1 ViewModel Layer

ViewModels manage screen-related state and communicate with repositories and data sources.

The application primarily uses `StateFlow`, Room `Flow` queries, `combine()`, and `stateIn()` to provide reactive UI updates.

| ViewModel | Responsibility |
|---|---|
| `StartupViewModel` | Coordinates startup readiness and welcome-screen state using `StartupCoordinator` and `WelcomeStore`. |
| `HomeViewModel` | Combines committed planners, templates, reminders, current date, permission state, and sync counts for the Home screen. |
| `PlannersViewModel` | Provides committed planners and coordinates soft deletion and local reminder-alarm cancellation. |
| `CalendarViewModel` | Converts committed planners and reminders into monthly calendar summaries. |
| `ReminderViewModel` | Validates reminder drafts, saves reminders, and manages permission and restriction states. |
| `EditorViewModel` | Manages the active planner document, editor state, undo/redo, save coordination, and planner history. |

### 3.2 Repository Layer

Repositories separate data operations from UI components.

**SyncRepository**
- Handles local Room transactions.
- Manages the outbox synchronization queue.
- Uploads planners, reminders, and history to Supabase.
- Handles synchronization errors and retry operations.
- Registers network reconnect triggers.

**TemplateRepository**
- Fetches active template metadata from Supabase.
- Downloads template JSON.
- Validates template data.
- Maintains the local template cache.
- Preserves cached data when network refresh fails.

**ReminderRepository**
- Handles reminder persistence and related data operations.

**ReminderScheduler**
- Schedules and cancels local reminder alarms.

**AuthRecoveryCoordinator**
- Resolves the current Supabase authentication session.
- Handles recoverable session errors.
- Checks the expected user identity during session recovery.

### 3.3 Dependency Injection with Hilt

The application uses Hilt to provide shared dependencies.

- `DatabaseModule` is installed in `SingletonComponent`.
- It provides `PlannerDatabase` and five DAOs:
  - `TemplateDao`
  - `PlannerDao`
  - `ReminderDao`
  - `OutboxDao`
  - `PlannerHistoryDao`
- Repositories and supporting services use constructor injection.
- `PlannerApp` implements `Configuration.Provider` and provides `HiltWorkerFactory`.
- This allows WorkManager to create workers that require injected dependencies, including `SyncWorker`.

---

## 4. Application Startup & Initialization

### 4.1 Application-Level Initialization

During `PlannerApp.onCreate()`:

1. `NotificationHelper.ensureNotificationChannel(this)` ensures that the `planner_reminders` notification channel exists with high importance.
2. `syncRepository.registerNetworkReconnectTrigger()` registers a network callback to detect connectivity changes.
3. An application-scoped background coroutine performs initialization:
   - Runs `syncRepository.migrateLegacyNonUuidIds()`.
   - Calls `syncRepository.ensureAuthenticatedUserId()`.
   - Enqueues an immediate synchronization request.
   - Runs `reminderScheduler.reconcileAll()` to reconcile stored reminders with scheduled alarms.

### 4.2 Activity-Level Initialization

During `MainActivity.onCreate()`:

1. AndroidX SplashScreen is installed before `super.onCreate()`.
2. The splash screen remains visible until `startupViewModel.ready` indicates that startup is complete.
3. Notification intent extras are checked for reminder and planner deep links.
4. `onNewIntent()` handles new notification intents when the activity uses `singleTop` launch mode.
5. `AppRoot` waits for the welcome preference to load:
   - If a notification deep link is present, the app routes to the main application shell and marks the welcome screen as seen.
   - If the welcome screen has not been completed, it opens `WelcomeScreen`.
   - Otherwise, it opens `PlannerAppShell`.

---

## 5. Offline-First Data Flow & Background Synchronization

Room is the local source of truth. User changes are saved locally first, allowing the UI to update without waiting for a cloud request.

### 5.1 Synchronization Flow

```mermaid
flowchart TD
    Mutation["User Action<br/>Save Planner / Save Reminder / Delete / Update Task"]

    Transaction["SyncRepository<br/>Room Transaction"]

    LocalWrite["Update Local Tables<br/>Planners / Reminders / History"]

    Queue["Add or Collapse Outbox Operation"]

    Work["Enqueue Unique WorkManager Sync<br/>NetworkType.CONNECTED"]

    Worker["SyncWorker"]

    Session["Resolve Supabase Session"]

    Upload["Upload in Dependency Order<br/>Planners → Reminders → History"]

    Pull["Initial Remote Pull<br/>When Local Data and Outbox Are Empty"]

    Mutation --> Transaction
    Transaction --> LocalWrite
    Transaction --> Queue
    Queue --> Work
    Work --> Worker
    Worker --> Session
    Session --> Upload
    Upload --> Pull
```

### 5.2 When Internet Is Available

1. The user's change is saved in Room.
2. A corresponding operation is added to the outbox.
3. Older queued operations for the same entity can be collapsed using `OutboxDao.enqueueCollapsed()`.
4. WorkManager schedules synchronization with a connected-network constraint.
5. The worker resolves the Supabase session.
6. Pending operations are processed in dependency order:
   - Planners
   - Reminders
   - Planner history

Normal queued changes use a short debounce, while selected startup and explicit synchronization paths can trigger immediate work.

### 5.3 When Internet Is Unavailable

- Screens continue reading and writing local Room data.
- Changes remain in the outbox until they can be synchronized.
- Network `IOException` failures are recorded as transient offline errors.
- The sync error can be displayed as `Waiting for internet connection`.
- WorkManager waits until the `NetworkType.CONNECTED` constraint is satisfied.
- A `ConnectivityManager.NetworkCallback` also helps trigger synchronization after reconnection.

### 5.4 App Process Termination and Reopening

- Room data and outbox records remain stored locally.
- WorkManager requests are persisted by the WorkManager system.
- When the app is opened again, `PlannerApp.onCreate()` enqueues an immediate sync and reconciles reminder alarms.

### 5.5 Synchronization Error Handling

| Error | Handling |
|---|---|
| Expired or invalid authentication session | The recovery coordinator can attempt one recoverable session refresh during a sync pass while checking the expected user identity. |
| RLS authorization error (`42501`) | A non-expired authorization failure is recorded as an authorization error. The app does not replace the current user with a new anonymous account as a recovery shortcut. |
| Invalid UUID (`22P02`) | The affected outbox item is marked as a permanent failure. |
| Foreign-key violation (`23503`) | The sync process can attempt to upload the parent planner before retrying the dependent item. |
| Network failure | The operation remains queued for a later retry. |

---

## 6. Template Download & Caching Architecture

`TemplateRepository` manages the template catalog and its local cache.

### 6.1 Fetching Template Metadata

When the Templates screen opens or the user refreshes the list:

1. `TemplateRepository.refresh()` requests active template rows from Supabase `templates`.
2. The query filters for `is_active = true`.
3. Results are ordered by `sort_order`.
4. The returned metadata is saved to Room through `TemplateDao.replaceSynced()`.

### 6.2 Preserving Cached Template Data

When template metadata is refreshed:

- Existing cached JSON is preserved where applicable.
- `cachedJsonVersion` is preserved.
- The stored `aspectRatio` is preserved where applicable.
- Templates removed or deactivated on the server are removed from the local catalog.
- If a network refresh fails, existing Room cache data remains available.

### 6.3 Downloading and Validating Template JSON

`resolveAndCacheTemplateJson()` follows this process:

1. Checks the in-memory `validatedMemoryCache`.
2. Checks Room for cached JSON whose `cachedJsonVersion` matches the current server version.
3. If a matching cache entry is unavailable, downloads the versioned template JSON using Ktor.
4. Parses and validates the downloaded data using `TemplateValidator.parseAndValidate()`.
5. Saves the JSON to the cache only after validation succeeds.

The supplied implementation validates supported schema versions, canvas dimensions, and element data. Invalid downloads are rejected rather than replacing a previously valid cached JSON document.

### 6.4 Versioned Asset URLs

Template JSON, thumbnails, and background image URLs include a version query parameter:

`?v=<version>`

This helps prevent stale assets from being served from the image cache after a template version changes.

---

## 7. Authentication & Security Design

### 7.1 Supabase Authentication

- The application uses Supabase anonymous authentication.
- `SupabaseProvider.client` configures the Supabase Auth and PostgREST clients.
- Backend configuration values are supplied through build-time configuration.
- The Android client uses the public publishable/anonymous key.
- The privileged `service_role` key is not intended to be included in the application.
- Session recovery checks the expected user identity to avoid unintentionally replacing an existing anonymous user.

### 7.2 Local Backup Settings

The supplied project configuration sets:

- `android:allowBackup="false"`
- Backup and data-extraction rules that exclude application data categories such as files, databases, shared preferences, and external data.

These settings help prevent application data from being included in standard Android backup operations.

### 7.3 Network Transport

- The supplied manifest does not enable cleartext traffic.
- The application's configured backend and template asset URLs use HTTPS.

### 7.4 Backend Access Control

User-owned cloud records are associated with the authenticated Supabase user ID.

The backend is expected to enforce access through Row Level Security (RLS), while the client includes the active user ID when creating or querying user-owned records.

---

## 8. Draft, Auto-Save & History Architecture

### 8.1 Working Copy vs. Committed Planner

The application separates a planner working copy from a planner that the user has explicitly saved.

- New planners begin with `isCommitted = false`.
- A baseline snapshot is stored to support dirty-state detection and Discard recovery.
- A committed planner remains visible in committed-planner queries while it is being edited.
- `PlannerDao.observeCommitted()` filters records using `is_committed = 1`.

This keeps uncommitted new drafts out of the Home, My Planners, Calendar, and reminder planner-selection views.

### 8.2 Auto-Save and Save Coordination

- The editor persists working-copy changes using a one-second debounce.
- `EditorSaveCoordinator` uses a persistence mutex and sequence/session tracking to coordinate saves.
- Lifecycle stop handling can flush pending changes.
- Explicit Save and Discard operations are coordinated with pending auto-save work to reduce the risk of an older write replacing newer editor content.

### 8.3 Explicit Save and Revision History

When the user explicitly saves a planner:

1. The planner revision is incremented.
2. The planner is marked as committed.
3. The baseline snapshot is cleared.
4. A history snapshot is added.
5. Older local history entries are pruned so that up to 20 revisions are retained per planner.
6. Planner and history operations are queued for cloud synchronization.

---

## 9. AlarmManager & Permission Architecture

### 9.1 Scheduling Reminders

`ReminderScheduler` schedules local reminders using Android `AlarmManager`.

- Existing pending intents for the reminder are cancelled before a replacement alarm is scheduled.
- When exact-alarm access is available, the scheduler uses `setExactAndAllowWhileIdle()`.
- If exact-alarm access is unavailable or scheduling throws a `SecurityException`, the scheduler falls back to `setAndAllowWhileIdle()`.
- Reminder records are persisted in Room independently of whether exact scheduling succeeds.

### 9.2 Alarm Reconciliation

`ReminderBootReceiver` handles relevant system events, including:

- `BOOT_COMPLETED`
- `TIME_CHANGED`
- `TIMEZONE_CHANGED`
- `MY_PACKAGE_REPLACED`
- `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` (where supported)

The application also reconciles alarms during startup and when relevant screens refresh their permission state.

### 9.3 Notification and Device Restriction Checks

`NotificationHelper` and `DeviceRestrictionHelper` check relevant Android system settings:

- Notification runtime permission (`POST_NOTIFICATIONS`, where applicable).
- Whether app notifications are enabled.
- Notification-channel importance.
- Exact-alarm permission state.
- Standard Android battery-optimization state.
- Android Data Saver restriction state.

The UI can show warnings and provide links to relevant Android Settings screens.

These checks cover the standard Android APIs used by the application. Device manufacturers may apply additional battery-management restrictions that are not fully detectable through these checks.

---

## 10. Architecture Summary

Daily Planner combines a local-first Android architecture with cloud synchronization and native reminder scheduling.

| Technology / Component | Role in the Application |
|---|---|
| Jetpack Compose | Builds the application screens and planner editor UI. |
| MVVM | Separates UI state management from application operations. |
| Repository Pattern | Organizes local and remote data operations. |
| Hilt | Provides dependency injection. |
| Room | Stores local application data and supports offline usage. |
| WorkManager | Runs retryable background synchronization. |
| Outbox Pattern | Stores pending cloud operations until synchronization succeeds. |
| Supabase | Provides authentication, cloud database access, and template assets. |
| AlarmManager | Schedules local reminder alarms. |
| DataStore | Stores lightweight application preferences. |
| Coil 3 | Loads template and planner images asynchronously. |
| Ktor | Downloads template JSON from Supabase Storage. |

This architecture allows core planner operations to continue locally when the network is unavailable, while queued changes can be synchronized when connectivity becomes available.
