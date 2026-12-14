
# Document 4: Database Schema & API Documentation

## 1. Introduction

Daily Planner uses **Room (SQLite)** for local data storage and **Supabase** for cloud authentication, database operations, and template storage.

The application follows a local-first approach:

- Room stores application data locally.
- User changes are saved locally before cloud synchronization.
- An outbox table stores pending synchronization operations.
- WorkManager processes pending operations when internet connectivity is available.
- Supabase stores synchronized planner data and provides the template catalog.

The application does not use a separate custom REST API server. It communicates with Supabase through the Supabase Kotlin SDK and Ktor HTTP requests for template downloads.

---

# A. Local Room Database

## 2. Database Overview

| Property | Details |
|---|---|
| Database Class | `PlannerDatabase` |
| Package | `com.example.dailyplanner.core.data.local` |
| Database File | `daily_planner.db` |
| Database Version | `7` |
| Database Engine | SQLite |
| Persistence Library | Android Room |
| Serialization | kotlinx.serialization |
| Type Converters | None |

Structured data such as planner canvas information, elements, baseline snapshots, and history content is serialized using `PlannerJson` and stored in SQLite `TEXT` columns.

## 3. Local Entity Relationship Diagram

```mermaid
erDiagram
    templates {
        TEXT id PK
        TEXT name
        TEXT category
        TEXT description
        INTEGER version
        TEXT thumbnail_url
        TEXT template_url
        INTEGER sort_order
        REAL aspect_ratio
        TEXT cached_json
        INTEGER cached_json_version
    }

    planners {
        TEXT id PK
        TEXT template_id
        INTEGER template_version
        TEXT title
        TEXT planner_date
        TEXT canvas_json
        TEXT elements_json
        INTEGER revision
        INTEGER updated_at
        INTEGER created_at
        INTEGER is_committed
        TEXT baseline_snapshot_json
    }

    reminders {
        TEXT id PK
        TEXT planner_id
        TEXT title
        TEXT description
        INTEGER scheduled_at
        TEXT time_zone_id
        TEXT repeat_type
        INTEGER repeat_interval
        INTEGER is_notification_enabled
        INTEGER is_completed
        INTEGER is_active
        INTEGER created_at
        INTEGER updated_at
    }

    planner_history {
        TEXT id PK
        TEXT planner_id
        INTEGER revision
        TEXT content_json
        INTEGER saved_at
    }

    outbox {
        INTEGER id PK
        TEXT entity
        TEXT entity_id
        TEXT operation
        TEXT payload_json
        INTEGER created_at
        INTEGER attempts
        TEXT last_error
        INTEGER failed_permanent
    }

    templates ||--o{ planners : "template reference"
    planners ||--o{ reminders : "optional planner link"
    planners ||--o{ planner_history : "revision snapshots"
    planners ||--o{ outbox : "queued operations"
    reminders ||--o{ outbox : "queued operations"
    planner_history ||--o{ outbox : "queued operations"
```

**Note:** The Room entities do not declare SQLite foreign-key constraints. This allows local offline operations and synchronization ordering to be handled by application logic and `SyncRepository` transactions.

---

## 4. Local Database Tables

### 4.1 Templates Table

**Entity:** `TemplateEntity.kt`

**Purpose:** Stores template metadata and cached template JSON for offline access.

| Column | Type | Description |
|---|---|---|
| `id` | TEXT (PK) | Unique template identifier. |
| `name` | TEXT | Template display name. |
| `category` | TEXT | Template category. |
| `description` | TEXT? | Optional template description. |
| `version` | INTEGER | Current server template version. |
| `thumbnail_url` | TEXT? | Template thumbnail URL. |
| `template_url` | TEXT? | Template JSON URL. |
| `sort_order` | INTEGER | Display ordering. |
| `aspect_ratio` | REAL? | Template canvas aspect ratio. |
| `cached_json` | TEXT? | Locally cached template JSON. |
| `cached_json_version` | INTEGER? | Version of cached template JSON. |

