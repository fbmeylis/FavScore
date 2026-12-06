# FavScore

Android home-screen widget that shows the scoreboard for **your favourite football teams only**:
the live score or last result, and the next match with date and kick-off time in your phone's time zone.

- Widget: resizable, scrollable list, one card per team; live matches float to the top.
- App: add teams by search, remove them with ✕. The widget follows your list.
- Updates by itself: every 30 minutes, and every minute while one of your teams is playing.
- Data: ESPN's public soccer feeds (no account or API key needed).

## Install

Download the newest `FavScore-x.y.z.apk` from [Releases](../../releases/latest), open it on the phone and allow
installing from that source. Then long-press the home screen → Widgets → FavScore.

## Build

Every push to `main` builds a signed APK with GitHub Actions and publishes it as a release.
Locally: `gradle assembleRelease` (JDK 17, Android SDK 34).

The signing key in this repo (`favscore.jks`) is a throwaway key for this personal sideloaded app, not a secret.
