# Validation — 1.1.0 — 2026-11-21

## Completed
- Gradle `:app:assembleRelease :app:testDebugUnitTest :app:lintDebug` passed using JDK 17 / API 35 / Media3 1.6.1.
- 10 unit tests passed: SRT cue boundaries, millisecond precision, positive timing offset, Arabic text, BOM/CRLF, overlapping and unsorted cues, out-of-range subtitles, invalid timestamps, missing audio, truncated output, and incorrect orientation.
- Android lint passed with no errors. Remaining warnings include Arabic-only string localization, synchronous durable state commits, touch accessibility suggestions, and unused legacy launcher resource.
- APK signature verified; application ID unchanged, versionCode increased from 1 to 2.
- Signing certificate SHA-256 matches 1.0.0: `ce87f004ac22852f77be3264ec826c59e27ac06d096be666a0def08d5896b07a`.
- No INTERNET permission. ACCESS_NETWORK_STATE is introduced by a media dependency; it does not permit network transfer.

## Runtime protections implemented
The export service never deletes the source. It exports to a private temporary file, checks completion and decoded output frames, compares duration/aspect ratio/audio presence, writes a pending MediaStore item, checks its byte size, reopens and validates it, and publishes it only after validation. Interrupted copies are removed on failure/cancellation. The activity revalidates the published output before requesting original deletion. Android 11+ owns the deletion consent prompt.

## Limits of validation
No successful physical-device or emulator export was executed in this environment. Actual Samsung export speed, hardware codec selection, HDR conversion, preview/export visual matching, foreground lifecycle, and deletion-consent behavior require on-device validation. The automated checks establish compilation and tested parser/metadata policy behavior, not end-to-end video correctness or performance. Start with a short disposable clip and keep the delete-original option off for the first comparison.

## 1.2.0 — Playback screen
The player gives the video the full viewport and composites the controls over it. Unit tests cover fit and crop sizing for portrait and landscape media and ensure seeking remains within the video duration.

On-device verification remains pending. Check that the controls fade after three seconds, that TalkBack keeps them visible, and that rotating the screen keeps the playback position. Verify that the SRT export opens from the options menu.

Release build, Android lint and all 14 unit tests passed. APK signing certificate matches the previous release.

## 1.3.0 — 2026-11-22
- GitHub Actions: `testDebugUnitTest`, `lintDebug` and `assembleRelease` passed (BUILD SUCCESSFUL). The old workflow failed at `setup-android` since 1.1.0; it now uses the runner's preinstalled SDK.
- APK signed with the new stable key in `signing/`; certificate SHA-256 `AC:2D:7F:A1:F1:85:9A:71:34:04:4F:10:2C:2C:87:6F:3C:2E:A6:5E:96:B0:39:6C:7D:6C:0E:6F:BE:AD:77:66`. Not upgrade-compatible with 1.0–1.2 (original key lost).
- Playback moved from VideoView/MediaPlayer to Media3 ExoPlayer. Uncaught exceptions are saved and shown on next launch.
- Burn: caption strip overlay instead of a full-frame bitmap; Presentation pass only when downscaling; output re-check is metadata + byte size (decoded frame check stays on the temp file, using sync frames).
- Not run on a device here. The original playback crash was not reproduced; if it recurs, the in-app crash report gives the stack trace.

## 1.3.1 — 2026-11-22
- Fixed launch crash on Android 17 (SM-S918B): `PhoneWindow.getInsetsController()` NPE because it was called before the decor view existed. The decor is now created first and the controller is taken from the decor view.
