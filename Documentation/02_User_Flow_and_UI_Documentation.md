# Document 2: User Flow & UI Documentation

**Project:** Daily Planner  
**Package:** `com.example.dailyplanner`  
**Platform:** Android  
**Document Type:** User Flow and UI Documentation

> **Screenshot status:** Device screenshots were not captured during documentation generation because the connected test device was locked and its screen was off. Add genuine screenshots captured from the running application to `Documentation/images/` if screenshots are required for submission. Do not present simulated mockups as actual application screenshots.

---

## 1. Document Purpose

This document explains how users navigate Daily Planner, what each main screen provides, and how the major application workflows operate.

It covers:

- The complete application journey.
- Main navigation and route structure.
- Screen-by-screen UI and interactions.
- Planner creation, editing, saving, and history.
- Reminder creation and notification behavior.
- Offline usage and synchronization.

Implementation details are included where they help explain the user experience. Database schemas, complete API contracts, and lower-level architecture belong in the technical documentation.

## 2. Complete Application User Flow

The following diagram summarizes the main journey through the application.

```mermaid
flowchart TD
    A["Open App"] --> B["Splash / Startup"]
    B --> C{"First launch and onboarding required?"}
    C -- Yes --> D["Welcome Screens"]
    D --> E["Home Dashboard"]
    C -- No --> E

    E --> F["Browse Templates"]
    F --> G["Select Template"]
    G --> H["Preview Template"]
    H --> I["Use This Template"]
    I --> J["Create Planner"]
    J --> K["Edit Planner"]
    K --> L["Save Planner"]
    L --> M["Planner Saved Locally"]
    M --> N["Queue Changes for Sync"]
    N --> O["Sync When Internet Is Available"]

    K --> P["Add Reminder"]
    P --> Q["Save and Schedule Reminder"]
    Q --> R["Receive Notification"]

    E --> S["My Planners"]
    E --> T["Calendar"]
    E --> U["Reminders"]

    S --> K
    T --> K
    R --> K
```

### 2.1 Main User Journey

1. The user opens Daily Planner.
2. First-time users see the welcome screens.
3. The user reaches the Home dashboard.
4. The user opens the Templates tab and browses available planner designs.
5. The user selects a template and views its preview.
6. The user chooses **Use this template** to create a planner.
7. The user enters information directly into the planner's supported interactive areas.
8. The user saves the planner. An unfinished working copy is saved separately while editing.
9. The user can optionally add general or planner-linked reminders.
10. Planner and reminder data are stored locally. Pending changes are synchronized when connectivity is available.
11. The user can revisit saved planners and track activity through Home, My Planners, and Calendar.

## 3. Navigation Architecture

Daily Planner uses a main application shell with four primary bottom-navigation destinations.

```mermaid
flowchart TD
    Shell["PlannerAppShell"]
    Shell --> Home["Home"]
    Shell --> Templates["Templates"]
    Shell --> Planners["My Planners"]
    Shell --> Calendar["Calendar"]

    Templates --> Preview["Template Preview"]
    Preview --> Editor["Planner Editor"]

    Home --> Editor
    Planners --> Editor
    Calendar --> Editor

    Home --> Reminders["Reminders"]
    Templates --> Reminders
    Planners --> Reminders
    Calendar --> Reminders
    Editor --> Reminders
```

### 3.1 Main Navigation Tabs

| Tab | Screen | Main purpose |
|---|---|---|
| Home | `HomeScreen` | View today's progress, upcoming reminders, and recent planners |
| Templates | `TemplatesScreen` | Browse, search, and filter planner templates |
| My Planners | `PlannersScreen` | View and manage saved planners |
| Calendar | `CalendarScreen` | View planners and reminders by date |

The bottom navigation bar is displayed on the four main tab destinations. It is hidden on detail destinations such as Template Preview, Planner Editor, and Reminders.

### 3.2 Detail Screens and Navigation

| Destination | How users reach it | Main action |
|---|---|---|
| Template Preview | Select a template card | Review the design and use the template |
| Planner Editor | Create, open, or edit a planner | Enter information and save changes |
| Reminders | Use a reminder action from a screen or the editor | View or manage reminders |

