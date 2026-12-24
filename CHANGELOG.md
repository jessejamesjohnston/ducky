# Changelog

All notable changes to Ducky are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow the app's
`versionName`. Earlier versions were private test builds and were not published.

## [0.30.1] - 2026-12-23

### Fixed

- While an alarm rings, "Time's up" and the two buttons fit the window again after it changes: a
  foldable closed and opened, a phone turned, a window resized or put in split screen. The words
  could keep the size they had in the window before, half the size they should be on an opened
  foldable. The clock on the timer screen had the same fault.
- In the alarm's scene, the page no longer shows between the two waves as a pale patch with a flat
  top.

## [0.30.0] - 2026-12-23

### Added

- When the time is up, Ducky makes an entrance. The water comes back, the duck leaps out of it and
  lands with a splash, and the timer's ring closes around it, as on the app's icon. It keeps
  flapping, quacking and hopping until you answer. The full-screen alarm and the app show the same
  scene, with "Time's up" as large as the window allows. If you're watching the pond when the time
  runs out, its duck dives first. With animations turned off in Android's settings it is one still
  picture.

### Changed

- In a wide window (a Googlebook, a tablet, an unfolded foldable) the clock, the duck and the words
  under them grow with the window, so the time left reads from across the kitchen.
- On a tablet or a Googlebook the add-time buttons and Cancel are one column of large buttons that
  fills the window's height, and the pond takes the rest. They used to be a small group in an
  empty half.
- On a ringing alarm in a wide or a short window, +1 min and Stop sit side by side.

### Fixed

- At a large text size on a small phone, the alarm's line saying how long it has been ringing no
  longer breaks inside its pill.
- The alarm counts the seconds it has been ringing from 0:00. It started at 0:01.

## [0.29.1] - 2026-12-14

### Added

- With a keyboard, Escape goes back one level, as Back does: from a license page to
  Open-source notices, from there to Settings, and from Settings to the timer. It also closes the
  Add widget sheet. On the timer screen it does nothing, so Ducky stays open.

### Changed

- Ducky's words are English, and now its numbers are too. In a language with its own digits,
  such as Arabic or Persian, the clock on the timer and alarm screens, the add-time buttons in the
  app and on the widgets, Button 1 to Button 3 in Settings, and the custom color's degrees use
  English digits. The widget clock and the notification's time are drawn by Android and keep the
  device's digits.
- Screen readers announce the Settings title and the Add a widget title as headings, and the Alarm
  sound and Custom color rows as buttons.
- A device backup or a move to a new device no longer carries what Ducky recorded about the
  notification question, so on the new device Ducky explains why and asks again. The full-screen
  alarm tip comes back there too. The timer, the settings and the update check's preferences
  still travel.
- In a wide window (such as a Googlebook, or a tablet in landscape), Tab reaches the Settings gear first,
  as it does on a phone. It used to come last.
- Settings, About: the Check for updates switch ends in line with the arrows on the rows above
  and below it. It stood about 2.5dp past them.
- When an alarm sound can't play, Ducky's log says which of its sounds failed, not the sound's
  address on your device.
- Open-source notices lists one library fewer: a developer tool Ducky never used is no longer
  included in the app.

### Fixed

- On Android 14, a ring cut off by a force-stop rings again when you open Ducky within an hour of
  the alarm, and an older one is cleared. Before, the timer screen showed Stop with no sound.
  To tell a force-stop from the other ways an app closes, each ring on Android 14 also schedules
  a small job that does nothing and runs once, a week later. Android 15 and newer already handled
  this and are unchanged.
- If a ring's first start failed and Ducky was about to try again, Stop now cancels that retry,
  so a ring stopped while the device's storage is full stays stopped.
- With the device's storage full, Ducky no longer closes while a timer counts down on screen, or
  when it finds an old timer to clear on opening, after a restart, after an update or after a
  clock change.
- The custom color dialog stays open on the hue you picked through a rotation or a window resize.
- What a screen reader says for a time ("1 minute 30 seconds") and for the custom color's degrees
  follows English singular and plural rules whatever the device's language. Before, on a device
  set to Russian, 21 minutes could be read as "1 minute".

## [0.29.0] - 2026-12-04

### Added

- Settings, About has "Check for updates" in place of the Releases row. Select the row to check
  now; the answer appears in a bar at the bottom of the page (a newer version comes with "View
  release", which opens its page in your browser). The switch at the end of the row turns on a
  weekly check, off by default, which announces each new version once with a quiet notification.
  Turning it on says why Ducky needs notifications before Android asks.

### Changed

- Ducky now has the internet permission, for the update check only. A check is one request to
  GitHub for the latest release of `jessejamesjohnston/ducky`; it sends nothing about you or your
  device, and nothing else in Ducky goes online. It also has the network-state permission, which
  lets Android hold the weekly check until there is a connection (granted without a prompt; it
  sends nothing). Every build still fails if any other network permission appears.
- The weekly check runs only in the last day of each week, so the first one comes 6 to 7 days
  after you turn it on, and it waits for a connection.
- The message bar stays 6 seconds for a plain answer and 10 seconds with "View release" (longer
  if you asked Android for more time to act).
- With a keyboard, the message bar's buttons ("View release", then Close) are the next Tab stops
  after "Check for updates", before its switch. The bar never takes focus when it appears, and
  closing it from one of its buttons returns focus to the row.
- Whether Android would still ask for notifications is now read from its answer to Ducky's own
  question, never guessed. After a single "Don't allow", a first question dismissed with Back, or
  notifications allowed and later taken back, Ducky asks with Android's dialog again (the alarm
  card and the update check alike); only after a refusal for good does it point to Settings.
