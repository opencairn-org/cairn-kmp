# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project aims to follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html).
Before 1.0.0 a minor bump may contain breaking changes.

## [Unreleased]

## [0.3.2] - 2026-12-29

### Added

- Recording (Android): the position warms up while the record tab shows, so a recording starts
  with one. The tab says how good the position is before the start.
- Recording (Android): the recording says "GPS lost" when no position came for ten seconds, and
  goes back to Android's own location service for the map until the satellites are back.
- Recording (Android): the tab points out what may spoil a recording and offers to fix it:
  notifications switched off, and battery optimisation on phones of makes known to end apps with
  the display off (Xiaomi, Huawei, Honor, OnePlus, Oppo, Realme, Vivo, Samsung, Meizu, Asus).
  The second hint could not be tried on such a phone.
- Recording (Android): pause, resume and lap from the notification.
- Recording: optional auto-pause, which stops the timer when you stand still and starts it when
  you move on. A pause you set by hand stays until you end it.
- Recording: an optional cue each kilometre or mile, spoken (with the time and the time of the
  last one) or as a vibration.
- Recording: you choose which values the screen shows and in which order, among them the time,
  distance and pace of the lap, and a table of the laps so far.
- Recording: optionally keep the display on while the recording is on screen.
- Recording (Android): heart rate, cadence and power from Bluetooth Low Energy sensors that
  follow the standard profiles. A sensor you add on the record tab is used for every recording
  whenever it is in reach; its values can be shown as data fields and are in the activity file.
  This adds the permissions `BLUETOOTH_SCAN` (declared as never used for location) and
  `BLUETOOTH_CONNECT`, which Android asks for when you search for sensors. Written against the
  Bluetooth specifications and tested with made-up sensor data, not yet with a real sensor.
- Recording: a finished recording is looked over before it is sent: give it a title, change its
  sport (when it is of one sport), leave a leg out, cut off the start or the end, or throw it
  away.
- Recording: the record tab can save the map of about 30 km around you on the phone, for
  recording without a connection, and lists and deletes what is saved.
- Activities: the legs of a multisport event are one entry of the list, in the order they were
  done, with the distance and time of the legs together.

### Changed

- Recording: a finished recording is no longer sent at once; it waits for you to save it (see
  above). A recording you neither save nor discard stays on the phone and is offered again.
- The spoken cue adds `VIBRATE` and a query for the text-to-speech service to the manifest;
  neither is asked for.

## [0.3.1] - 2026-12-28

### Fixed

- Recording (Android): the map shows where you are right after the start. Until the satellites
  are found, the position comes from Android's own location service (Wi-Fi and mobile networks).
  It is only shown: the header keeps saying "Waiting for GPS" and the track starts with the first
  satellite position. In 0.3.0 the map stayed empty until then, and indoors for good.
- Recording (Android): the app asks the system to refresh the satellites' assistance data when a
  recording starts, which shortens the wait for the first satellite position. This adds the
  permission `ACCESS_LOCATION_EXTRA_COMMANDS`, which Android grants without asking.

## [0.3.0] - 2026-12-27

Recording works with cairn-core 0.6.0 or later; multisport and laps on the server need
cairn-core 0.8.0. Recording with the display off and its battery use are covered by tests of
the recording logic, not yet by long recordings on phones: expect a patch release.

Uploading recordings needs the permission `activities:write`, which the app did not ask for
before. Whoever signed in with an earlier version signs in once more; the record tab says so and
offers it. Until then recordings are kept on the phone.

### Added

- Record tab (Android): record an activity with the phone's satellite position. Choose the
  sport, pause and resume, tap for a lap, and finish. Distance, time, pace or speed, the current
  lap and the ascent are shown while recording, with a map of the track that can be put away.
- Multisport: plan the sports of a recording (the triathlon is ready-made: swim, transition,
  ride, transition, run) and move on with one tap, or pick the next sport at each change. Each
  sport becomes its own activity on the server, linked to the others. Needs cairn-core 0.8.0 or
  later; against an older server the switch is off.
