package local.devicewatch.guard;
import android.content.*;
public class Keys extends BroadcastReceiver {
    public void onReceive(Context c, Intent i) {
        if ("local.devicewatch.guard.POWER_HINT".equals(i.getAction())) {
            String hint=i.getStringExtra("hint");
            if (!java.util.Arrays.asList("normal","suspended","bypass").contains(hint)) return;
            c.getSharedPreferences("guard",0).edit()
                .putString("power_hint",hint).putInt("power_boot",Guard.bootCount(c)).apply();
            return;
        }
        if ("local.devicewatch.guard.SET_MODE".equals(i.getAction())) {
            String request=i.getStringExtra("request");
            if (request==null || !request.matches("[a-f0-9]{32}") || !i.hasExtra("armed")) return;
            Guard.setMode(c,i.getBooleanExtra("armed",true),request);
            return;
        }
        String event=i.getStringExtra("event");
        if (Guard.armed(c) && java.util.Arrays.asList("power", "home", "back", "menu", "plug", "unplug", "test").contains(event))
            c.startForegroundService(new Intent(c, Guard.class).setAction(event)
                .putExtra("occurred_ms",i.getLongExtra("occurred_ms",System.currentTimeMillis()))
                .putExtra("kernel_us",i.getLongExtra("kernel_us",0)));
    }
}
