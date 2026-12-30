package com.example.firetools;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.*;
import java.lang.reflect.Method;
import java.util.*;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    // Disabling these can leave the tablet unusable.
    private static final String[] PROTECTED = {
        "android", "com.android.systemui", "com.android.settings", "com.android.shell",
        "com.android.providers.", "com.android.packageinstaller", "com.android.permissioncontroller",
        "com.amazon.firelauncher", "com.amazon.redstone", "moe.shizuku.privileged.api"
    };

    private final List<ApplicationInfo> apps = new ArrayList<>();
    private ArrayAdapter<String> adapter;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        Button restore = new Button(this);
        restore.setText("Restore all");
        restore.setOnClickListener(v -> restoreAll());
        ListView list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> confirm(apps.get(i)));
        root.addView(restore);
        root.addView(list);
        setContentView(root);
        ready();
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        PackageManager pm = getPackageManager();
        apps.clear();
        apps.addAll(pm.getInstalledApplications(0));
        // Amazon apps first, then by name.
        apps.sort(Comparator.comparing((ApplicationInfo a) -> !a.packageName.startsWith("com.amazon."))
                .thenComparing(a -> a.loadLabel(pm).toString().toLowerCase()));
        adapter.clear();
        for (ApplicationInfo a : apps) {
            String tag = isProtected(a.packageName) ? " (protected)" : a.enabled ? "" : " (disabled)";
            adapter.add(a.loadLabel(pm) + tag + "\n" + a.packageName);
        }
    }

    private boolean isProtected(String pkg) {
        for (String p : PROTECTED) {
            if (pkg.equals(p) || (p.endsWith(".") && pkg.startsWith(p))) return true;
        }
        // Also protect this app, the current keyboard and the current home screen.
        String keyboard = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        ResolveInfo home = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return pkg.equals(getPackageName())
                || (keyboard != null && keyboard.startsWith(pkg + "/"))
                || (home != null && pkg.equals(home.activityInfo.packageName));
    }

    private boolean ready() {
        if (!Shizuku.pingBinder()) {
            toast("Start Shizuku, then try again");
            return false;
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1);
            return false;
        }
        return true;
    }

    private void confirm(ApplicationInfo a) {
        if (isProtected(a.packageName)) {
            toast("This app is protected");
            return;
        }
        String action = a.enabled ? "Disable" : "Enable";
        new AlertDialog.Builder(this)
                .setTitle(action + " " + a.loadLabel(getPackageManager()) + "?")
                .setMessage(a.packageName)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(action, (d, w) -> {
                    if (ready()) new Thread(() -> {
                        boolean ok = setEnabled(a.packageName, !a.enabled);
                        finishWork(ok ? "Done" : "Fire OS refused this change");
                    }).start();
                }).show();
    }

    private void restoreAll() {
        if (!ready()) return;
        Set<String> saved = new HashSet<>(prefs().getStringSet("disabled", new HashSet<>()));
        new Thread(() -> {
            int failed = 0;
            for (String pkg : saved) if (!setEnabled(pkg, true)) failed++;
            finishWork("Restored " + (saved.size() - failed) + ", failed " + failed);
        }).start();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("state", MODE_PRIVATE);
    }

    private synchronized boolean setEnabled(String pkg, boolean enable) {
        Set<String> saved = new HashSet<>(prefs().getStringSet("disabled", new HashSet<>()));
        // Record before disabling so an interrupted change can still be undone.
        if (!enable) {
            saved.add(pkg);
            prefs().edit().putStringSet("disabled", saved).commit();
        }
        try {
            // newProcess is private in Shizuku API 13, so call it by reflection.
            Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            String[] cmd = enable
                    ? new String[]{"pm", "enable", pkg}
                    : new String[]{"pm", "disable-user", "--user", "0", pkg};
            Process p = (Process) m.invoke(null, cmd, null, null);
            boolean ok = p.waitFor() == 0;
            if (ok == enable) {
                saved.remove(pkg);
                prefs().edit().putStringSet("disabled", saved).commit();
            }
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    private void finishWork(String message) {
        runOnUiThread(() -> {
            toast(message);
            load();
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
