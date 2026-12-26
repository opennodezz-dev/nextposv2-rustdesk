package ca.nextpos.benchcaller;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.util.Log;

/**
 * NextPOS bench only (NXTPOSV2-358). Started from adb with an extra "mode":
 *   turn_on_shared  - opens the support app's turn-on screen sharing its identity (Android 14+)
 *   turn_on_result  - opens it with startActivityForResult
 *   status          - binds the private service and asks for status
 * "target" picks the support app's package (default ca.nextpos.support.bench).
 * Every result goes to logcat under the tag NextposBench.
 */
public class Main extends Activity {
    private static final String TAG = "NextposBench";
    private static final String ACTION = "ca.nextpos.support.action.TURN_ON";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String target = getIntent().getStringExtra("target");
        if (target == null) target = "ca.nextpos.support.bench";
        String mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "turn_on_shared";
        Intent turnOn = new Intent(ACTION).setComponent(
                new ComponentName(target, "com.carriez.flutter_hbb.TurnOnSupportActivity"));
        Log.i(TAG, "mode=" + mode + " target=" + target);
        try {
            if (mode.equals("turn_on_shared")) {
                ActivityOptions o = ActivityOptions.makeBasic().setShareIdentityEnabled(true);
                startActivity(turnOn, o.toBundle());
                finish();
            } else if (mode.equals("turn_on_result")) {
                startActivityForResult(turnOn, 1);
            } else if (mode.equals("status")) {
                call(target, 1);
            } else if (mode.equals("switch_on")) {
                call(target, 4);
            } else if (mode.equals("switch_off")) {
                call(target, 5);
            }
        } catch (Exception e) {
            Log.w(TAG, "failed: " + e);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        Log.i(TAG, "turn_on_result: resultCode=" + res);
        finish();
    }

    private static String show(Bundle d) {
        if (d == null) return "none";
        StringBuilder out = new StringBuilder("{");
        for (String k : new java.util.TreeSet<>(d.keySet())) out.append(k).append('=').append(d.get(k)).append(' ');
        return out.append('}').toString();
    }

    private void call(String target, int what) {
        final Messenger reply = new Messenger(new Handler(Looper.getMainLooper(), m -> {
            Log.i(TAG, "call " + m.what + ": result=" + m.arg1 + " data=" + show(m.getData()));
            finish();
            return true;
        }));
        Intent i = new Intent().setComponent(
                new ComponentName(target, "com.carriez.flutter_hbb.SupportControlService"));
        boolean bound = bindService(i, new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder s) {
                try {
                    Message m = Message.obtain(null, what);
                    m.replyTo = reply;
                    new Messenger(s).send(m);
                } catch (Exception e) { Log.w(TAG, "send failed: " + e); finish(); }
            }
            @Override public void onServiceDisconnected(ComponentName n) {}
        }, BIND_AUTO_CREATE);
        Log.i(TAG, "call " + what + ": bound=" + bound);
        if (!bound) finish();
    }
}
