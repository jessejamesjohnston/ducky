# Security

## Reporting a problem

Please report security problems privately, not in a public issue: use GitHub's
[private vulnerability reporting](../../security/advisories/new) for this repository, or write
to hello@merrimentlabs.com. Say what you found, how to reproduce it, and which version
(Settings, About) you tested. You will get an answer as soon as I can manage; this is a
one-person project.

## What is in scope

Ducky's only network use is its update check: one GET to GitHub's latest-release address for
this repository (`api.github.com/repos/jessejamesjohnston/ducky/releases/latest`), when the person
asks or weekly once they turn that on. It sends no account or device data, follows no redirects,
gives up on a connection or a read that stalls for 15 seconds and on an answer still arriving after
30 seconds, reads at most 64 KB, takes only the version tag from the answer, and opens a fixed
release page, never an address from the answer. Its network permissions are INTERNET, for that
request, and ACCESS_NETWORK_STATE, which only lets the job scheduler hold the weekly check until a
connection exists. Its surface is small:

- Ducky's own broadcast receivers (the timer receiver, the four widget receivers and the update
  schedule receiver), the ringing service, the weekly update job and the Android 14 ring marker
  job, all declared `exported="false"` (the jobs also require `BIND_JOB_SERVICE`): another app
  should not be able to start, stop or extend a timer, or start a check.
- The update check's handling of GitHub's answer (`update/UpdateChecker.kt`).
- `MainActivity` and the twelve launcher aliases in front of it (one per icon color, one
  enabled at a time), which are exported because a launcher must start them: they open the
  timer screen and take no input from the intent.
- Four exported components that AndroidX libraries add to the merged manifest. Each requires a
  permission that only the system (and, for `DUMP`, `adb`) holds, so no app can reach them:
  - Glance's `GlanceRemoteViewsService`, which supplies widget list items to the launcher,
    requires `android.permission.BIND_REMOTEVIEWS`.
  - WorkManager's `SystemJobService`, which the system job scheduler starts, requires
    `android.permission.BIND_JOB_SERVICE`.
  - WorkManager's `DiagnosticsReceiver` and the profile installer's `ProfileInstallReceiver`
    require `android.permission.DUMP`.

  No other library component is exported.
- Links the app hands to other apps (Settings, About): fixed https pages and one `mailto:`
  address.
- Backups: Android may copy the timer, the settings and the update check's preferences in a
  device backup. The screen hints (what Ducky asked about notifications and how Android
  answered) are left out (`app/src/main/res/xml/data_extraction_rules.xml`).

## Supported versions

Only the latest release gets fixes.