The application uses navigation routes with encoded arguments for identifiers and dates. This prevents characters such as spaces, slashes, ampersands, percent signs, and Unicode characters from unintentionally changing route parameters.

Navigation calls use single-top behavior in selected destinations to reduce accidental duplicate instances. The Editor route has a separate navigation choice because its ViewModel reads its initial planner identifier when it is created.

## 4. Screen-by-Screen Documentation

### 4.1 Splash and Startup

**Screen / implementation:** `MainActivity.kt`, `StartupViewModel.kt`

**Purpose:** Show the application identity while startup preparation takes place.

**What the user sees:**

- Branded Android splash screen.
- Application icon and background.
- Transition to onboarding or the main application.

**Startup behavior:**

- The splash screen is installed before the Activity content is created.
- Startup preparation includes checking the authentication session and determining whether the welcome experience should be shown.
- Local user data is checked to help decide whether onboarding is appropriate.
- Startup uses a bounded timeout so network unavailability does not indefinitely block entry into the application.

### 4.2 Welcome and Onboarding

**Screen / implementation:** `WelcomeScreen.kt`, `WelcomeStore.kt`

**Purpose:** Introduce the main benefits of Daily Planner to first-time users.

**What the user sees:**

- A three-page welcome carousel.
- Illustrations and short descriptions.
- Page indicator.
- **Skip**, **Next**, and **Get started** actions.

**User interactions:**

- **Next:** Moves to the next welcome page.
- **Skip:** Finishes onboarding and continues into the application.
- **Get started:** Completes the welcome experience.
- **Back:** Returns to the previous welcome page when applicable.

The application stores the onboarding completion state in Preferences DataStore. A development/demo option may allow the welcome experience to be shown again.

### 4.3 Home Dashboard

**Screen / implementation:** `HomeScreen.kt`, `HomeViewModel.kt`

**Purpose:** Give users a quick overview of their planning activity.

**Main UI elements:**

| UI element | Description |
|---|---|
| Main top bar | Displays the application identity, screen title, and available actions |
| Greeting and date | Shows a time-based greeting and the current date |
| Warning banners | Displays relevant notification or background-data restriction messages |
| Progress card | Shows today's checklist completion when applicable |
| Today's tasks | Displays checklist tasks that can be updated from Home |
| Upcoming reminders | Displays up to five upcoming active reminders |
| Recent planners | Displays up to four recently saved planners |
| New planner action | Takes the user to Templates to begin creating a planner |

**User interactions:**

- Tap a task checkbox to update its completion state.
- Tap a reminder to open its relevant destination.
- Open a recent planner to continue editing.
- Use the New Planner action to browse templates.
- Open the reminders destination from the top-bar reminder action.

**Offline behavior:**

Home observes locally stored planner, template, reminder, and synchronization information. Users can view locally available data and update eligible saved checklist tasks without an internet connection. Changes are stored locally and queued for synchronization.

### 4.4 Template Library

**Screen / implementation:** `TemplatesScreen.kt`, `TemplateRepository.kt`

**Purpose:** Allow users to browse and select planner designs.

**Main UI elements:**

- Search field.
- Dynamic category filters.
- Template cards with artwork.
- Pull-to-refresh interaction.
- Offline information and retry action when applicable.

**User interactions:**

1. Browse the available template cards.
2. Select a category to filter the list.
3. Enter text in the search field to find a template.
4. Pull to refresh the template list.
5. Select a template card to open its preview.

**Screen states:**

| State | What the user sees |
|---|---|
| Loading | Loading indicators or skeleton placeholders |
| Error | Error message and Retry action when available |
| Empty | Message when there are no active templates |
| No matches | Message and option to clear filters |
| Success | Available templates displayed as cards |
| Offline with cache | Cached templates and an offline notice |

**Data behavior:**

The application requests active templates from Supabase and updates the local Room cache. The screen observes local data so cached templates can remain visible when the network is unavailable.

### 4.5 Template Preview

**Screen / implementation:** `TemplatePreviewScreen.kt`

