package me.jakepark.rclonesftp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import java.io.File;
import java.io.IOException;

record ServerSettings(String folder, String username, String password, int port, boolean startOnBoot) {
    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("sftp", Context.MODE_PRIVATE);
    }

    static ServerSettings load(Context context) {
        var prefs = preferences(context);
        return new ServerSettings(
                prefs.getString("folder", Environment.getExternalStorageDirectory().getPath()),
                prefs.getString("username", "user"),
                prefs.getString("password", ""),
                prefs.getInt("port", 2222),
                prefs.getBoolean("startOnBoot", false));
    }

    static boolean showNotification(Context context) {
        return preferences(context).getBoolean("showNotification", false);
    }

    static void setShowNotification(Context context, boolean enabled) {
        preferences(context).edit().putBoolean("showNotification", enabled).apply();
    }

    static boolean isConfigured(Context context) {
        return Environment.isExternalStorageManager() && !load(context).password().isEmpty();
    }

    void save(Context context) throws IOException {
        if (!preferences(context).edit()
                .putString("folder", folder)
                .putString("username", username)
                .putString("password", password)
                .putInt("port", port)
                .putBoolean("startOnBoot", startOnBoot)
                .commit()) {
            throw new IOException("Could not save server settings.");
        }
    }

    File check() throws IOException {
        if (port < 1024 || port > 65535) {
            throw new IOException("Enter a port from 1024 to 65535.");
        }
        if (username.trim().isEmpty() || username.codePoints().anyMatch(Character::isWhitespace)) {
            throw new IOException("Enter a username without spaces.");
        }
        if (password.trim().isEmpty()) {
            throw new IOException("Enter a password for SFTP access.");
        }
        return checkFolder(folder);
    }

    static File checkFolder(String folder) throws IOException {
        if (!Environment.isExternalStorageManager()) {
            throw new IOException("Grant all files access to serve a shared folder.");
        }
        File shared = Environment.getExternalStorageDirectory().getCanonicalFile();
        File directory = new File(folder).getCanonicalFile();
        if (!directory.toPath().startsWith(shared.toPath()) || !directory.isDirectory()
                || !directory.canRead() || !directory.canWrite()) {
            throw new IOException("Choose a readable and writable folder in shared storage.");
        }
        return directory;
    }
}
