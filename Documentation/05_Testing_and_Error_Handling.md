
# Document 5: Testing, Error Handling & Known Limitations

## 1. Introduction

This document describes the testing approach, error-handling strategy, offline behavior, known limitations, and implementation status of the Daily Planner Android application.

Daily Planner follows a local-first architecture using Room for local persistence and Supabase for cloud synchronization.

The application is designed to keep core planner functionality available without an internet connection and synchronize pending changes when connectivity becomes available.

This document covers:

- Application build and automated test results.
- Local database and synchronization testing.
- Reminder and notification error handling.
- Offline and network failure scenarios.
- User-facing error and recovery behavior.
- Known limitations and future improvements.

---

# 2. Testing Strategy

Testing focuses on verifying the application's core functionality, local data persistence, synchronization behavior, and error handling.

The testing approach includes:

1. **Unit Testing:** Tests individual classes, business logic, repositories, and helper functions.
2. **Build Verification:** Checks whether the Android project compiles successfully.
3. **Static Analysis:** Uses Android lint to identify potential code and configuration issues.
4. **Manual Device Testing:** Checks actual application behavior on a physical Android device.

## 2.1 Automated Verification Results

The latest reported verification results are:

| Verification | Result |
|---|---|
| Clean Debug Build | Passed |
| Debug APK Assembly | Passed |
| Android Lint | 0 reported errors |
| JVM Unit Tests | 90 passed |
| Failed Unit Tests | 0 |
| Skipped Unit Tests | 0 |
| Test Suites | 20 |
| Instrumented Device Tests | Not executed |

**Build command:**

```bash
./gradlew clean :app:assembleDebug
```

**Unit test command:**

```bash
./gradlew :app:testDebugUnitTest
```

**Lint command:**

```bash
./gradlew :app:lintDebug
```

The reported results indicate that the debug application builds successfully and the JVM unit test suite passes.

**Important:** These results are based on the reported project verification output. They do not establish that every feature has been manually tested on a physical device.

## 2.2 Physical Device Testing Status

Physical-device testing was not completed because the connected test device was locked during the verification process.

The following areas still require manual device verification:

- First installation and application startup.
- Notification permission handling.
- Exact alarm permission handling.
- Reminder delivery while the application is closed.
- Device restart and reminder rescheduling.
- Battery optimization and Data Saver behavior.
- Offline-to-online synchronization.
- Image selection and local image persistence.
- Navigation and editor behavior on different screen sizes.

---

# 3. Functional Testing

## 3.1 Application Startup

| Test Scenario | Expected Behavior |
|---|---|
| First application launch | Welcome flow is displayed when required. |
| Returning user opens app | Application loads the main screen. |
| Existing local data | Home screen displays locally stored data. |
| Internet unavailable | Application can continue using available local data. |
| Authentication recovery required | Application attempts session recovery without unnecessarily blocking local startup. |
| Notification deep link | Application navigates to the relevant reminder destination. |

## 3.2 Template Management

| Test Scenario | Expected Behavior |
|---|---|
| Open template screen | Available cached templates are displayed. |
| Internet available | Application can refresh active template metadata. |
| Internet unavailable | Previously cached templates remain available. |
| New template added remotely | It can appear after a successful template refresh. |
| Template removed remotely | Local metadata is updated through synchronization. |
| Select category | Templates are filtered by the selected category. |
| Search template | Matching templates are displayed. |
| No matching result | Empty search-result state is displayed. |
| Invalid template JSON | Invalid content is rejected rather than used as a valid template. |
| Cached template available | Application can use valid cached JSON when downloading fails. |

**Note:** Remote template changes depend on a successful refresh. The current implementation's refresh behavior should be considered when evaluating how quickly changes appear on different devices.

## 3.3 Planner Editor

| Test Scenario | Expected Behavior |
|---|---|
| Open a template | Editor opens with the selected template. |
| Edit text | Updated text appears in the editor. |
| Change supported formatting | Formatting changes are reflected in the working copy. |
| Use undo | Previous supported editor change is restored. |
| Use redo | The undone supported change is applied again. |
| Zoom and pan | Canvas can be navigated within supported zoom limits. |
| Leave editor with unsaved changes | Save, Discard, and Cancel choices are handled correctly. |
| Wait after editing | Working copy is automatically saved locally. |
| Reopen draft | Previously saved working-copy data can be restored. |
| Explicitly save planner | Planner becomes committed and is eligible for synchronization. |
| Discard changes | Uncommitted changes are discarded according to the editor's baseline snapshot. |