- Recording goes on with the display off, through a foreground service with a notification, and
  works without a connection. A finished recording is uploaded as a FIT file at once, or when the
  server can next be reached (on opening the app and when the connection returns); until the
  server confirmed it, it stays on the phone, where it can be sent again, exported or discarded.
  A recording survives the app being ended: it is picked up when the app is opened again.
- Battery: the position source runs only while the timer runs. With the display off the system
  collects the fixes and hands them over in batches, so the processor can sleep in between; no
  wake lock is held. The map draws only while it shows, at a capped frame rate. For phones whose
  recordings have gaps with the display off, the settings have "Keep the processor awake while
  recording" (off by default).
- Export a recording as a FIT file through the share sheet, during the recording or while it
  waits for the upload.
- Activities that are legs of a multisport event show the event's legs on their page, with a tap
  to each, and a badge in the list (`ListMultisportLegs`). The new sport `transition` has an icon.

### Changed

- Sign-in asks for `activities:write` as well.
- Android: new permissions for recording: exact and approximate location, foreground service
  (location), notifications, and wake lock (used only with the setting above).

## [0.2.0] - 2026-11-20

Live updates need a cairn-core that streams: releases up to 0.7.3 answer every server stream with
an error, so against them the screens refresh when opened but not on their own. Everything else
works with cairn-core 0.6.0 or later.

### Added

- Activity detail shows laps, time in heart-rate and power zones with aerobic decoupling, segment
  efforts with the personal rank, the other activities over the same route with the standing among
  them, kudos and comments (`ListLaps`, `GetActivityZones`, `ListActivitySegmentEfforts`,
  `ListSimilarActivities`, `ListKudos`, `ListComments`). Each section appears when the activity has
  the data.
- Export from the activity page as GPX, TCX or FIT, for activities with recorded data: the app
  asks the server for a signed link (`ExportActivity`) and hands it to the system.
- Analysis tab: training load (fitness, fatigue, form) over 3 months, 6 months, a year or
  everything with a crosshair readout, lifetime statistics by year and sport with the longest
  activities, and a heatmap of every GPS track per sport (`GetTrainingLoad`, `GetStats`,
  `GetHeatmap`).
- Connections in the account area: every connected service with its state, queue, request budgets,
  import history and queue items, refreshed while on screen (`ExternalAccountService`). The
  overview says in one line when a service needs reconnecting, imports are running, a provider
  budget is used up or an importer is offline.
- Notifications in the account area with an unread badge on the avatar; a tap marks one read and
  opens its activity (`NotificationService`).
- Live updates: the overview, the activity list and an open activity reload when the server reports
  a change, and the unread badge follows arriving notifications (`StreamActivityEvents`,
  `StreamNotifications`). The transport gained Connect server streams for this.
- Update notice for the Android APK from the release page: the app asks the project's latest
  release once a day and shows a dismissible card on the overview; a switch in the settings turns
  the check off. The request carries nothing about the user or their server. Play builds and the
  desktop packages do not check.
- Screenshot tests of the main screens at phone and desktop size (`make screenshots` re-records
  the reference images).

### Changed

- The app asks for the write scopes its edits need (`gear:write`, `training:write`,
  `profile:write`, `notifications:write`) next to the read scopes. Sign out and in again once to
  grant them to an existing browser sign-in.

### Fixed

- With a browser (OAuth) sign-in, editing gear, athlete values and format preferences was refused
  by the server for lack of a write scope; only personal-access-token sign-ins could save.

## [0.1.2] - 2026-11-20

### Changed

- Dependency updates: Ktor 3.6.1, Wire 7.2.2, kotlinx-serialization 1.13.0, Metro 1.6.0 and the
  Android Gradle Plugin 9.5.1; built with Gradle 9.9.2.

## [0.1.1] - 2026-10-30

### Added

