# PhotoCull Mobile (Flutter MVP)

Flutter client for iOS (`PhotoKit`) and Android (`MediaStore`) that scans recent local/iCloud photos, clusters bursts locally using 64-bit dHash + time windows, uploads EXIF-stripped previews, and submits clusters to the existing PhotoCull Cloudflare Worker review queue.

## Supported Directions

- **iOS PhotoKit / iCloud Photos -> OneDrive or Google Photos (`appendonly`) or Local Only**
- **Android MediaStore -> OneDrive or Google Photos (`appendonly`) or Local Only**

> Google Photos integration strictly uses `appendonly` upload only; it never requests deprecated `photoslibrary.readonly`.

## Platform Setup (When Generating `ios/` and `android/` Runners)

Run `flutter create . --platforms=ios,android` inside `mobile/`, then add:

- **iOS (`ios/Runner/Info.plist`)**:
  - `NSPhotoLibraryUsageDescription`: Read photos to detect burst groups and upload selected keepers.
  - `NSPhotoLibraryAddUsageDescription`: Save or manage photo library items during cleanup.
- **Android (`android/app/src/main/AndroidManifest.xml`)**:
  - `<uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />` (Android 13+)
  - `<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />`

## Local / CI Verification

```bash
cd mobile
flutter pub get
flutter analyze
flutter test
```
