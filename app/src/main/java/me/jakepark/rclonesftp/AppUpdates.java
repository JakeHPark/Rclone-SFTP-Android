package me.jakepark.rclonesftp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Button;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

final class AppUpdates {
    private static final String REPOSITORY = "JakeHPark/Rclone-SFTP-Android";
    private static final String APK_NAME = "rclone-sftp-android-release.apk";
    private static final String LAST_CHECK = "lastCheck";
    private static final long CHECK_INTERVAL = TimeUnit.DAYS.toMillis(1);
    private static final Pattern STABLE_VERSION = Pattern.compile("v?([0-9]+)\\.([0-9]+)\\.([0-9]+)");

    private final Activity activity;
    private final Button checkButton;
    private final SharedPreferences preferences;
    private boolean resumed;
    private boolean busy;
    private boolean waitingForInstallPermission;
    private File readyApk;
    private Runnable pendingResult;

    AppUpdates(Activity activity, Button checkButton) {
        this.activity = activity;
        this.checkButton = checkButton;
        preferences = activity.getSharedPreferences("updates", Activity.MODE_PRIVATE);
        checkButton.setOnClickListener(view -> check(true));
    }

    boolean isAutomatic() {
        return preferences.getBoolean("automatic", true);
    }

    void setAutomatic(boolean enabled) {
        preferences.edit().putBoolean("automatic", enabled).apply();
        if (enabled) {
            check(false);
        }
    }

    void onResume() {
        resumed = true;
        if (readyApk != null) {
            requestInstall();
        } else if (pendingResult != null) {
            var result = pendingResult;
            pendingResult = null;
            result.run();
        } else {
            check(false);
        }
    }

    void onPause() {
        resumed = false;
    }

    private void check(boolean manual) {
        long elapsed = System.currentTimeMillis() - preferences.getLong(LAST_CHECK, 0);
        if (busy || !resumed || (!manual && (!isAutomatic()
                || (elapsed >= 0 && elapsed < CHECK_INTERVAL)))) {
            return;
        }
        busy = true;
        checkButton.setEnabled(false);
        new Thread(() -> {
            try {
                var installed = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
                Release update = findUpdate(installed.versionName);
                activity.runOnUiThread(() -> complete(manual, update, false));
            } catch (IOException | JSONException | PackageManager.NameNotFoundException error) {
                activity.runOnUiThread(() -> complete(manual, null, true));
            }
        }, "github-update-check").start();
    }

    private void complete(boolean manual, Release update, boolean failed) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (!resumed) {
            pendingResult = () -> complete(manual, update, failed);
            return;
        }
        busy = false;
        checkButton.setEnabled(true);
        preferences.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply();
        if (!manual && !isAutomatic()) {
            return;
        }
        if (update != null) {
            var dialog = new AlertDialog.Builder(activity)
                    .setTitle(activity.getString(R.string.update_available, update.version()))
                    .setPositiveButton(R.string.download_update, (window, button) -> download(update))
                    .setNegativeButton(android.R.string.cancel, null);
            if (!update.changelog().trim().isEmpty()) {
                dialog.setMessage(update.changelog());
            }
            dialog.show();
        } else if (manual) {
            Toast.makeText(activity, failed ? R.string.update_check_failed : R.string.no_update_available,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void download(Release release) {
        busy = true;
        checkButton.setEnabled(false);
        checkButton.setText(R.string.update_downloading);
        var context = activity.getApplicationContext();
        new Thread(() -> {
            File apk;
            try {
                apk = UpdateApk.download(context, release);
            } catch (IOException | PackageManager.NameNotFoundException | SecurityException error) {
                apk = null;
            }
            File result = apk;
            activity.runOnUiThread(() -> downloadFinished(result));
        }, "github-update-download").start();
    }

    private void downloadFinished(File apk) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            if (apk != null) {
                apk.delete();
            }
            return;
        }
        if (apk == null) {
            if (resumed) {
                finishDownload(R.string.update_download_failed);
            } else {
                pendingResult = () -> finishDownload(R.string.update_download_failed);
            }
            return;
        }
        readyApk = apk;
        if (resumed) {
            requestInstall();
        }
    }

