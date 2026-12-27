package relay.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

/** A short-lived local Android intent receiver: never initializes or accesses the Telegram session. */
public final class RemoteLinkActivity extends Activity {
    private static final String TAG = "RelayRemote";
    private boolean handled;
    private boolean resumed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null && state.getBoolean("handled")) {
            handled = true;
            finish();
        }
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        resumed = true;
        if (handled) return;
        handled = true;
        // This is a foreground activity, not a background service or an invisible receiver.
        // Post after resume and finish immediately once Android receives the launcher intent.
        getWindow().getDecorView().post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (!resumed) { finish(); return; }
            try {
                Intent request = getIntent();
                String target = request != null && Intent.ACTION_VIEW.equals(request.getAction())
                        ? RemoteLaunchPolicy.target(request.getDataString()) : null;
                if (!RemoteLaunchPolicy.validPackage(target)) {
                    reject("INVALID_LINK", "Invalid remote app link");
                    return;
                }
                if (!RemoteLaunchPolicy.permitted(target, RemoteLaunch.enabled(this), RemoteLaunch.allowed(this))) {
                    reject("NOT_AUTHORIZED", "Remote app not authorized in Relay");
                    return;
                }
                Intent launch = RemoteLaunch.launcher(this, target);
                if (launch == null) {
                    reject("NOT_INSTALLED", "App not available");
                    return;
                }
                // PackageManager generated this ordinary launch intent. Never forward the incoming
                // action, URI, flags, clip data, extras, caller components or nested intents.
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(launch);
                Log.i(TAG, "LAUNCH_REQUEST");
            } catch (ActivityNotFoundException | SecurityException e) {
                reject("LAUNCH_FAILED", "App could not be opened");
            } finally {
                finish();
            }
        });
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("handled", handled);
    }

    private void reject(String status, String message) {
        Log.i(TAG, status);
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