**Purpose:** Let users inspect a planner design before creating a planner.

**What the user sees:**

- Template artwork.
- Template title.
- Category and description, when available.
- Back navigation.
- **Use this template** action.

**User flow:**

1. The user selects a template from the library.
2. The preview screen displays its available details.
3. The user taps **Use this template**.
4. The application obtains and validates the template layout data.
5. A new planner is prepared and the user is taken to the Planner Editor.

A loading state is displayed while the template is being prepared. If the operation fails, the application displays a user-facing error message.

### 4.6 Planner Editor

**Screen / implementation:** `EditorScreen.kt`, `EditorViewModel.kt`

**Purpose:** Allow users to write and interact directly with the selected planner design.

**Main UI elements:**

| UI element | Description |
|---|---|
| Back action | Returns from the editor, showing an exit decision when there are unsaved changes |
| Planner title | Allows the user to edit the planner title |
| Reminder action | Opens reminders associated with the planner |
| Save action | Commits the current planner changes |
| Overflow menu | Provides additional actions such as Save, Sync Status, and Version History |
| Save status indicator | Shows states such as Unsaved, Saving, Saved, or Error |
| Planner page | Displays the template artwork and its interactive elements |
| Editing toolbar | Provides supported text formatting and editing actions |

**Page interaction:**

- Pinch to zoom in and out.
- Double-tap to change zoom level.
- Pan around the zoomed planner page.
- Select supported areas to enter or update information.
- Use the editing toolbar when a text area is focused.
- Move between supported input areas using the available navigation controls.

**Text formatting options:**

- Font selection.
- Text size.
- Text color.
- Bold and italic.
- Left, center, and right alignment.
- Bulleted and numbered lists.

The editor provides five configured fonts: Poppins, Lora, Inter, Caveat, and Roboto Mono. It also provides eight configured text colors and a supported text-size range.

#### 4.6.1 Supported Planner Elements

| Element | User interaction |
|---|---|
| Text | Enter or edit text |
| Lines / Rows | Enter text into individual rows |
| Checklist | Mark checklist items complete or incomplete |
| Schedule | Enter information into time-slot rows |
| Habit | Edit habit labels and mark grid cells |
| Table | Enter information into table cells |
| Picker | Select or cycle through configured options |
| Counter | Tap to update count indicators |
| Rating | Select a rating value |
| Date | Choose a date using a date picker |
| Time | Choose a time using a time picker |
| Image | Select a photo for a supported image area |
| Area | Add text or an image within a defined area |

Unknown or unsupported template elements are handled defensively so that an unrecognized element does not unnecessarily crash the editor.

#### 4.6.2 Image Selection

For supported image and area elements, users can select an image from the device's photo picker.

The current implementation:

- Restricts selected image size.
- Resizes large images before saving.
- Corrects image orientation using EXIF information.
- Stores the resulting image in the application's internal storage.

Selected image files are currently local to the device and are not uploaded as cloud image assets.

#### 4.6.3 Exit Behavior

When the user attempts to leave the editor with unsaved changes, the application displays an exit dialog.

| Action | Result |
|---|---|
| Save | Commits the current planner changes |
| Discard | Discards the current unsaved working changes |
| Cancel | Keeps the user in the editor |

### 4.7 Planner Auto-Save, Explicit Save, and Version History

The editor separates an unfinished working copy from a committed planner.

**Working-copy auto-save:**

- Changes are saved to a local working copy after a short idle delay.
- The working copy allows the user to continue editing without treating every change as a final saved revision.
- The working copy is kept separate from committed planner records shown in the main planner lists.

**Explicit Save:**

When the user taps Save:

1. The application commits the planner.
2. A history revision is created.
3. The change is added to the synchronization queue.
4. Background synchronization can upload the change when connectivity is available.

**Version History:**

- Users can open Version History from the editor overflow menu.
- Previously saved revisions are displayed.
- Available revisions can be previewed and restored.
- The application retains up to 20 revisions according to the current implementation.
- Restoring a revision updates the editor working copy. The restored content becomes a new saved revision when the user explicitly saves it.

