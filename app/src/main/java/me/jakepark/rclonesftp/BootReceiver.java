package me.jakepark.rclonesftp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Environment;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent event) {
        String action = event.getAction();
        if (action == null) {
            return;
        }

        switch (action) {
            case Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                startIfEnabled(context);
            default -> { }
        }
    }

    private void startIfEnabled(Context context) {
        if (!Environment.isExternalStorageManager() || !ServerSettings.load(context).startOnBoot()) {
            return;
        }

        try {
            SftpService.start(context);
        } catch (IllegalStateException | SecurityException error) {
            Log.w("RcloneSftp", "Could not start the SFTP service automatically", error);
        }
    }
}