**DAO:** `TemplateDao.kt`

Main operations:

- `observeAll()` – Observes all locally stored templates.
- `getAll()` – Retrieves all templates.
- `getById(id)` – Retrieves a template by ID.
- `upsert(template)` – Inserts or updates a template.
- `upsertAll(templates)` – Inserts or updates multiple templates.
- `updateCachedJson(...)` – Updates cached template JSON.
- `deleteMissingIds(ids)` – Removes templates not present in the supplied IDs.
- `deleteAll()` – Removes all template records.
- `replaceSynced(incoming)` – Transactionally replaces synchronized metadata while preserving applicable cached data.

### 4.2 Planners Table

**Entity:** `PlannerEntity.kt`

**Purpose:** Stores planner documents, including uncommitted working drafts and explicitly saved planners.

| Column | Type | Description |
|---|---|---|
| `id` | TEXT (PK) | Unique planner UUID. |
| `template_id` | TEXT | Associated template ID. |
| `template_version` | INTEGER | Template version used to create the planner. |
| `title` | TEXT | Planner title. |
| `planner_date` | TEXT | Planner date in ISO `YYYY-MM-DD` format. |
| `canvas_json` | TEXT | Serialized canvas configuration. |
| `elements_json` | TEXT | Serialized planner elements. |
| `revision` | INTEGER | Planner revision number. |
| `updated_at` | INTEGER | Last update timestamp. |
| `created_at` | INTEGER | Creation timestamp. |
| `is_committed` | INTEGER | `0` = working draft, `1` = explicitly saved planner. |
| `baseline_snapshot_json` | TEXT? | Previous planner snapshot used for dirty checking and Discard recovery. |

**DAO:** `PlannerDao.kt`

Main operations:

- `observeCommitted()` – Observes explicitly saved planners.
- `getCommitted()` – Retrieves committed planners.
- `committedCount()` – Counts committed planners.
- `observeAll()` – Observes all planners, including drafts.
- `getAll()` – Retrieves all planners.
- `count()` – Counts all planner records.
- `getById(id)` – Retrieves a planner by ID, including drafts.
- `upsert(planner)` – Inserts or updates a planner.
- `deleteById(id)` – Deletes a planner by ID.

**Important:** `observeCommitted()` filters records using `is_committed = 1`. This prevents uncommitted new drafts from appearing in committed-planner lists.

### 4.3 Reminders Table

**Entity:** `ReminderEntity.kt`

**Purpose:** Stores general reminders and reminders linked to planners.

| Column | Type | Description |
|---|---|---|
| `id` | TEXT (PK) | Unique reminder UUID. |
| `planner_id` | TEXT? | Optional linked planner ID. `NULL` means a general reminder. |
| `title` | TEXT | Reminder title. |
| `description` | TEXT? | Optional reminder description. |
| `scheduled_at` | INTEGER | Scheduled time in epoch milliseconds. |
| `time_zone_id` | TEXT | Time-zone identifier. |
| `repeat_type` | TEXT | `NONE`, `DAILY`, `WEEKLY`, or `MONTHLY`. |
| `repeat_interval` | INTEGER | Repeat interval. |
| `is_notification_enabled` | INTEGER | Whether notification delivery is enabled. |
| `is_completed` | INTEGER | Whether the reminder is completed. |
| `is_active` | INTEGER | Whether the reminder is active. |
| `created_at` | INTEGER | Creation timestamp. |
| `updated_at` | INTEGER | Last update timestamp. |

**DAO:** `ReminderDao.kt`

Main operations:

- `observeAll()` – Observes all reminders.
- `observeForPlanner(plannerId)` – Observes reminders linked to a planner.
- `getAll()` – Retrieves all reminders.
- `getById(id)` – Retrieves a reminder by ID.
- `upsert(reminder)` – Inserts or updates a reminder.
- `deleteById(id)` – Deletes a reminder.
- `deleteForPlanner(plannerId)` – Deletes reminders linked to a planner.

### 4.4 Planner History Table

