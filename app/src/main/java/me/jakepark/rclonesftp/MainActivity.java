package me.jakepark.rclonesftp;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.LinkedHashMap;
import java.util.Map;

public final class MainActivity extends Activity {
    private static final int REQUEST_NOTIFICATIONS = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Network, LinkProperties> localNetworks = new LinkedHashMap<>();
    private final ConnectivityManager.NetworkCallback localNetworkCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
                    localNetworks.put(network, properties);
                    renderStatus();
                }

                @Override
                public void onLost(Network network) {
                    localNetworks.remove(network);
                    renderStatus();
                }
            };

    private Button folder;
    private EditText username;
    private EditText password;
    private EditText port;
    private Switch boot;
    private Button save;
    private Button start;
    private Button stop;
    private Button grant;
    private TextView status;
    private AppUpdates updates;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            renderStatus();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        var scrolling = new ScrollView(this);
        scrolling.setFillViewport(true);
        scrolling.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        var form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22), dp(24), dp(22), dp(24));
        scrolling.addView(form);
        setContentView(scrolling);

        var title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextSize(28);
        form.addView(title);

        status = new TextView(this);
        status.setTextSize(17);
        status.setPadding(0, dp(8), 0, dp(16));
        form.addView(status);

        var stored = ServerSettings.load(this);
        var folderLabel = new TextView(this);
        folderLabel.setText(R.string.shared_folder);
        folderLabel.setPadding(0, dp(8), 0, 0);
        form.addView(folderLabel);
        folder = button(form, stored.folder(), 0);
        folder.setAllCaps(false);
        folder.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        folder.setId(View.generateViewId());
        folderLabel.setLabelFor(folder.getId());
        setSharedFolder(stored.folder());
        folder.setOnClickListener(view -> FolderPicker.show(this, folder.getText().toString(),
                selected -> setSharedFolder(selected.getPath())));
        port = field(form, "Port", String.valueOf(stored.port()), InputType.TYPE_CLASS_NUMBER);
        username = field(form, "Username", stored.username(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        password = field(form, "Password", stored.password(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);

        var switchTheme = new ContextThemeWrapper(this, R.style.RcloneSwitchTheme);
        boot = new Switch(switchTheme);
        boot.setText("Start after boot");
        boot.setChecked(stored.startOnBoot());
        boot.setPadding(0, dp(14), 0, dp(14));
        form.addView(boot);

        var notifications = new Switch(switchTheme);
        notifications.setText(R.string.show_server_notification);
        notifications.setChecked(ServerSettings.showNotification(this));
        notifications.setOnCheckedChangeListener((view, enabled) -> {
            ServerSettings.setShowNotification(this, enabled);
            SftpService.refreshNotification(this);
            if (enabled && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS },
                        REQUEST_NOTIFICATIONS);
            }
        });
        form.addView(notifications);

        var notificationHelp = new TextView(this);
        notificationHelp.setText(R.string.server_notification_help);
        notificationHelp.setPadding(0, dp(4), 0, 0);
        form.addView(notificationHelp);
        button(form, getString(R.string.android_notification_settings), 8).setOnClickListener(view ->
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));

        grant = button(form, "Grant all files access", 16);
        grant.setOnClickListener(view -> startActivity(new Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.fromParts("package", getPackageName(), null))));

        save = button(form, "Save settings", 16);
        save.setOnClickListener(view -> saveSettings(false));
        start = button(form, "Start server", 8);
        start.setOnClickListener(view -> saveSettings(true));
        stop = button(form, "Stop server", 8);
        stop.setOnClickListener(view -> SftpService.stop(this));

        var automaticUpdates = new Switch(switchTheme);
        automaticUpdates.setText(R.string.check_for_updates_automatically);
        automaticUpdates.setPadding(0, dp(16), 0, dp(4));
        form.addView(automaticUpdates);
        updates = new AppUpdates(this, button(form, getString(R.string.check_for_updates), 8));
        automaticUpdates.setChecked(updates.isAutomatic());
        automaticUpdates.setOnCheckedChangeListener((view, enabled) -> updates.setAutomatic(enabled));
        renderStatus();
    }

    @Override
    public void onResume() {
        super.onResume();
        var localNetworkRequest = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build();
        getSystemService(ConnectivityManager.class)
                .registerNetworkCallback(localNetworkRequest, localNetworkCallback, handler);
        SftpService.refreshControls(this);
        refresh.run();
        updates.onResume();
    }

    @Override
    public void onPause() {
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(localNetworkCallback);
        localNetworks.clear();
        handler.removeCallbacks(refresh);
        updates.onPause();
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NOTIFICATIONS) {
            SftpService.refreshNotification(this);
        }
    }

    private void renderStatus() {
        var current = SftpService.status();
        String message = current.message();
        if (current.phase() == SftpService.Phase.ON) {
            InetAddress address = localAddress();
            if (address != null) {
                message = getString(R.string.server_status_with_ip, message, address.getHostAddress());
            }
        }
        if (!message.contentEquals(status.getText())) {
            status.setText(message);
        }
        boolean access = Environment.isExternalStorageManager();
        grant.setVisibility(access ? View.GONE : View.VISIBLE);
        folder.setEnabled(access);
        start.setEnabled(!current.active() && access);
        save.setEnabled(!current.active() && access);
        stop.setVisibility(current.active() ? View.VISIBLE : View.GONE);
    }

    private InetAddress localAddress() {
        InetAddress ipv6 = null;
        for (var properties : localNetworks.values()) {
            for (var link : properties.getLinkAddresses()) {
                InetAddress address = link.getAddress();
                if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                        || address.isLinkLocalAddress() || address.isMulticastAddress()) {
                    continue;
                }
                if (address instanceof Inet4Address) {
                    return address;
                }
                if (ipv6 == null) {
                    ipv6 = address;
                }
            }
        }
        return ipv6;
    }

    private void setSharedFolder(String path) {
        folder.setText(path);
        folder.setContentDescription(getString(R.string.shared_folder_picker_description, path));
    }

    private void saveSettings(boolean run) {
        try {
            var settings = new ServerSettings(
                    folder.getText().toString(), username.getText().toString().trim(),
                    password.getText().toString(), Integer.parseInt(port.getText().toString()),
                    boot.isChecked());
            settings.check();
            settings.save(this);
            SftpService.refreshControls(this);
            if (run) {
                SftpService.start(this);
            } else {
                inform("Settings saved");
            }
        } catch (NumberFormatException error) {
            inform("Enter a port from 1024 to 65535.");
        } catch (IOException | IllegalStateException | SecurityException error) {
            inform(error.getMessage());
        }
    }

    private EditText field(LinearLayout parent, String title, String value, int type) {
        var label = new TextView(this);
        label.setText(title);
        label.setPadding(0, dp(8), 0, 0);
        parent.addView(label);

        var input = new EditText(this);
        input.setId(View.generateViewId());
        label.setLabelFor(input.getId());
        input.setInputType(type);
        input.setSingleLine();
        input.setText(value);
        parent.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return input;
    }

    private Button button(LinearLayout parent, String title, int topMargin) {
        var button = new Button(this);
        button.setText(title);
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(topMargin);
        parent.addView(button, layout);
        return button;
    }

    private void inform(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
