package relay.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Device-local allowlist for the optional remote launcher. Nothing synchronizes or runs in the background. */
public final class RemoteLaunch {
    private static final String PREFERENCES = "remote_launch";
    private static final String ENABLED = "enabled";
    private static final String ALLOWED = "allowed";

    private RemoteLaunch() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context context) {
        return prefs(context).getBoolean(ENABLED, false);
    }

    static Set<String> allowed(Context context) {
        return new HashSet<>(prefs(context).getStringSet(ALLOWED, java.util.Collections.emptySet()));
    }

    /** Use only explicit, enabled launcher activities returned by PackageManager, in the requested package. */
    static Intent launcher(Context context, String id) {
        if (!RemoteLaunchPolicy.validPackage(id)) return null;
        PackageManager pm = context.getPackageManager();
        Intent launch = pm.getLeanbackLaunchIntentForPackage(id);
        if (validLauncher(pm, launch, id)) return launch;
        // getLaunchIntentForPackage can choose CATEGORY_INFO before CATEGORY_LAUNCHER.
        // Query actual launcher entries only, so the public link never opens a non-launcher activity.
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(id);
            for (ResolveInfo resolved : pm.queryIntentActivities(query, 0)) {
                ActivityInfo info = resolved.activityInfo;
                if (info == null || !id.equals(info.packageName)) continue;
                Intent candidate = new Intent(Intent.ACTION_MAIN).addCategory(category)
                        .setComponent(new ComponentName(info.packageName, info.name));
                if (validLauncher(pm, candidate, id)) return candidate;
            }
        }
        return null;
    }

    private static boolean validLauncher(PackageManager pm, Intent launch, String id) {
        ComponentName component = launch == null ? null : launch.getComponent();
        if (component == null || !id.equals(component.getPackageName())
                || !Intent.ACTION_MAIN.equals(launch.getAction())
                || !(launch.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) ||
                     launch.hasCategory(Intent.CATEGORY_LAUNCHER))) return false;
        // The returned front door must be an exported, enabled activity.
        try {
            ActivityInfo info = pm.getActivityInfo(component, 0);
            return info.exported && info.enabled && info.applicationInfo.enabled;
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    public static void showSettings(Activity activity) {
        boolean enabled = enabled(activity);
        int count = allowed(activity).size();
        new AlertDialog.Builder(activity).setTitle("Remote app launches")
                .setItems(new String[]{
                        enabled ? "Disable app launches" : "Enable app launches",
                        "Authorize apps (" + count + ")"
                }, (dialog, index) -> {
                    if (index == 1) {
                        showAllowlist(activity);
                    } else if (enabled) {
                        prefs(activity).edit().putBoolean(ENABLED, false).apply();
                        showSettings(activity);
                    } else {
                        new AlertDialog.Builder(activity).setTitle("Enable remote app launches?")
                                .setMessage("Allow local relay:// links to open only apps you select. Any app on this device can request an authorized launch. No network service, account access or data transfer is enabled.")
                                .setNegativeButton("Cancel", (d, w) -> showSettings(activity))
                                .setPositiveButton("Enable", (d, w) -> {
                                    prefs(activity).edit().putBoolean(ENABLED, true).apply();
                                    showAllowlist(activity);
                                }).show();
                    }
                }).setPositiveButton("Close", null).show();
    }

    private static void collect(PackageManager pm, String category, Map<String, String> apps) {
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
        for (ResolveInfo resolved : pm.queryIntentActivities(query, 0)) {
            ActivityInfo info = resolved.activityInfo;
            if (info == null || !info.exported || !info.enabled || !info.applicationInfo.enabled ||
                    !RemoteLaunchPolicy.validPackage(info.packageName) ||
                    RemoteLaunchPolicy.SELF.equals(info.packageName) || apps.containsKey(info.packageName)) continue;
            CharSequence label = resolved.loadLabel(pm);
            String name = label == null ? info.packageName : label.toString();
            apps.put(info.packageName, name);
        }
    }

    private static void showAllowlist(Activity activity) {
        PackageManager pm = activity.getPackageManager();
        Map<String, String> apps = new LinkedHashMap<>();
        collect(pm, Intent.CATEGORY_LEANBACK_LAUNCHER, apps);
        collect(pm, Intent.CATEGORY_LAUNCHER, apps);
        ArrayList<Map.Entry<String, String>> entries = new ArrayList<>(apps.entrySet());
        entries.removeIf(entry -> launcher(activity, entry.getKey()) == null);
        entries.sort(Comparator.comparing((Map.Entry<String, String> e) -> e.getValue(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Map.Entry::getKey));
        if (entries.isEmpty()) {
            Toast.makeText(activity, "No launchable apps found", Toast.LENGTH_SHORT).show();
            // Clear stale entries only when the user explicitly saves an empty allowlist.
        }
        Set<String> previous = allowed(activity);
        String[] labels = new String[entries.size()];
        boolean[] checked = new boolean[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            Map.Entry<String, String> app = entries.get(i);
            labels[i] = app.getValue() + "\n" + app.getKey();
            checked[i] = previous.contains(app.getKey());
        }
        new AlertDialog.Builder(activity).setTitle("Authorize apps")
                .setMultiChoiceItems(labels, checked, (dialog, index, value) -> checked[index] = value)
                .setNegativeButton("Cancel", (dialog, which) -> showSettings(activity))
                .setPositiveButton("Save", (dialog, which) -> {
                    Set<String> allow = new HashSet<>();
                    for (int i = 0; i < entries.size(); i++) {
                        if (checked[i]) allow.add(entries.get(i).getKey());
                    }
                    prefs(activity).edit().putStringSet(ALLOWED, allow).apply();
                    showSettings(activity);
                }).show();
    }
}
