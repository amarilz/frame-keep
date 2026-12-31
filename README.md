# Frame Keep

Frame Keep is a Kotlin Multiplatform video player for Android and iOS. It keeps a local library, remembers where you stopped and sends selected clips to your own email address. The interface is in English.

## Watching videos

- Use **Import video** to choose a movie in Files, including Google Drive when its file provider is available. You can also share a video from another app. On iOS, open Frame Keep after the share extension finishes.
- Frame Keep copies the video into private storage and identifies duplicates by content. Importing adds a video to the library without starting it or interrupting playback. Sharing identical bytes under another name keeps the existing copy.
- Use **−** and **+** to adjust speed from 1× to 3× in 0.1× steps. The setting applies to every video. The player requests pitch preservation and supports background audio, lock-screen controls and 15-second jumps.
- Open the speed controls to toggle **Skip pauses**. It starts off and applies to all videos. The player checks decoded audio during playback. Importing and opening the library require no audio analysis.
- Android follows [Pocket Casts for Android](https://github.com/Automattic/pocket-casts-android/blob/main/modules/services/repositories/src/main/java/au/com/shiftyjelly/pocketcasts/repositories/playback/ShiftyAudioProcessorChain.kt) in Mad Max mode. A run of at least 83 ms with every sample at or below 250 in absolute value on a signed 16-bit scale qualifies for trimming. On iOS, the player skips runs of at least four consecutive 1,152-frame windows below 0.005 RMS, following [Pocket Casts for iOS](https://github.com/Automattic/pocket-casts-ios/blob/trunk/podcasts/AudioReadTask.swift#L366-L400). Audible background noise can keep a pause intact. Very quiet speech can be skipped.
- Tap the chart in the library to see **Playback statistics**. Both totals show days, hours, minutes and seconds saved since tracking began. At 2×, playing 40 seconds and skipping 20 seconds saves 20 seconds through speed and 10 seconds through skipped pauses. Manual seeks and previews are excluded. Replays count again and deleting a video keeps the totals.
- The remaining time uses the original timeline and the current speed. It excludes only time already skipped. Seeking, clip boundaries, previews and exports use the original timeline.
- The same player stays at the bottom of the library and video views. **Library** keeps the audio playing while you browse. Tap the title or thumbnail to switch between the list and the video. Drag the progress bar to seek, jump 15 seconds, pause, resume or tap the speed to adjust it. Tap **×** to stop and save your position. A completed video appears in gray. Playing it again starts it from the beginning. Long-press a library row to mark a video as watched, reset it to unwatched or delete it. Deleting a video also removes its saved position.

## Sending a clip

1. Tap the envelope to open **Outbox**, then choose **Email settings** or **Set up email**. Gmail uses your email address and a Google app password. For another SMTP provider, configure the host, port, username, password and either implicit TLS or STARTTLS. The server must support SMTP AUTH PLAIN over TLS. The sender and recipient are the same address.
2. Tap **Create clip**. Playback pauses. The initial selection covers up to 60 seconds centered on the current position. Near either end, it shifts to fit the full minute when possible.
3. Drag the selection to move it. Drag either edge to resize it. The timeline covers up to three minutes. The preview follows the dragged edge and loops at 1× when released.
4. **Export clip** shows the actual attachment size after preparing an MP4. The estimate uses the average size per second of the original. The first export uses the normal quality settings. A precise cut or a format conversion can require re-encoding.
5. The app uses an 18 MB attachment limit to allow for email encoding overhead. For larger clips, choose **Compress** or **Adjust selection**. Check the actual size again and confirm with **Send email**.

The subject includes the video name and original time range, for example `[Frame Keep] Lecture.mp4 · 04:30–05:30`. Long names are shortened to fit the outbox filename. The outbox holds an independent copy until the server accepts it or you remove it. The dot on the envelope indicates a pending upload or a delivery problem. It disappears when the last clip is accepted. A failed delivery pauses the queue. Open **Outbox** to see the failure and retry. A missing final SMTP reply can cause a duplicate if the server already accepted the message.

## Project structure

- `shared/src/commonMain` contains Compose screens, the video library, playback state, selection rules and the SMTP queue.
- `shared/src/androidMain` uses Android Media3, a media session service and Android Keystore.
- `iosApp/iosApp` uses AVFoundation, MediaPlayer and Keychain. `iosApp/ShareExtension` stages shared videos in the app group.
- The settings, SMTP adapters, delivery queue and local SMTP tests are adapted from Thought Mail. The test layout and run configurations follow Readmark.

## Running the app

Install JDK 17 or newer and the Android SDK with platform 37.1. Use Android Studio or build with Gradle.

```sh
./gradlew :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

On macOS, open `iosApp/iosApp.xcodeproj` in Xcode and run the `iosApp` scheme on an Apple silicon simulator. The Xcode build invokes Gradle to embed the Kotlin framework. For a physical device, create `iosApp/Configuration/Signing.local.xcconfig` with `IOS_DEVELOPMENT_TEAM = YOUR_TEAM_ID`. Git ignores this file. Both targets inherit the local team. Enable the same App Group (`group.com.amarildo.framekeep`) for the app and its share extension. If you use a different group, update the entitlements and both Swift group lookups.

## Tests

Run the common tests on the Android host and the iOS simulator target.

```sh
./gradlew :shared:testAndroidHostTest :shared:iosSimulatorArm64Test
```

The `androidIntegrationTest` and `iosIntegrationTest` IDE configurations run the shared tests, the isolated video workflow and local SMTP tests. The suites require Python 3, FFmpeg and OpenSSL with `req -addext`. Start one Android emulator for the Android suite. The iOS runner uses the booted simulator or creates a disposable iPhone 17. Pass `-PiosSimulator=<UDID>` to select one explicitly.

```sh
androidApp/run-integration-tests.sh
./gradlew :iosIntegrationTest
```

The video tests verify silence skipping with a 12-second fixture containing a low-volume interval between two louder tones. They also import a synthetic fixture, change speed, drag a selection, export a clip and return to the saved video. Android checks the output duration and both tracks. iOS checks the saved speed after relaunch. The SMTP tests use a loopback server and synthetic credentials to check both TLS modes, message contents, byte-for-byte attachment integrity and retry behavior. They do not send to a personal mailbox.

Android reports are under `androidApp/build/reports/androidTests/connected/integration/`. The iOS runner prints the log directory under `build/ios-integration/`.
