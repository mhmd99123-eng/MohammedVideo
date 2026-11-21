# Validation — 2026-11-21
- Built Java source against Android API 35 with JDK 17.
- D8 produced DEX for min API 29 with no external app dependencies.
- APK resources linked successfully with aapt2.
- zipalign completed and apksigner verify passed (APK Signature Scheme v3).
- ZIP integrity check passed.
- Manifest checked: only legacy video storage permission (max API 32), READ_MEDIA_VIDEO, and READ_MEDIA_VISUAL_USER_SELECTED; no INTERNET permission.
- No Android device execution result is claimed. Attempted an Android 15 x86_64 emulator; hardware acceleration was unavailable and software boot did not finish during the test window.
- Physical Samsung testing remains required for launch, media permissions, thumbnail display, playback, seek, speed, rotation, and playback resume. Device codec support determines playable formats.