- Account area behind the avatar in the bottom bar, replacing the Settings tab: athlete profile
  (latest values of FTP, threshold, max and resting heart rate and weight at a glance; every
  parameter with its dated history, add and delete), gear (active and retired, lifetime numbers,
  create, edit, retire, delete), personal records grouped by sport with the per-record history and
  its progression chart, settings (account, editable format and units, server, device approval),
  an about page and sign-out.

### Changed

- Format and unit preferences are edited in the app and saved on the server
  (`AuthService.UpdateUserPreferences`).

## [0.1.0] - 2026-10-29

First release: a view-only client for cairn-core 0.6.0 or later, as a signed Android APK on the
GitHub release page and desktop packages for Linux, Windows and macOS.

### Added

- Protos vendored from the cairn-core `v0.6.0` release, the first tagged core that ships the whole
  handover; `make proto-check` verifies against that tag.
- Kotlin Multiplatform project skeleton (Android, desktop, iOS) with the quality gates,
  task runner, CI and fleetlint policy shared with the other cairn repositories.
- Connect-protocol transport over Ktor for the Wire-generated `cairn.v1` stubs, with error
  mapping and a one-shot retry after a token refresh.
- Sign-in: server discovery (`GetInstanceInfo` + OAuth metadata), dynamic client registration,
  authorization code + PKCE in the system browser, personal-access-token fallback, token
  refresh with rotation, sign-out with revocation; tokens in Keychain / Keystore-encrypted
  preferences / a 0600 file; accounts and servers in SQLDelight.
- Overview (lifetime totals, this and last week, home feed with Mine/Friends/Federated chips),
  activity list with facets, date presets, flags, sort and cursor paging, and the activity
  detail page (header, badges, gear, primary and secondary stats, static map, photos, best
  efforts, description, sources). Everything renders from the local cache first and refreshes
  from the server (`SearchActivities`, `GetActivity`, `ListBestEfforts`, `ListAttachments`,
  `StatsService.GetOverview`, `SocialService.ListHomeFeed`).
- Interactive MapLibre route map on the activity detail page (track with casing, start and finish
  markers, cursor marker) and a full-screen map view; stream charts (Vico) per channel with a
  shared cursor that moves the map marker, and a full-screen streams view.
- Activity detail shows every stream channel in one normalised chart with a legend readout at
  the cursor; "See all" opens the stacked per-channel view sized to the screen. The detail
  page, the full-screen map and the streams view share one view model, so the cursor carries over.
  Tapping a legend entry hides or shows that channel in both views.
- Activity sub-pages (detail, map, streams) share a compact header with back navigation, sport
  icon, title and page name; on the detail page it slides away while scrolling.
- Cairn launcher icon (adaptive with monochrome variant and legacy densities) and the desktop
  window and package icon.
- Sign in from another device (RFC 8628 device authorization): the login screen shows an
  8-digit code and a QR code of the verification link and waits for approval; Settings gains
  "Sign in another device", where a signed-in account enters such a code, sees the requesting
  app and scopes and approves or denies it. The app now asks for the `devices:read` and
  `devices:write` scopes and re-registers a client that predates the device grant.
- `make e2e`: end-to-end run of the app graph against a live cairn-core; debug builds allow
  cleartext HTTP to localhost for emulator testing.
- App shell: bottom navigation (Overview, Activities, Settings) on Navigation 3, settings with
  account and server information and sign-out.

[Unreleased]: https://github.com/opencairn-org/cairn-kmp/compare/v0.3.2...HEAD
[0.3.2]: https://github.com/opencairn-org/cairn-kmp/compare/v0.3.1...v0.3.2
[0.3.1]: https://github.com/opencairn-org/cairn-kmp/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/opencairn-org/cairn-kmp/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/opencairn-org/cairn-kmp/compare/v0.1.2...v0.2.0
[0.1.2]: https://github.com/opencairn-org/cairn-kmp/compare/v0.1.1...v0.1.2
[0.1.1]: https://github.com/opencairn-org/cairn-kmp/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/opencairn-org/cairn-kmp/releases/tag/v0.1.0