**Entity:** `PlannerHistoryEntity.kt`

**Purpose:** Stores snapshots of explicitly saved planner revisions.

| Column | Type | Description |
|---|---|---|
| `id` | TEXT (PK) | Unique history record UUID. |
| `planner_id` | TEXT | Associated planner ID. |
| `revision` | INTEGER | Planner revision number. |
| `content_json` | TEXT | Serialized planner snapshot. |
| `saved_at` | INTEGER | Snapshot creation timestamp. |

**Index:** `(planner_id, saved_at)`

**DAO:** `PlannerHistoryDao.kt`

Main operations:

- `observeForPlanner(plannerId)` – Observes history ordered by latest saved revision.
- `insert(entry)` – Inserts a history snapshot.
- `pruneForPlanner(plannerId, keepCount = 20)` – Keeps the latest 20 revisions.
- `deleteForPlanner(plannerId)` – Deletes history records for a planner.

### 4.5 Outbox Table

**Entity:** `OutboxEntity.kt`

**Purpose:** Stores pending cloud synchronization operations when local data changes.

| Column | Type | Description |
|---|---|---|
| `id` | INTEGER (PK) | Auto-generated operation ID. |
| `entity` | TEXT | Entity type: `planner`, `reminder`, or `history`. |
| `entity_id` | TEXT | ID of the affected entity. |
| `operation` | TEXT | Operation type: `upsert` or `delete`. |
| `payload_json` | TEXT? | Serialized operation payload. |
| `created_at` | INTEGER | Operation creation timestamp. |
| `attempts` | INTEGER | Number of synchronization attempts. |
| `last_error` | TEXT? | Last synchronization error. |
| `failed_permanent` | INTEGER | Indicates a permanent failure. |

**Index:** `(entity, entity_id)`

**DAO:** `OutboxDao.kt`

Main operations:

- `getPendingInDependencyOrder()` – Retrieves pending operations in dependency order.
- `observePendingCount()` – Observes the pending operation count.
- `observePermanentFailureCount()` – Observes permanent failures.
- `observeLastError()` – Observes the latest synchronization error.
- `recordFailure(...)` – Records a failed synchronization attempt.
- `enqueueCollapsed(item)` – Replaces older queued operations for the same entity and entity ID.

**Synchronization order:**

1. Planners
2. Reminders
3. Planner history

This order helps ensure that dependent records are uploaded after their parent planner.

---

## 5. Room Database Migrations

The database currently uses schema version `7`.

| Migration | Changes |
|---|---|
| `MIGRATION_1_2` | Added `cached_json` and `cached_json_version` columns to the templates table. |
| `MIGRATION_2_3` | Created the planners table. |
| `MIGRATION_3_4` | Added `created_at` to planners, backfilled existing values from `updated_at`, and created the reminders table. |
| `MIGRATION_4_5` | Created the outbox and planner_history tables with indexes. |
| `MIGRATION_5_6` | Added `aspect_ratio` to templates and `is_committed` and `baseline_snapshot_json` to planners. |
| `MIGRATION_6_7` | Rebuilt the reminders table without the legacy `element_id` column while preserving existing reminder records. |

Migration definitions are maintained in `PlannerDatabase.kt`.

---

# B. Supabase Backend Database

## 6. Backend Overview

Supabase provides cloud authentication, PostgreSQL database operations, and template asset storage.

The Android application uses:

- Supabase Auth for anonymous user authentication.
- Supabase PostgREST for database operations.
- Supabase Storage for template JSON and image assets.
- Ktor HTTP requests for downloading template JSON.

User-owned cloud records are associated with the authenticated Supabase user ID.

## 7. Supabase Entity Relationship Diagram