```mermaid
flowchart TD
    A["User edits planner"] --> B["Working-copy auto-save"]
    B --> C["Local draft updated"]
    C --> D{"User selects Save?"}
    D -- No --> E["Continue editing or leave through exit flow"]
    D -- Yes --> F["Commit planner"]
    F --> G["Create history revision"]
    G --> H["Queue synchronization"]
    H --> I["Sync when network is available"]
```

### 4.8 My Planners

**Screen / implementation:** `PlannersScreen.kt`, `PlannersViewModel.kt`

**Purpose:** Allow users to view and manage their saved planners.

**Main UI elements:**

- Planner cards.
- Filter chips.
- Planner actions menu.
- Reminder shortcut where available.
- Delete confirmation dialog.

**Available filters:**

- All
- In Progress
- Completed
- With Reminders

**User interactions:**

- Tap a planner card to open it.
- Use the available edit action to update a planner.
- Open the reminder action to view reminders associated with a planner.
- Use the menu to rename or delete a planner, where supported.
- Confirm deletion in the confirmation dialog.

Only committed planners are intended to appear in the saved planner list. An unfinished editor working copy is not treated as a committed planner.

**Deletion behavior:**

Deleting a planner also handles its linked reminders. Associated scheduled alarms and notifications are cancelled, and the deletion is queued for synchronization as applicable.

### 4.9 Monthly Calendar

**Screen / implementation:** `CalendarScreen.kt`, `CalendarViewModel.kt`

**Purpose:** Display planning activity and reminders by date.

**Main UI elements:**

- Month navigation.
- Previous month and Next month actions.
- Today shortcut.
- Monday-first calendar grid.
- Visual indicators for planners and reminders.
- Selected-day planner and reminder lists.
- Add Reminder action.

**User interactions:**

- Navigate between months.
- Return to the current date using Today.
- Select a date to view its associated planners and reminders.
- Select a planner to open it.
- Use Add Reminder to open the reminder flow with the selected date.

The calendar uses the planner's assigned date when available. If a template does not provide a date element, the application uses its configured fallback date.

### 4.10 Reminders and Notifications

**Screen / implementation:** `RemindersScreen.kt`, `ReminderScheduler.kt`, `NotificationHelper.kt`

**Purpose:** Allow users to create and manage reminders independently or associate them with planners.

**Reminder information:**

- Title.
- Optional notes.
- Date and time.
- General reminder or planner-linked reminder.
- Repeat setting.
- Notification enabled or disabled setting.

**Supported recurrence options:**

- None (one-time).
- Daily.
- Weekly.
- Monthly.

**Reminder creation flow:**

```mermaid
flowchart TD
    A["Open Reminders"] --> B["Create or Edit Reminder"]
    B --> C["Enter reminder details"]
    C --> D["Validate reminder"]
    D --> E{"Details valid?"}
    E -- No --> F["Show validation message"]
    F --> C
    E -- Yes --> G["Save reminder locally"]
    G --> H["Schedule local alarm"]
    H --> I["Queue changes for synchronization"]
    I --> J["Wait for scheduled reminder"]
    J --> K["Display notification if permitted"]
```

**Notification actions:**

Depending on the notification and device configuration, users can:

- Open the relevant application destination.
- Mark a reminder completed.
- Dismiss the notification.

**Permission and restriction guidance:**

The application can display guidance for relevant Android settings, including:

- Notification permission.
- Reminder notification channel settings.
- Exact alarm permission.
- Battery optimization.
- Background-data restrictions.

When the user returns from Android settings, the application refreshes relevant permission state. Alarm reconciliation is performed when the exact-alarm permission is restored, according to the current implementation.

A reminder can remain saved locally even when notification permission is disabled. In that case, the reminder data is retained, but Android may prevent its notification from being displayed.

### 4.11 Offline Usage and Synchronization

Daily Planner is designed to keep locally available information usable when the device has no internet connection.

#### While Offline