## 3.4 Planner Management

| Test Scenario | Expected Behavior |
|---|---|
| Open My Planners | Committed planners are displayed. |
| Create a new draft | Draft does not appear as a committed planner. |
| Save a planner | Planner appears in My Planners. |
| Update planner | Updated content is stored locally. |
| Complete planner | Completion state is reflected in the application. |
| Delete planner | Planner is removed from the active planner list. |
| Delete planner with reminders | Linked reminders and their scheduled alarms are handled. |
| Open planner history | Available saved revisions are displayed. |
| Restore a revision | Selected revision becomes the editor's working copy. |

## 3.5 Reminder Management

| Test Scenario | Expected Behavior |
|---|---|
| Create general reminder | Reminder is saved locally. |
| Create planner-linked reminder | Reminder is associated with the selected planner. |
| Edit reminder | Updated reminder details are saved. |
| Delete reminder | Reminder is removed and its scheduled alarm is cancelled. |
| Complete reminder | Reminder completion state is updated. |
| Set daily recurrence | Next occurrence is scheduled according to the recurrence rule. |
| Set weekly recurrence | Next weekly occurrence is scheduled. |
| Set monthly recurrence | Next monthly occurrence is scheduled. |
| Disable notifications | Notification delivery is not scheduled for the disabled reminder. |
| Notification action: Open | Application opens the relevant reminder destination. |
| Notification action: Mark Completed | Reminder completion is updated. |
| Notification action: Dismiss | Notification is dismissed. |

---

# 4. Offline and Synchronization Testing

## 4.1 Offline-First Behavior

Room acts as the local source of truth for planner data.

The application does not need to wait for a successful cloud request before displaying available local planner information.

| Scenario | Expected Behavior |
|---|---|
| Open application without internet | Available local data is displayed. |
| Open cached templates offline | Cached templates remain accessible. |
| Create planner offline | Planner changes are stored locally. |
| Edit planner offline | Working-copy changes are saved locally. |
| Save planner offline | Planner is committed locally and queued for synchronization. |
| Create reminder offline | Reminder is stored locally and scheduled through Android alarm APIs, subject to permissions. |
| Update reminder offline | Updated reminder data is saved locally. |
| Delete planner offline | Local deletion is applied and the relevant cloud operation is queued. |
| Internet becomes available | WorkManager can process pending synchronization operations. |

## 4.2 Outbox Synchronization

The application uses an outbox pattern to avoid losing pending cloud operations when network connectivity is unavailable.

### Synchronization Flow

```mermaid id="p9d2ka"
flowchart TD
    A["User changes planner or reminder"] --> B["Save data in Room"]
    B --> C["Add operation to Outbox"]
    C --> D["WorkManager schedules sync"]
    D --> E{"Internet available?"}
    E -->|No| F["Keep operation pending"]
    F --> D
    E -->|Yes| G["Read pending operations"]
    G --> H["Process planners"]
    H --> I["Process reminders"]
    I --> J["Process planner history"]
    J --> K{"Upload successful?"}
    K -->|Yes| L["Remove completed operation"]
    K -->|No| M["Record failure"]
    M --> N["Retry according to worker policy"]
```

### Synchronization Test Cases

| Test Scenario | Expected Behavior |
|---|---|
| Outbox contains pending operations | Worker can process them when network is available. |
| No internet connection | Pending operations remain stored locally. |
| Network becomes available | Eligible synchronization work can run. |
| Planner and reminder both pending | Planner operation is processed before dependent reminder operation. |
| Upload succeeds | Completed outbox operation is removed. |
| Upload fails | Failure information is recorded. |
| Same entity has multiple queued changes | Collapsed outbox operation represents the latest relevant state. |
| Permanent failure occurs | Failure is recorded and surfaced through synchronization state. |

**Important:** WorkManager execution depends on Android scheduling and network constraints. Connectivity becoming available does not mean synchronization completes instantly.

## 4.3 Remote Data Restoration

The application includes a remote restoration path through `SyncRepository.pullRemoteIfLocalEmpty()`.

The current behavior is intended to restore eligible remote planner and reminder records when:

- The local database is empty.
- There are no pending outbox operations.
- A valid authenticated session is available.
- Network connectivity is available.

This is not a general incremental pull mechanism for continuously merging changes made on multiple devices.

---

