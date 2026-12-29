# KP ToolVerse — Native Kotlin Android App (`v2.0.0`)

Hybrid Native Android app for **KP ToolVerse** (`https://kananpandit.vercel.app/daily-tools.html`).

- **Package ID:** `app.vercel.kananpandit.toolverse`
- **Version:** `2.0.0` (`versionCode = 2`) — seamlessly updates existing `v1.0.0` installs when signed with the same keystore.

## Key Native Features
- **Open with KP ToolVerse (PDF):** Registered via `ACTION_VIEW` + `application/pdf` (`content://` and `file://`) opening directly into the **100% offline native `PdfRenderer` Google Drive-style reader** (`PdfViewerActivity.kt`) with pinch-to-zoom, page counter pill, Share, and Edit in PDF Studio.
- **Full ToolVerse WebView (`MainActivity.kt`):** Runtime camera permission, multi-file upload chooser, blob-to-file download bridge (auto-opens saved PDFs in native reader), external app links (`upi://`, `whatsapp:`, `mailto:`, `tel:`), double-back exit, and offline retry screen.
- **Built-in In-App Updater (`UpdateChecker.kt`):** Checks GitHub Releases API (`12h` throttle) and downloads/installs newer APKs via `DownloadManager`.
- **Cloud APK Build (`.github/workflows/android-build.yml`):** Builds `KP-ToolVerse-v2.0.0.apk` automatically on GitHub Actions (free, zero local Android Studio required).

## Optional Release Signing Secrets (GitHub Repo → Settings → Secrets → Actions)
- `KEYSTORE_BASE64` — base64 of your `signing.keystore`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`
