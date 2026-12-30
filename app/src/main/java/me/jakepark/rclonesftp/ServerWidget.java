package me.jakepark.rclonesftp;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

public final class ServerWidget extends AppWidgetProvider {
    private static final String TOGGLE = "me.jakepark.rclonesftp.WIDGET_TOGGLE";

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] widgetIds) {
        manager.updateAppWidget(widgetIds, views(context));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (TOGGLE.equals(intent.getAction())) {
            SftpService.toggle(context);
            refresh(context);
        } else {
            super.onReceive(context, intent);
        }
    }

    static void refresh(Context context) {
        var manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, ServerWidget.class));
        if (ids.length > 0) {
            manager.updateAppWidget(ids, views(context));
        }
    }

    private static RemoteViews views(Context context) {
        var phase = SftpService.status().phase();
        boolean needsSetup = phase == SftpService.Phase.OFF && !ServerSettings.isConfigured(context);
        var views = new RemoteViews(context.getPackageName(), R.layout.server_widget);
        String label = context.getString(needsSetup ? R.string.server_setup : phase.label);
        views.setTextViewText(R.id.server_widget_status, label);
        views.setInt(R.id.server_widget_icon, "setAlpha", phase == SftpService.Phase.ON ? 217 : 128);
        views.setContentDescription(R.id.server_toggle,
                context.getString(R.string.server_widget_text, context.getString(R.string.app_name), label));
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent action;
        if (phase.transitioning()) {
            action = null;
        } else if (needsSetup) {
            action = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class), flags);
        } else {
            action = PendingIntent.getBroadcast(context, 0,
                    new Intent(context, ServerWidget.class).setAction(TOGGLE), flags);
        }
        views.setOnClickPendingIntent(R.id.server_toggle, action);
        return views;
    }
}