```mermaid
erDiagram
    auth_users {
        uuid id PK
        boolean is_anonymous
    }

    templates {
        text id PK
        text name
        text category
        text description
        int version
        text thumbnail_url
        text template_url
        int sort_order
        boolean is_active
    }

    planners {
        uuid id PK
        uuid user_id FK
        text template_id FK
        int template_version
        text title
        date planner_date
        jsonb content
        int revision
        boolean is_deleted
        timestamptz created_at
        timestamptz updated_at
    }

    reminders {
        uuid id PK
        uuid planner_id FK
        uuid user_id FK
        text element_id
        text title
        text note
        text type
        text status
        timestamptz remind_at
        text repeat_rule
        boolean is_done
        timestamptz created_at
    }

    planner_history {
        uuid id PK
        uuid planner_id FK
        uuid user_id FK
        int revision
        jsonb content
        timestamptz saved_at
    }

    planner_assets {
        uuid id PK
        uuid planner_id FK
        uuid user_id FK
    }

    auth_users ||--o{ planners : "owns"
    auth_users ||--o{ reminders : "owns"
    auth_users ||--o{ planner_history : "owns"
    templates ||--o{ planners : "template reference"
    planners ||--o{ reminders : "optional parent"
    planners ||--o{ planner_history : "revision snapshots"
    planners ||--o{ planner_assets : "intended media relationship"
```

## 8. Supabase Tables

### 8.1 public.templates

**Purpose:** Stores the master catalog of planner templates.

| Column | Type | Description |
|---|---|---|
| `id` | TEXT (PK) | Template identifier. |
| `name` | TEXT | Template name. |
| `category` | TEXT | Template category. |
| `description` | TEXT | Template description. |
| `version` | INTEGER | Template metadata version. |
| `thumbnail_url` | TEXT | Thumbnail image URL. |
| `template_url` | TEXT | Template JSON URL. |
| `sort_order` | INTEGER | Display order. |
| `is_active` | BOOLEAN | Indicates whether the template is active. |

**Client usage:**

- Reads active templates.
- Filters using `is_active = true`.
- Orders templates using `sort_order`.
- Uses the returned metadata to update the local Room cache.

**RLS expectation:** App clients can read active template records.

### 8.2 public.planners

**Purpose:** Stores synchronized user planner documents and their soft-delete state.

| Column | Type | Description |
|---|---|---|
| `id` | UUID (PK) | Planner identifier. |
| `user_id` | UUID (FK) | Owner's Supabase user ID. |
| `template_id` | TEXT (FK) | Associated template ID. |
| `template_version` | INTEGER | Template version used. |
| `title` | TEXT | Planner title. |
| `planner_date` | DATE | Planner date in `YYYY-MM-DD` format. |
| `content` | JSONB | Planner canvas and element data. |
| `revision` | INTEGER | Planner revision number. |
| `is_deleted` | BOOLEAN | Soft-delete state. |
| `created_at` | TIMESTAMPTZ | Creation timestamp. |
| `updated_at` | TIMESTAMPTZ | Last update timestamp. |

**Client model:** `PlannerRow` in `SyncDtos.kt`.

**RLS:** User-owned records are scoped to the authenticated user using `auth.uid() = user_id`.

### 8.3 public.reminders

**Purpose:** Stores synchronized general reminders and planner-linked reminders.

| Column | Type | Description |
|---|---|---|
| `id` | UUID (PK) | Reminder identifier. |
| `planner_id` | UUID? (FK) | Optional linked planner ID. |
| `user_id` | UUID (FK) | Owner's Supabase user ID. |
| `element_id` | TEXT? | Legacy field; currently sent as `null` by the app. |
| `title` | TEXT | Reminder title. |
| `note` | TEXT? | Optional reminder note. |
| `type` | TEXT | `planner` or `general`. |
| `status` | TEXT | `active`, `done`, or `cancelled`. |
| `remind_at` | TIMESTAMPTZ | Scheduled reminder time. |
| `repeat_rule` | TEXT | `none`, `daily`, `weekly`, or `monthly`. |
| `is_done` | BOOLEAN | Completion state. |
| `created_at` | TIMESTAMPTZ | Creation timestamp. |

**Client model:** `ReminderRow` in `SyncDtos.kt`.

**RLS:** User-owned records are scoped to the authenticated user using `auth.uid() = user_id`.