- In a right-to-left language the open-in-browser arrow on Settings rows points the other way.
- The Privacy row reads "Ducky collects nothing and talks only to GitHub, when it checks for
  updates".

## [0.28.1] - 2026-11-28

### Changed

- Settings has the same spacing as Merriment Labs' other apps: the title sits beside the back
  arrow, every card has a label above it (the first is now "Alarm"), rows are more compact, and in
  a large window the column is up to 720dp wide with wider margins.
- With a keyboard, the focused control shows a 3dp ring in the accent color (or in the text color,
  where a pale accent wouldn't stand out), not only a darker fill.
- Interface text is set in Figtree, the typeface of Merriment Labs' other apps; the clock keeps
  each style's own face.
- On a Googlebook the window asks for about 1040 x 700dp, its caption bar takes the
  page color, and Ctrl+comma (Settings) appears in the system's keyboard shortcuts list.
- Before Android asks for notifications, Ducky says why and waits for Continue (or Not now). A
  setting to turn on in Android now reads "Open Settings", and a second ask "Allow notifications".
- Open-source notices lists each component as a row that opens a page of its license text, which
  can be selected and copied.
- The custom color dialog uses the standard dialog buttons.
- Settings says what Android's device backup copies.
- A new widget lands at 3 × 2, the size and layout its preview shows, instead of a one-row strip.
  It can still be resized down to the strip.
- Links in Settings, About open in a browser tab over Ducky on phones, foldables and tablets, and
  as a normal tab in your browser on a Googlebook. Where no browser offers in-app
  tabs, they open in the browser as before.
- The tagline on the About screen uses a curly apostrophe, as it does on the website and in the
  README.

### Fixed

- The minus buttons under Time buttons line up in one column whatever the values beside them.
- A widget's stopped clock (no timer, paused, or ringing) told accessibility services a time that
  kept counting while it showed 00:00 or the paused time. It now reports the time it shows.
- A paused widget showed one second less than the app, the notification and the screen reader
  said (04:48 against "4 minutes 49 seconds"). All of them now round a part second up.

## [0.28.0] - 2026-11-25

The first public release.

### Added

- Set a timer by adding time: +30s, +1m and +5m start the countdown on the first tap and add to
  it after that. The three amounts can be changed in Settings.
- The pond: the water level is the time left, and a rubber duck rides it down. Pause and the
  duck dozes; cancel and the pond refills. Tilt the phone and the water tilts, and the duck
  glides to the low side and bumps the edge. On timers longer than five minutes, a diver, a
  submarine or a lake monster now and then swims by under the duck. As the water passes the
  time, the duck keeps clear of the digits and the water's highlight line fades behind them, so
  the time and the hint under it stay easy to read.
- Four home-screen widgets with add-time buttons: Water tank, Lily pads, Bubbles and Egg timer.
  Settings, Add widget shows all four, with previews of the same size and layout.
- The alarm rings on the alarm volume and vibrates until you stop it: full screen over the lock
  screen, or dropping down from the top while you use the phone. The alarm screen, the
  notification, the app and the widgets all offer the same two choices, Stop and +1 min.
- A live countdown in the notification with Pause and Cancel, promoted to a Live Update on
  Android 16 and newer, with Ducky riding a two-tone water progress bar.
- An alarm-setup card when notifications or full-screen alarms are turned off, with a shortcut
  to the setting, and a Test alarm in Settings.
- Four styles, twelve colors or any color from a wheel, and a high-contrast mode. The water and
  the app icon follow your color.
- Layouts for phones, tablets, foldables and desktop windows; screen-reader labels with spoken
  times in the app and on the widgets; reduced motion holds the pond still.
- Settings, About: the maker, Source code, Privacy, Open-source notices, License, Releases, Help
  and Contact. Releases opens the GitHub releases page in the browser; Ducky itself has no
  internet permission and never checks for updates.
- No network permission of any kind. A manifest merge rule removes the network-state permission
  that WorkManager would add, and every build checks the merged manifest and fails if a network
  permission appears.
- Wording across the app follows one style: no closing period on a single sentence, an ellipsis
  only on something in progress, a middle dot or a comma to join two parts, American spelling and
  natural contractions. A unit test checks every string against these rules and fails the build
  on a break.