# 5. Error Handling

Daily Planner handles errors at the local database, network, synchronization, template, reminder, and editor levels.

The objective is to preserve local data and provide a reasonable recovery path instead of blocking the user whenever a remote operation fails.

## 5.1 Network Error Handling

| Error Scenario | Application Behavior |
|---|---|
| No internet connection | Uses available local data. |
| Network request timeout | Remote operation can fail without blocking local data access. |
| Supabase unavailable | Local application functionality remains available where supported. |
| Template download failure | Uses previously cached valid template JSON when available. |
| Synchronization failure | Records the failure and retains pending work according to the outbox handling logic. |
| Authentication error | Attempts session recovery where applicable. |

## 5.2 Database Error Handling

| Error Scenario | Application Behavior |
|---|---|
| Invalid or missing local record | Application handles the unavailable record instead of assuming it exists. |
| Database migration required | Room executes the registered migration path. |
| Invalid serialized JSON | Invalid template or content is rejected or handled through the relevant parsing error path. |
| Duplicate entity update | Upsert operations are used where appropriate. |
| Local transaction failure | The transaction does not partially commit its database changes. |

## 5.3 Supabase and PostgreSQL Error Handling

The synchronization layer considers backend errors and handles them according to their meaning.

| PostgreSQL Error Code | Meaning | Handling Consideration |
|---|---|---|
| `42501` | Insufficient privilege | Check authentication and Row Level Security policies. |
| `22P02` | Invalid text representation | Check UUID, date, or other incorrectly formatted values. |
| `23503` | Foreign-key violation | Check whether the referenced parent record exists and synchronization order is correct. |

These errors are useful when diagnosing synchronization failures. Their actual recovery behavior depends on the error-handling path in the application.

## 5.4 Template Error Handling

| Error Scenario | Handling |
|---|---|
| Template metadata request fails | Retain existing local template metadata. |
| Template JSON request fails | Use valid cached JSON when available. |
| Template JSON is invalid | Reject invalid content. |
| Template has unsupported element type | Avoid treating the unsupported type as a supported editable element. |
| Template image unavailable | Background or thumbnail may fail to load; cached image availability depends on the image cache. |
| Template version changes | Application checks cache version when resolving template JSON. |

## 5.5 Reminder and Permission Error Handling

| Error Scenario | Application Behavior |
|---|---|
| Notification permission denied | Reminder notification delivery may be unavailable. |
| Exact alarm permission unavailable | Application uses the supported scheduling fallback where applicable. |
| Battery optimization restrictions | Application checks standard Android battery optimization state and can direct users to relevant settings. |
| Data Saver restrictions | Application checks Data Saver state and can show a relevant warning. |
| Device reboot | Reminder rescheduling is handled through the boot receiver where supported. |
| Exact alarm permission changes | Application reconciles reminder scheduling after the relevant permission-state event. |

**Device-specific limitation:** Android manufacturers may apply additional background restrictions. The current helper does not detect every manufacturer-specific battery or background restriction.

---

# 6. User-Facing Error and Recovery States

The application provides user-facing feedback for important situations.

| Situation | Expected User Experience |
|---|---|
| No saved planners | Empty planner state. |
| No templates available | Template empty state or error state. |
| No search matches | No matching templates message. |
| Template loading | Loading indicator. |
| Template refresh fails | Existing cached content remains available where possible. |
| Notification permission unavailable | Reminder permission warning. |
| Background restriction detected | Relevant device restriction guidance. |
| Pending synchronization | Synchronization state can be observed through the available status information. |
| Permanent synchronization failure | Failure information is retained for diagnosis. |

The exact presentation depends on the screen and the corresponding UI state implementation.

---

# 7. Known Limitations and Future Improvements

The following items are known limitations or improvements identified during project review.

