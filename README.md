# Pro Cam — Android APK Project

Native Android wrapper + complete GeoTag Camera app (**Pro Cam**) with:
- Transparent-background **Infinity (`∞`)** launcher icon & watermark
- Live camera capture (front/back switch + gallery photo import)
- Editable **Area Photo** label, presets, and optional note
- **50% transparent live map overlay** (adjustable 0%–100%, zoom, corner toggle) burned onto the photo
- **True EXIF GPS + Date/Time + Area Description** embedded in JPEG bytes (via both JS EXIF encoder and native Android `ExifInterface`)
- Auto-save directly to phone Gallery (`Pictures/ProCam/`)
- Native **Share to WhatsApp as File/Document** (`application/octet-stream`) to preserve full EXIF geo-data without WhatsApp compression
- Local **Past Photos** gallery

---

## Option 1: Fastest Way (Zero Local Setup — Cloud APK in ~2 Minutes)
1. Unzip `ProCam-Android-APK-Project.zip`.
2. Create a new repository on [GitHub](https://github.com/new) (Public or Private).
3. Upload all files inside the `ProCam-Android` folder (make sure the `.github/workflows/build-apk.yml` file is included).
4. Open the **Actions** tab → click **Build Pro Cam Android APK** → once green, download **ProCam-Android-APK** (`ProCam-v1.0.apk`).
5. Transfer `ProCam-v1.0.apk` to your Android phone and tap to install.

## Option 2: Build Locally in Android Studio (macOS / Windows)
1. Install [Android Studio](https://developer.android.com/studio).
2. Open the unzipped `ProCam-Android` folder.
3. Wait for Gradle Sync to finish.
4. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Your APK will be generated at:
   `app/build/outputs/apk/debug/app-debug.apk`