    private void requestInstall() {
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                if (waitingForInstallPermission) {
                    finishDownload(R.string.update_install_not_allowed);
                    return;
                }
                waitingForInstallPermission = true;
                Toast.makeText(activity, R.string.update_allow_installs, Toast.LENGTH_LONG).show();
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", activity.getPackageName(), null)));
                return;
            }
            Uri apkUri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", readyApk);
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(apkUri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            finishDownload(0);
        } catch (ActivityNotFoundException | IllegalArgumentException | SecurityException error) {
            finishDownload(R.string.update_install_failed);
        }
    }

    private void finishDownload(int error) {
        if (error != 0) {
            if (readyApk != null) {
                readyApk.delete();
            }
            Toast.makeText(activity, error, Toast.LENGTH_LONG).show();
        }
        readyApk = null;
        waitingForInstallPermission = false;
        busy = false;
        checkButton.setText(R.string.check_for_updates);
        checkButton.setEnabled(true);
    }

    private static Release findUpdate(String installedVersion) throws IOException, JSONException {
        var url = new URL("https://api.github.com/repos/" + REPOSITORY + "/releases/latest");
        var connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(10000);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("X-GitHub-Api-Version", "2026-03-10");
        connection.setRequestProperty("User-Agent", "Rclone-SFTP-Android");
        try {
            int response = connection.getResponseCode();
            if (response == HttpURLConnection.HTTP_NOT_FOUND) {
                return null;
            }
            if (response != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub returned HTTP " + response);
            }
            try (var reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
                var body = new StringBuilder();
                char[] chunk = new char[4096];
                int read;
                while ((read = reader.read(chunk)) != -1) {
                    body.append(chunk, 0, read);
                    if (body.length() > 1024 * 1024) {
                        throw new IOException("GitHub release response is too large");
                    }
                }
                return parseUpdate(installedVersion, new JSONObject(body.toString()));
            }
        } finally {
            connection.disconnect();
        }
    }

    static Release parseUpdate(String installedVersion, JSONObject release) throws IOException, JSONException {
        String tag = release.getString("tag_name");
        if (version(tag).compareTo(version(installedVersion)) <= 0) {
            return null;
        }
        var assets = release.getJSONArray("assets");
        String downloadPrefix = "https://github.com/" + REPOSITORY + "/releases/download/";
        String downloadSuffix = tag + "/" + APK_NAME;
        for (int i = 0; i < assets.length(); i++) {
            var asset = assets.getJSONObject(i);
            String url = asset.optString("browser_download_url");
            if (APK_NAME.equals(asset.optString("name"))
                    && url.regionMatches(true, 0, downloadPrefix, 0, downloadPrefix.length())
                    && url.substring(downloadPrefix.length()).equals(downloadSuffix)) {
                return new Release(tag, url, release.isNull("body") ? "" : release.optString("body"),
                        asset.optLong("size"), asset.optString("digest"));
            }
        }
        throw new IOException("Latest GitHub release is missing its APK");
    }

    private static Version version(String text) throws IOException {
        var matcher = STABLE_VERSION.matcher(text == null ? "" : text);
        if (!matcher.matches()) {
            throw new IOException("Unsupported release version");
        }
        try {
            return new Version(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3)));
        } catch (NumberFormatException error) {
            throw new IOException("Invalid release version", error);
        }
    }

    private record Version(int major, int minor, int patch) implements Comparable<Version> {
        @Override
        public int compareTo(Version other) {
            int result = Integer.compare(major, other.major);
            if (result == 0) {
                result = Integer.compare(minor, other.minor);
            }
            return result == 0 ? Integer.compare(patch, other.patch) : result;
        }
    }

    record Release(String version, String apkUrl, String changelog, long size, String digest) { }
}