| Area | Current Status | Future Improvement |
|---|---|---|
| Home Today Filter | Not implemented | Add a Today filter for planner tasks. |
| Home This Week Filter | Not implemented | Add a This Week filter. |
| Calendar New Planner Shortcut | Not implemented | Add a direct new-planner action from Calendar. |
| Calendar Accessibility | Improvement needed | Improve accessibility labels and navigation descriptions. |
| Planner Asset Cloud Upload | Not implemented | Implement user image upload and cloud asset synchronization. |
| Multi-device Incremental Sync | Limited | Add incremental remote data synchronization and conflict handling. |
| Template Version Consistency | Needs review | Keep template metadata versions aligned with Storage JSON versions. |
| Outbox Retry Handling | Improvement needed | Review retry limits and permanent-failure recovery behavior. |
| Sync Status Visibility | Limited | Provide clearer synchronization status and recovery actions. |
| Freehand Drawing | Not implemented | Add drawing tools. |
| Stickers and Free-floating Layers | Not implemented | Add additional canvas elements and layer support. |
| Move, Resize, and Rotate | Not implemented | Add direct element manipulation. |
| Duplicate Element | Not implemented | Add element duplication. |
| Gallery Export | Not implemented | Add planner export and image sharing. |
| OEM Background Restrictions | Partially covered | Add manufacturer-specific guidance where possible. |

These items are not represented as completed MVP features.

---

# 8. Final Feature Verification Checklist

The following checklist summarizes the implementation status.

## 8.1 Core Application

- [x] Native Android application using Kotlin.
- [x] Jetpack Compose UI.
- [x] Room local database.
- [x] Hilt dependency injection.
- [x] Navigation between main application screens.
- [x] Welcome flow and startup handling.
- [x] Local-first application architecture.

## 8.2 Template Management

- [x] Supabase template metadata integration.
- [x] Local template caching.
- [x] Template JSON download and validation.
- [x] Dynamic template categories.
- [x] Template search and filtering.
- [x] Template preview.
- [x] Cached template access where valid cached data exists.

## 8.3 Planner Editor

- [x] Template-based planner creation.
- [x] Supported planner element rendering.
- [x] Text editing and formatting.
- [x] Zoom and pan.
- [x] Undo and redo for supported changes.
- [x] Working-copy autosave.
- [x] Explicit Save and Discard flow.
- [x] Planner revision history.
- [x] Local image selection and storage.
- [ ] Freehand drawing.
- [ ] Stickers and free-floating layers.
- [ ] Direct move, resize, and rotate.
- [ ] Duplicate element.
- [ ] Gallery export.

## 8.4 Planner Management

- [x] My Planners screen.
- [x] Committed planner filtering.
- [x] Planner status management.
- [x] Planner deletion.
- [x] Planner history.
- [ ] Home Today filter.
- [ ] Home This Week filter.

## 8.5 Calendar

- [x] Monthly calendar view.
- [x] Month navigation.
- [x] Planner and reminder date indicators.
- [x] Add reminder from selected date.
- [ ] Direct New Planner shortcut.
- [ ] Further accessibility improvements.

## 8.6 Reminders

- [x] General reminders.
- [x] Planner-linked reminders.
- [x] Reminder editing and deletion.
- [x] Daily recurrence.
- [x] Weekly recurrence.
- [x] Monthly recurrence.
- [x] Local alarm scheduling.
- [x] Notification actions.
- [x] Permission handling and warning states.
- [x] Reminder reconciliation after relevant system events.

## 8.7 Offline and Cloud Synchronization

- [x] Room-based local persistence.
- [x] Outbox synchronization architecture.
- [x] WorkManager-based synchronization.
- [x] Network-constrained background work.
- [x] Planner synchronization.
- [x] Reminder synchronization.
- [x] Planner history synchronization.
- [x] Remote restoration when local data and outbox are empty.
- [ ] Full incremental multi-device synchronization.
- [ ] Cloud image upload.

## 8.8 Testing

- [x] Debug build verification.
- [x] Reported JVM unit tests passed.
- [x] Reported Android lint run with zero errors.
- [ ] Instrumented physical-device testing.
- [ ] Full manual reminder and reboot testing.
- [ ] Full multi-device synchronization testing.

---

# 9. Overall Project Status

Daily Planner implements the main functionality required for a local-first digital planner application.

The application supports template-based planner creation, editing, local draft persistence, explicit saving, revision history, planner management, calendar views, and reminder scheduling.

Room provides local persistence, while the outbox and WorkManager support background synchronization with Supabase when connectivity is available.

The reported automated verification results show a successful debug build and 90 passing JVM unit tests across 20 test suites.

Some advanced editing features, cloud image upload, full incremental multi-device synchronization, and physical-device verification remain outside the completed implementation.

## 10. Conclusion

The application provides a functional foundation for a digital planner with offline-first data handling and cloud synchronization.

The implementation prioritizes reliable local data access, explicit planner saving, reminder management, and recovery from network failures.

The remaining improvements are documented separately so that the current implementation status is clear and future development can be planned without overstating completed functionality.