| Area | Expected application behavior |
|---|---|
| Home | Displays locally available dashboard information |
| Templates | Displays templates available in the local cache |
| Template preview and editor | Uses locally cached template data when available |
| Planner editing | Saves working-copy changes locally |
| Explicit Save | Commits planner changes locally |
| My Planners | Displays committed planners stored locally |
| Calendar | Displays locally stored planner and reminder information |
| Reminders | Saves reminder data and schedules local alarms, subject to Android permissions |
| Checklist updates | Saves eligible committed planner task changes locally |

#### When Internet Returns

1. The application detects network connectivity or receives a scheduled synchronization opportunity.
2. Pending local changes remain in the synchronization queue until processed.
3. WorkManager runs synchronization work when its network requirements are satisfied.
4. The application attempts to upload pending changes to Supabase.
5. Successfully processed operations are removed from the pending queue according to the synchronization logic.
6. Failed operations follow the application's retry and error-handling behavior.

```mermaid
flowchart TD
    A["User makes a change"] --> B["Save to local Room database"]
    B --> C["Add pending synchronization operation"]
    C --> D{"Internet available?"}
    D -- No --> E["Keep data locally and wait"]
    E --> D
    D -- Yes --> F["Run background synchronization"]
    F --> G{"Server operation successful?"}
    G -- Yes --> H["Mark operation processed"]
    G -- No --> I["Retain or retry according to error handling"]
    I --> F
```

Offline access depends on the required template and data already being available locally. A template that has never been downloaded may not be available while offline.

## 5. UI Components and Visual Consistency

The application uses a shared visual structure to keep the main screens consistent.

### 5.1 Main Screen Structure

- Main top bar for primary destinations.
- Bottom navigation for the four main tabs.
- Cards for templates, planners, reminders, and dashboard summaries.
- Filter chips for list filtering.
- Dialogs and sheets for confirmation and editing actions.
- Loading, empty, error, and offline states where applicable.

### 5.2 Detail Screen Structure

Detail screens use back navigation and a screen-specific title or toolbar. The Planner Editor uses a custom toolbar to provide editing, saving, and reminder actions.

### 5.3 User Feedback

The application uses loading indicators, save-state labels, validation messages, error messages, and warning banners to communicate the result or status of user actions.

## 6. Features Not Included in the Current UI

The following capabilities are not part of the current editor experience:

- Freehand drawing or pen input.
- Free-floating stickers or independent objects.
- Dragging, moving, resizing, or rotating arbitrary elements.
- Duplicating planner elements or complete planners.
- Exporting the rendered planner page to the device gallery.
- Uploading selected photo binaries to cloud storage.

These are possible future improvements and should not be represented as currently available UI actions.

## 7. Screenshot Checklist for Final Submission

Capture genuine screenshots from the running application and place them in `Documentation/images/`.

Recommended screenshots:

| Screenshot | What it should demonstrate |
|---|---|
| `01_home.png` | Home dashboard |
| `02_welcome.png` | First-launch welcome screen |
| `03_templates.png` | Template library and category filters |
| `04_template_preview.png` | Selected template preview |
| `05_editor.png` | Planner editor with a template |
| `06_editor_formatting.png` | Text formatting toolbar |
| `07_editor_elements.png` | Examples of supported interactive elements |
| `08_version_history.png` | Saved planner revisions |
| `09_my_planners.png` | Saved planners and filters |
| `10_calendar.png` | Monthly calendar with activity indicators |
| `11_reminders.png` | Reminder list and reminder creation |
| `12_notification.png` | Actual reminder notification, if device testing is completed |
| `13_offline.png` | Offline state with locally cached data, if device testing is completed |

Only include screenshots for states that were actually observed on the device. If a state has not been tested, leave it out or clearly label it as not verified.

## 8. Summary

Daily Planner provides four primary navigation areas: Home, Templates, My Planners, and Calendar. Users can browse backend-managed templates, preview a design, create a planner, edit its supported elements, save revisions, and optionally schedule reminders.

The application keeps locally available planner and reminder data usable offline and synchronizes pending changes when network connectivity becomes available. The interface also provides feedback for loading, empty, error, saving, and relevant permission states.

This document describes the intended user-facing flow and the implementation details supplied for the current project. Physical-device screenshots and behaviors that were not tested should remain explicitly marked as unverified.
