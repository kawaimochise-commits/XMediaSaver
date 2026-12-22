# X Media Saver (Android)

Native Android app built with **Kotlin + Jetpack Compose + Material 3**, converted from the `X Media Saver` Termux/Python script. No Termux or Python required.

## Features

- **Native X Media Scanner** (`XApiClient`): Supports profile links, `@handles`, and individual post links (`x.com` / `twitter.com`). Automatically resolves the `ct0` CSRF token from your `auth_token` cookie and paginates `UserMedia`.
- **Smart Own-Post Filter**: Keeps only media uploaded by the profile owner (skips retweets, quote posts, and replies to others — matching the original `own_post` logic). Toggleable in Settings.
- **High-Resolution Downloads**: Saves photos with `name=orig` and videos/GIFs using the highest-bitrate `video/mp4` variant.
- **Concurrent Download Engine**: Configurable 1–12 parallel workers (default 6), exponential backoff retries (skips 403/404/410), duplicate skipping, and atomic saves via `MediaStore.Downloads`.
- **Clean Material 3 UI**:
  - **Scan tab**: Paste/Clear controls, Share-intent support from the X app, `All` / `Photos` / `Videos` mode filter, live thumbnail grid (lazy photos + video frame previews), tap to preview & download, long-press to multi-select & batch download.
  - **Downloads tab**: Live batch progress bar, per-file progress, saved/skipped/failed counts, Stop & Retry Failed actions, recent batch history.
  - **Settings tab**: `auth_token` stored encrypted via Android Keystore (`EncryptedSharedPreferences`), Test Cookie button, optional `ct0` override, worker & max-page sliders, Own Posts Only & Skip Existing toggles.
- **Light & Dark Themes**: Ocean-teal palette inspired by the original web app.

## Storage Location

Files are saved directly to your device Downloads folder:

```text
Downloads/XMedia/<username>/photos/
Downloads/XMedia/<username>/videos/
```

## How to Build & Run

1. Open **Android Studio** (Ladybug or newer) and choose **Open** → select this folder (`XMediaSaver`).
2. Let Gradle sync (downloads AGP 8.7.3, Kotlin 2.0.21, Compose BOM, OkHttp, Coil).
3. Connect an Android device (Android 8.0 / API 26 or newer) or start an emulator.
4. Click **Run** (or run `./gradlew assembleDebug` once a Gradle wrapper jar is generated in Android Studio).

## First-Time Setup

1. Open the **Settings** tab in the app.
2. Paste your X `auth_token` cookie value (hex string) and tap **Save cookie**.
3. Tap **Test** to confirm the app can fetch a `ct0` CSRF token from `x.com`.
   - If your network/region blocks automatic `ct0` retrieval, paste your `ct0` cookie into the optional override field.

## Notes

- X occasionally rotates GraphQL query IDs (`UserByScreenName`, `UserMedia`, `TweetDetail`). If you ever see an HTTP `404` during scanning, update the three endpoint constants in `app/src/main/java/com/xmediasaver/app/data/XApiClient.kt`.