### 8.4 public.planner_history

**Purpose:** Stores cloud snapshots of committed planner revisions.

| Column | Type | Description |
|---|---|---|
| `id` | UUID (PK) | History record identifier. |
| `planner_id` | UUID (FK) | Associated planner ID. |
| `user_id` | UUID (FK) | Owner's Supabase user ID. |
| `revision` | INTEGER | Planner revision number. |
| `content` | JSONB | Serialized planner snapshot. |
| `saved_at` | TIMESTAMPTZ | Snapshot timestamp. |

**Client model:** `HistoryRow` in `SyncDtos.kt`.

### 8.5 public.planner_assets

**Purpose:** Database table intended to represent planner-related media assets.

**Current application status:** The Android application does not currently upload user images to this table or use it for cloud image synchronization.

User-selected images are stored locally at:

`context.filesDir/planner_images/<uuid>.jpg`

The image files are not uploaded to Supabase by the current implementation.

---

## 9. Supabase Storage

**Bucket:** `templates`

The Storage bucket hosts template assets used by the application.

The supplied project configuration references template folders such as:

| Template Folder | Example Assets |
|---|---|
| `daily_01/` | `thumb.webp`, `bg.webp`, `template.json` |
| `weekly_01/` | `thumb.webp`, `bg.webp`, `template.json` |
| `vision_01/` | `thumb.webp`, `bg.webp`, `template.json` |
| `habit_01/` | `thumb.webp`, `bg.webp`, `template.json` |
| `journal_01/` | `thumb.webp`, `bg.webp`, `template.json` |

The application uses these assets to display template thumbnails, preview backgrounds, and planner layouts.

---

# C. Backend Operations and API Documentation

## 10. Backend Communication Architecture

Daily Planner does not use a separate custom REST backend server.

It communicates directly with Supabase using:

1. Supabase Kotlin SDK for Auth and PostgREST operations.
2. Ktor HTTP GET requests for downloading template JSON.
3. Coil 3 for loading template thumbnails and background images.

## 11. Backend Operations

| Operation | Application Entry Point | Supabase Target | Description |
|---|---|---|---|
| Anonymous Sign-In and Session Check | `AuthRecoveryCoordinator.resolveSession()` | Supabase Auth | Initializes or reuses the current authentication session and resolves the user ID. |
| Fetch Active Templates | `TemplateRepository.refresh()` | `public.templates` | Fetches active templates ordered by `sort_order`. |
| Download Template JSON | `TemplateRepository.resolveAndCacheTemplateJson()` | Supabase Storage | Downloads versioned template JSON using Ktor. |
| Load Template Images | `TemplateCard`, `TemplatePreviewScreen`, `ZoomablePage` | Supabase Storage | Loads thumbnails and background images using Coil. |
| Create or Update Planner | `SyncRepository.uploadOutboxRow()` | `public.planners` | Uploads planner data through PostgREST upsert. |
| Soft-Delete Planner | `SyncRepository.uploadOutboxRow()` | `public.planners` | Uploads the planner's soft-delete state. |
| Save or Update Reminder | `SyncRepository.uploadOutboxRow()` | `public.reminders` | Synchronizes reminder data. |
| Complete or Cancel Reminder | `SyncRepository.uploadOutboxRow()` | `public.reminders` | Synchronizes reminder status changes. |
| Upload History Snapshot | `SyncRepository.uploadOutboxRow()` | `public.planner_history` | Uploads planner revision snapshots. |
| Pull Remote User Data | `SyncRepository.pullRemoteIfLocalEmpty()` | `public.planners`, `public.reminders` | Restores eligible cloud records when the local database and outbox are empty. |

### 11.1 Authentication and Session Handling

**Entry point:** `AuthRecoveryCoordinator.resolveSession()`

The authentication flow:

1. Waits for Supabase Auth initialization.
2. Checks the current session.
3. Reuses the existing authenticated user when available.
4. Attempts session recovery when necessary.
5. Uses anonymous sign-in when a new session is required.

