# cairn-kmp

The native client for [Cairn](https://github.com/opencairn-org/cairn-core): your activities,
on Android, iOS, Linux, Windows and macOS, from one Kotlin Multiplatform code base.
View-only for now; imports and edits stay in the web UI until after 1.0.

Status: pre-1.0, under construction. View-only; the feature set grows release by release.

## Install

Releases are published on the [GitHub releases page](https://github.com/opencairn-org/cairn-kmp/releases):

- **Android:** `cairn-<version>-android.apk`, signed; the app checks that page for updates.
  A Play Store listing follows after 1.0.0.
- **Desktop:** Linux (`.deb`, tarball), Windows (`.msix`, zip) and macOS (`.zip`) packages
  built with Conveyor, with automatic updates. Not yet published; they join the releases once
  the packaging pipeline is enabled (`docs/releasing.md`).
- **iOS:** TestFlight, once Apple signing is set up.

Every artifact is signed keyless with cosign and carries a provenance attestation; the release
notes list the `cosign verify-blob` and `gh attestation verify` commands.

## What the app shows

- **Overview:** totals, this and last week, the home feed, and a line about syncing when a service
  needs attention or imports are running.
- **Activities:** the list with filters, and the activity page with map, streams, laps, zones,
  segment efforts, the history of the same route, best efforts, photos, kudos and comments, and
  export as GPX, TCX or FIT.
- **Record (Android):** record an activity with the phone: sport, pause (by hand or automatic),
  laps, multisport with one activity per sport, a live map (also saved for use without a
  connection), heart rate, cadence and power from Bluetooth sensors, spoken or vibrating cues,
  display off, no connection needed. You look the recording over (title, sport, trim) before it
  is uploaded to your server as a FIT file.
- **Analysis:** training load (fitness, fatigue, form), lifetime statistics and the heatmap.
- **Account:** notifications, athlete profile with dated values, gear, personal records,
  connections with their sync state, settings and about.

Screens render from the local cache first and follow the server while they are open. Imports,
connecting services and edits beyond gear, athlete values and preferences stay in the web UI until
after 1.0.

## Compatibility

| cairn-kmp | cairn-core |
|---|---|
| 0.1.x | 0.6.0 or later |
| 0.2.x | 0.6.0 or later; live updates need a release after 0.7.3 |
| 0.3.x | 0.6.0 or later; multisport and laps of recordings need 0.8.0 |

## Quickstart

Requirements: JDK 25 (Gradle provisions it if missing), the Android SDK with platform 37,
`make`, and the gate tools from `make tools`.

```sh
make build        # debug APK (GitHub flavor) + desktop jar
make desktop      # run the desktop app
make check        # the definition of green: lint, tests, coverage, audit, build, fleetlint
make help         # every target
```

Point the app at a cairn-core instance on first start; it registers itself with the server's
OAuth 2.1 authorization server and signs you in through your browser, or shows a code that a
device where you are already signed in approves (RFC 8628).

## Architecture

`docs/ARCHITECTURE.md` is the one-page overview (modules, offline-first data flow, auth,
release engineering); `docs/adr/` records the decisions; `docs/plan.md` is the phased plan;
`docs/handover.md` is what cairn-core implements for this client. The short version: proto RPCs
only, SQLDelight as the source of truth, Compose Multiplatform UI, Metro for DI.

## Releasing

`docs/releasing.md`: one-time secrets (upload keystore, Conveyor key), `make release`, what
each release contains and how to verify it.

## Contributing

See `CONTRIBUTING.md`. Security reports: `SECURITY.md`.

## License

AGPL-3.0, like cairn-core. See `LICENSE`.
