package me.jakepark.rclonesftp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.service.quicksettings.TileService;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public final class SftpService extends Service {
    static final String STOP = "me.jakepark.rclonesftp.STOP";
    private static final String DISMISS_NOTIFICATION = "me.jakepark.rclonesftp.DISMISS_NOTIFICATION";
    private static final String REFRESH_NOTIFICATION = "me.jakepark.rclonesftp.REFRESH_NOTIFICATION";
    private static final String DETAILS_CHANNEL = "sftp";
    private static final String BACKGROUND_CHANNEL = "sftp-background";
    private static final int DETAILS_NOTIFICATION_ID = 2022;
    private static final int BACKGROUND_NOTIFICATION_ID = 2023;

    enum Phase {
        OFF(R.string.server_off),
        STARTING(R.string.server_starting),
        ON(R.string.server_on),
        STOPPING(R.string.server_stopping);

        final int label;

        Phase(int label) {
            this.label = label;
        }

        boolean transitioning() {
            return this == STARTING || this == STOPPING;
        }
    }

    record Status(String message, Phase phase) {
        boolean active() {
            return phase != Phase.OFF;
        }
    }

    private static volatile Status status = new Status("Stopped", Phase.OFF);

    static Status status() {
        return status;
    }

    static void refreshControls(Context context) {
        ServerWidget.refresh(context);
        TileService.requestListeningState(context, new ComponentName(context, ServerTile.class));
    }

    private void updateStatus(String message, Phase phase) {
        status = new Status(message, phase);
        refreshControls(this);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private ServerRun run;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, SftpService.class));
    }

    static void stop(Context context) {
        context.startService(new Intent(context, SftpService.class).setAction(STOP));
    }

    static void toggle(Context context) {
        switch (status.phase()) {
            case ON -> stop(context);
            case OFF -> {
                if (ServerSettings.isConfigured(context)) start(context);
            }
            default -> { }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (REFRESH_NOTIFICATION.equals(action)) {
            if (run == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
            publishForegroundNotification(status.message());
            return START_STICKY;
        }
        if (STOP.equals(action) || DISMISS_NOTIFICATION.equals(action)) {
            if (run != null) {
                if (DISMISS_NOTIFICATION.equals(action) && !ServerSettings.showNotification(this)) {
                    return START_STICKY;
                }
                if (status.phase() != Phase.STOPPING) {
                    updateStatus(getString(R.string.server_stopping), Phase.STOPPING);
                    run.cancel();
                }
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (run != null) {
            return START_STICKY;
        }

        var settings = ServerSettings.load(this);
        publishForegroundNotification("Starting on port " + settings.port());

        updateStatus(getString(R.string.server_starting), Phase.STARTING);
        run = new ServerRun(settings);
        new Thread(run, "rclone-sftp").start();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (run != null) {
            run.cancel();
            run = null;
            updateStatus("Stopped", Phase.OFF);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    static void refreshNotification(Context context) {
        if (status().active()) {
            context.startService(new Intent(context, SftpService.class).setAction(REFRESH_NOTIFICATION));
        }
    }

    private void publishForegroundNotification(String message) {
        boolean showDetails = ServerSettings.showNotification(this);
        String channel = showDetails ? DETAILS_CHANNEL : BACKGROUND_CHANNEL;
        int id = showDetails ? DETAILS_NOTIFICATION_ID : BACKGROUND_NOTIFICATION_ID;
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(channel, getString(showDetails
                ? R.string.server_notification_channel : R.string.background_notification_channel),
                NotificationManager.IMPORTANCE_LOW));

        var builder = new Notification.Builder(this, channel)
                .setSmallIcon(R.drawable.server)
                .setContentTitle(getString(R.string.app_name))
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (showDetails) {
            int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
            var open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), flags);
            var stop = PendingIntent.getService(this, 1,
                    new Intent(this, SftpService.class).setAction(STOP), flags);
            var dismiss = PendingIntent.getService(this, 2,
                    new Intent(this, SftpService.class).setAction(DISMISS_NOTIFICATION), flags);
            builder.setContentText(message)
                    .setContentIntent(open)
                    .setDeleteIntent(dismiss)
                    .addAction(new Notification.Action.Builder(null, getString(R.string.stop), stop).build());
        } else {
            builder.setContentText(getString(R.string.server_running_in_background));
        }

        // Changing the foreground ID removes the old notification without stopping the service.
        var notification = builder.build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(id, notification);
        }
    }

    private final class ServerRun implements Runnable {
        private final ServerSettings settings;
        private Process process;
        private volatile boolean cancelled;

        ServerRun(ServerSettings settings) {
            this.settings = settings;
        }

        synchronized void cancel() {
            cancelled = true;
            if (process != null) {
                Process child = process;
                child.destroy();
                new Thread(() -> {
                    try {
                        if (!child.waitFor(2, TimeUnit.SECONDS)) child.destroyForcibly();
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                    }
                }, "rclone-stop").start();
            }
        }

        @Override
        public void run() {
            String result;
            Process child = null;
            try {
                File folder = settings.check();
                // Keep the automatically generated SSH host keys across app launches.
                File cache = new File(getFilesDir(), "rclone-state");
                var command = new ProcessBuilder(
                        new File(getApplicationInfo().nativeLibraryDir, "librclone.so").getPath(),
                        "serve", "sftp", folder.getPath(), "--addr", ":" + settings.port(),
                        "--user", settings.username(), "--authorized-keys", "/dev/null",
                        "--config", "/dev/null", "--cache-dir", cache.getPath(),
                        "--vfs-cache-mode", "writes", "--vfs-write-back", "0s",
                        "--log-level", "NOTICE");
                command.environment().put("RCLONE_PASS", settings.password());
                command.environment().put("HOME", getFilesDir().getPath());
                command.environment().put("TMPDIR", getCacheDir().getPath());
                command.redirectErrorStream(true);
                synchronized (this) {
                    if (cancelled) throw new IOException("Stopped");
                    child = command.start();
                    process = child;
                }
                child.getOutputStream().close();
                String lastLine = "";
                try (var output = new BufferedReader(new InputStreamReader(child.getInputStream(),
                        StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = output.readLine()) != null) {
                        lastLine = line;
                        if (line.contains("SFTP server listening on")) {
                            main.post(() -> {
                                if (run != this || cancelled) return;
                                String message = "Listening on port " + settings.port();
                                updateStatus(message, Phase.ON);
                                if (ServerSettings.showNotification(SftpService.this)) {
                                    publishForegroundNotification(message);
                                }
                            });
                        }
                    }
                }
                int exit = child.waitFor();
                String detail = lastLine.replace(settings.password(), "[redacted]").trim();
                result = detail.isEmpty() ? "rclone exited with code " + exit : detail;
            } catch (IOException error) {
                result = error.getMessage();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                result = "rclone was interrupted.";
            } finally {
                if (child != null && child.isAlive()) child.destroyForcibly();
            }
            String failure = result;
            main.post(() -> finish(cancelled ? "Stopped" : "Server stopped. " + failure));
        }

        private void finish(String message) {
            if (run != this) return;
            updateStatus(message, Phase.OFF);
            run = null;
            stopSelf();
        }
    }
}
