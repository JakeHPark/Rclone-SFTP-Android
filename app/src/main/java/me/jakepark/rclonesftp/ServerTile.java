package me.jakepark.rclonesftp;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class ServerTile extends TileService {
    @Override
    public void onTileAdded() {
        super.onTileAdded();
        // Active tiles need a listening request even if the server state hasn't changed.
        requestListeningState(this, new ComponentName(this, ServerTile.class));
    }

    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        var phase = SftpService.status().phase();
        if (phase.transitioning()) {
            tile.setState(Tile.STATE_UNAVAILABLE);
        } else {
            tile.setState(phase == SftpService.Phase.ON ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        }
        int label = phase == SftpService.Phase.OFF && !ServerSettings.isConfigured(this)
                ? R.string.server_setup : phase.label;
        tile.setSubtitle(getString(label));
        tile.updateTile();
    }

    @Override
    public void onClick() {
        if (SftpService.status().phase() == SftpService.Phase.OFF
                && !ServerSettings.isConfigured(this)) {
            Intent setup = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, setup,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                openSetupOnOlderAndroid(setup);
            }
            return;
        }
        SftpService.toggle(this);
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private void openSetupOnOlderAndroid(Intent setup) {
        startActivityAndCollapse(setup);
    }
}
