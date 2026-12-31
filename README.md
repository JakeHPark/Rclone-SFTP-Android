# Rclone SFTP for Android

Serve a folder on an Android phone over SFTP. The app runs the bundled
`rclone serve sftp` in a foreground service. It can start automatically after
the first unlock following a reboot.

## Screenshots

<p>
  <a href="screenshots/app.jpg"><img src="screenshots/app.jpg" width="210" alt="Rclone SFTP app showing the running server and connection settings"></a>
  <a href="screenshots/quick-settings.jpg"><img src="screenshots/quick-settings.jpg" width="210" alt="Rclone SFTP Quick Settings tile with the server on"></a>
  <a href="screenshots/home-screen-widget.jpg"><img src="screenshots/home-screen-widget.jpg" width="210" alt="Rclone SFTP home-screen widget with the server on"></a>
</p>

![Dolphin](https://raw.githubusercontent.com/JakeHPark/Rclone-SFTP-Android/refs/heads/main/screenshots/dolphin.png)

## Set up

1. Download the APK from [GitHub Releases][releases] and install it on a
   64-bit ARM device running Android 11 or later.
2. Open the app and grant **All files access** so it can read and write your
   shared storage.
3. Tap **Shared folder** to choose a folder in internal shared storage. Enter
   a port, username and password. The default port is `2222`.
4. Enable **Start after boot** if you want that behavior, then **Save settings**
   or **Start server**.
5. Use the IP address and port shown at the top of the app to connect. For example,
   in Dolphin, open `sftp://USERNAME@PHONE_IP:2222/` and enter the password in
   the authentication dialogue. For me, that's `sftp://jakehpark@192.168.0.124:2222/`.
   You can also elide the username and open `sftp://PHONE_IP:2222/` if you want to enter it
   manually. The slash at the end should generally be included by convention;
   Dolphin currently [glitches](https://bugs.kde.org/show_bug.cgi?id=531122) without it.

Enable **Show detailed server notification** to see the server status and a
**Stop** button in the notification drawer. If Android lets you swipe this
notification away, doing so stops the server. The setting is off by default.
Turning it off clears the detailed notification and keeps the server running.
Android controls whether the required **Background service** notification
appears. Use **Android notification settings** to manage it.

The endpoint serves only the configured folder. It listens on the phone's
network interfaces, so use a trusted network and a unique password. The app
stores the password and generated SSH host keys in its private storage. A server previously using
the same address and port will have a different SSH host key.

## Write caching

The bundled rclone supports opening the same SFTP file for both reading and
writing.

The server uses `--vfs-cache-mode writes` so clients can reopen and modify
partially written files. This lets desktop browsers like Firefox save downloads
to the phone directly, which reopens the download's `.part` file while writing it.

Writes are staged in the app's private storage on the phone before rclone
copies them into the shared folder. This uses temporary disk space and can
delay when a completed write appears in the shared folder. Read-only
transfers bypass the write cache.

## Updates

The app checks [GitHub Releases][releases] when opened, at most once a day.
Turn off **Check for updates automatically** to disable that, or tap
**Check for updates** to check at any time. When a new version is available,
the app shows the changelog and asks before downloading the signed APK.
After the download, Android asks you to confirm the installation. The first
time, you may also need to allow installs from Rclone SFTP in Android settings.

## Build

Use JDK 21, Go 1.26 or newer, Android SDK 36 and NDK `28.2.13676358`. Set
`ANDROID_HOME` to your SDK directory. Set `ANDROID_NDK_HOME` if the NDK
is installed somewhere else. The native build applies the bundled SFTP patch
with `patch`.

```sh
./gradlew :app:assembleRelease
```

The build produces an unsigned APK at
`app/build/outputs/apk/release/app-release-unsigned.apk`. GitHub Actions signs
release builds from `main` and uploads the installable APK as the
`rclone-sftp-android-release.apk` artifact. To publish a stable release, bump `versionName` and `versionCode`
and push a matching annotated tag such as `v1.0.0`. The workflow publishes
the signed APK to GitHub Releases and uses the tag message for the release title
and changelog.
[GitHub Actions builds][actions]

The signing job reads `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` from repository secrets.
Use the same signing key for future updates.

The app is licensed under the [MIT License](LICENSE).
The bundled [rclone][rclone] is built from the pinned Go module with the local
filesystem backend and SFTP serving command.

[actions]: https://github.com/JakeHPark/Rclone-SFTP-Android/actions/workflows/build.yml
[rclone]: https://github.com/rclone/rclone
[releases]: https://github.com/JakeHPark/Rclone-SFTP-Android/releases/latest
