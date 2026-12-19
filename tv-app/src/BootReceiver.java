package dev.ffalcon.home.probe;

import android.content.*;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent){
        if(!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        boolean start=Switches.prefs(c).getBoolean("boot",true) && Switches.enabled(c);
        Log.i("FFHomeProbe","BOOT_COMPLETED start="+start);
        Switches.prefs(c).edit().putLong("bootAt",System.currentTimeMillis())
            .putBoolean("bootRequested",start).commit();
        if(start) Switches.open(c,"boot",android.os.SystemClock.uptimeMillis());
    }
}