The synchronization recovery process checks the expected user identity to avoid replacing an existing user during recoverable session errors.

### 11.2 Fetch Active Templates

**Entry point:** `TemplateRepository.refresh()`

**Target:** `public.templates`

The query:

- Selects active templates.
- Filters using `is_active = true`.
- Orders records by `sort_order` in ascending order.
- Updates the Room template cache through `TemplateDao.replaceSynced()`.

If the remote request fails, existing local cached template data is retained.

### 11.3 Download Template JSON

**Entry point:** `TemplateRepository.resolveAndCacheTemplateJson()`

**Target:** Supabase Storage public template URL.

The application:

1. Checks its memory cache.
2. Checks the Room JSON cache.
3. Downloads JSON if the cached version is missing or outdated.
4. Validates the downloaded JSON.
5. Stores valid data in Room.

If downloading or validation fails, the application can use a previously valid cached template.

### 11.4 Create and Update Planners

**Entry point:** `SyncRepository.uploadOutboxRow()`

**Target:** `public.planners`

The application uses PostgREST upsert operations to create or update planner records.

The synchronized planner data includes:

- Planner ID
- User ID
- Template ID
- Template version
- Title
- Planner date
- Planner content
- Revision number
- Soft-delete state
- Creation and update timestamps

### 11.5 Synchronize Reminders

**Entry point:** `SyncRepository.uploadOutboxRow()`

**Target:** `public.reminders`

Reminder synchronization includes:

- Reminder ID
- Linked planner ID, if applicable
- User ID
- Title and note
- Reminder type
- Reminder status
- Scheduled time
- Repeat rule
- Completion state

Reminder operations are processed after planner operations to handle their optional planner relationship.

### 11.6 Synchronize Planner History

**Entry point:** `SyncRepository.uploadOutboxRow()`

**Target:** `public.planner_history`

When a planner is explicitly saved, a revision snapshot is stored locally and queued for cloud synchronization.

The history record includes:

- History ID
- Planner ID
- User ID
- Revision number
- Planner content
- Save timestamp

### 11.7 Restore Remote Data

**Entry point:** `SyncRepository.pullRemoteIfLocalEmpty()`

The application can pull eligible remote planner and reminder records when the local database and outbox are empty.

After restoring reminder records, the application reconciles local reminder alarms using `reminderScheduler.reconcileAll()`.

---

# D. JSON Data Structures

## 12. Template JSON Structure

The following example represents the structure of a template JSON document.

**Example: `tpl_daily_01.json`**

```json
{
  "id": "tpl_daily_01",
  "name": "Daily Planner",
  "category": "daily",
  "description": "Hourly schedule with notes and to-do",
  "version": 4,
  "canvas": {
    "width": 924,
    "height": 1308,
    "background_type": "image",
    "background": "https://example.supabase.co/storage/v1/object/public/templates/daily_01/bg.webp",
    "thumbnail": "https://example.supabase.co/storage/v1/object/public/templates/daily_01/thumb.webp"
  },
  "elements": [
    {
      "id": "today",
      "type": "date",
      "x": 722,
      "y": 112,
      "w": 112,
      "h": 34,
      "format": "dd/MM/yyyy",
      "default": "today",
      "font": "Poppins",
      "size": 13,
      "color": "#222222"
    }
  ]
}
```

### Main Template JSON Fields

| Field | Description |
|---|---|
| `id` | Unique template identifier. |
| `name` | Template name. |
| `category` | Template category. |
| `description` | Template description. |
| `version` | Template version. |
| `canvas` | Canvas dimensions and background configuration. |
| `elements` | List of planner elements and their configurations. |
| `elements[].type` | Defines the type of planner element. |
| `elements[].x`, `y` | Element position on the canvas. |
| `elements[].w`, `h` | Element width and height. |

---

## 13. Synchronized Planner JSON Structure

Planner content is stored in the Supabase `planners.content` JSONB column.

Example:

```json
{
  "canvas": {
    "width": 924.0,
    "height": 1308.0,
    "background_type": "image",
    "background": "https://example.supabase.co/storage/v1/object/public/templates/daily_01/bg.webp",
    "background_version": 2
  },
  "elements": [
    {
      "type": "date",
      "id": "today",
      "x": 722.0,
      "y": 112.0,
      "w": 112.0,
      "h": 34.0,
      "value": "2026-12-14"
    }
  ]
}
```

### Main Planner Content Fields

| Field | Description |
|---|---|
| `canvas` | Planner canvas configuration. |
| `canvas.width` | Canvas width. |
| `canvas.height` | Canvas height. |
| `canvas.background_type` | Background type. |
| `canvas.background` | Background image or background reference. |
| `canvas.background_version` | Background asset version. |
| `elements` | List of planner elements. |
| `elements[].type` | Element type. |
| `elements[].id` | Element identifier. |
| `elements[].value` | Current element value, where applicable. |

---

# E. Data Security and Row Level Security

## 14. Authentication and Data Protection

### 14.1 Credential Management

- Supabase configuration values are supplied through build-time configuration.
- The Android application uses the public publishable/anonymous key.
- The privileged `service_role` key must not be included in the Android application.
- User authentication is handled through Supabase Auth.

### 14.2 Row Level Security (RLS)

User-owned cloud tables use user-based access control.

The expected ownership condition is:

`auth.uid() = user_id`

This ensures that authenticated users can access only records belonging to their own user ID, subject to the configured Supabase policies.

The relevant user-owned tables are:

- `planners`
- `reminders`
- `planner_history`

The exact policy expressions are configured on the Supabase PostgreSQL backend.

### 14.3 Local Data Protection

The supplied Android configuration includes:

- `android:allowBackup="false"`
- Backup rules excluding application data categories.
- Data extraction rules for supported Android backup mechanisms.

These settings help prevent local planner data and authentication preferences from being included in standard backup operations.

### 14.4 Network Security

- Backend and Storage endpoints use HTTPS.
- The supplied Android manifest does not enable cleartext traffic.
- The application does not contain a privileged Supabase service-role credential.

---

## 15. Local Database vs. Cloud Database

| Feature | Local Room | Supabase |
|---|---|---|
| Template Metadata | Cached locally | Master template catalog |
| Template JSON | Cached for offline use | Stored in Storage |
| Planner Data | Main local working data | Cloud-synchronized planner records |
| Reminders | Local persistence and scheduling data | Cloud-synchronized reminder records |
| Planner History | Local revision snapshots | Cloud revision snapshots |
| Pending Sync Operations | Outbox table | Not applicable |
| User Authentication | Stores SDK-managed session locally | Supabase Auth |
| User Images | Stored in app-private local files | Cloud image upload not implemented |

---

## 16. Known Database and Backend Limitations

1. **Planner Asset Upload:** The `planner_assets` table exists in the backend schema, but the Android application does not currently upload user-selected images to it.
2. **Local Image Storage:** User-selected planner images are stored in app-private local storage and are not included in cloud synchronization.
3. **Template Version Difference:** The supplied live inspection reported that template metadata rows had `version = 2`, while Storage JSON files reported `version = 4`. This should be reviewed to ensure metadata and asset versions remain consistent.
4. **RLS Policy Visibility:** Exact backend RLS policy definitions cannot be established from the client-side schema alone. They must be checked in the Supabase project.
5. **No Custom REST Server:** The application communicates directly with Supabase using its SDK and Storage URLs rather than a separate custom backend API.

---

## 17. Conclusion

Daily Planner uses Room as its local data store and Supabase as its cloud backend.

The Room database manages templates, planners, reminders, revision history, and pending synchronization operations. Supabase provides authentication, cloud planner data, reminder data, history records, and template assets.

The outbox pattern and WorkManager allow local changes to remain available while offline and synchronize when network connectivity becomes available.

This database and backend design supports the application's local-first workflow, planner editing, reminder management, template delivery, and cloud data synchronization.
