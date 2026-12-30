package me.jakepark.rclonesftp;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Environment;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.function.Consumer;

final class FolderPicker {
    private final Activity activity;
    private final File root;
    private final TextView path;
    private final TextView message;
    private final ArrayAdapter<String> names;
    private final AlertDialog dialog;
    private File directory;
    private File[] folders = new File[0];

    static void show(Activity activity, String currentPath, Consumer<File> onChoice) {
        try {
            var root = ServerSettings.checkFolder(Environment.getExternalStorageDirectory().getPath());
            File initial;
            try {
                initial = ServerSettings.checkFolder(currentPath);
            } catch (IOException | SecurityException ignored) {
                initial = root;
            }
            var picker = new FolderPicker(activity, root, onChoice);
            picker.dialog.show();
            picker.open(initial);
        } catch (IOException | SecurityException error) {
            Toast.makeText(activity, R.string.folder_unreadable, Toast.LENGTH_SHORT).show();
        }
    }

    private FolderPicker(Activity activity, File root, Consumer<File> onChoice) {
        this.activity = activity;
        this.root = root;

        var content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int inset = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        content.setPadding(inset, 0, inset, 0);

        path = new TextView(activity);
        content.addView(path);
        message = new TextView(activity);
        content.addView(message);

        var list = new ListView(activity);
        int listHeight = Math.round(240 * activity.getResources().getDisplayMetrics().density);
        content.addView(list, new LinearLayout.LayoutParams(-1, listHeight));
        names = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        list.setAdapter(names);
        list.setEmptyView(message);
        list.setOnItemClickListener((parent, row, position, id) -> open(folders[position]));

        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.shared_folder)
                .setView(content)
                .setPositiveButton(R.string.use_this_folder, (window, button) -> onChoice.accept(directory))
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.parent_folder, null)
                .create();
    }

    private void open(File candidate) {
        File target;
        try {
            target = ServerSettings.checkFolder(candidate.getPath());
        } catch (IOException | SecurityException error) {
            Toast.makeText(activity, R.string.folder_unreadable, Toast.LENGTH_SHORT).show();
            return;
        }
        directory = target;
        path.setText(target.getPath());
        message.setText(null);
        names.clear();

        var choose = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        var up = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        choose.setEnabled(false);
        up.setEnabled(!target.equals(root));
        up.setOnClickListener(view -> open(target.getParentFile()));

        new Thread(() -> {
            File[] entries;
            try {
                entries = target.listFiles(File::isDirectory);
            } catch (SecurityException error) {
                entries = null;
            }
            if (entries != null) {
                Arrays.sort(entries, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            }
            File[] result = entries;
            activity.runOnUiThread(() -> {
                if (!dialog.isShowing() || directory != target) {
                    return;
                }
                if (result == null) {
                    message.setText(R.string.folder_unreadable);
                    return;
                }
                folders = result;
                message.setText(R.string.folder_has_no_subfolders);
                for (File folder : folders) {
                    names.add(folder.getName());
                }
                choose.setEnabled(true);
            });
        }, "shared-folder-list").start();
    }
}
