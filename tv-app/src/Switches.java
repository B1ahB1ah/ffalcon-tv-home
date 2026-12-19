package dev.ffalcon.home.probe;

import android.content.*;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.io.PrintWriter;
import java.util.ArrayDeque;

final class Switches {
    private static final ArrayDeque<String> history=new ArrayDeque<>();
    private static long lastStart=-10000, burstStart=-10000;
    private static int count;
    private static long pendingHome=-1;
    static long assistEvent(Context c){
        long age=SystemClock.uptimeMillis()-pendingHome;
        return pendingHome>=0 && age>=0 && age<1000 && HomeService.connected &&
            !MainActivity.focused && remaining(c)==0 && prefs(c).getBoolean("home",true)
            ? pendingHome : -1;
    }
    static SharedPreferences prefs(Context c){
        return c.getSharedPreferences("switches",Context.MODE_PRIVATE);
    }
    static boolean enabled(Context c){
        ContentResolver r=c.getContentResolver();
        String list=Settings.Secure.getString(r,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if(list==null || Settings.Secure.getInt(r,Settings.Secure.ACCESSIBILITY_ENABLED,0)!=1) return false;
        ComponentName self=new ComponentName(c,HomeService.class);
        for(String name:list.split(":")) if(self.equals(ComponentName.unflattenFromString(name))) return true;
        return false;
    }
    static void note(String message){
        if(history.size()>=60) history.removeFirst();
        history.addLast(SystemClock.uptimeMillis()+" "+message);
        Log.i("FFHomeProbe",message);
    }
    static long remaining(Context c){
        long left=prefs(c).getLong("until",0)-SystemClock.elapsedRealtime();
        return left>30000 ? 0 : Math.max(0,left);
    }
    static boolean pause(Context c){
        boolean saved=prefs(c).edit().putLong("until",SystemClock.elapsedRealtime()+30000).commit();
        note("pause="+saved);
        return saved;
    }
    static void open(Context c,String source,long event){
        long now=SystemClock.uptimeMillis();
        if(source.equals("home") && !prefs(c).getBoolean("home",true)){note("off");return;}
        if(remaining(c)>0){note("pass remaining="+remaining(c));return;}
        if(MainActivity.focused || now-lastStart<800){note("duplicate");return;}
        if(now-burstStart>5000){burstStart=now; count=0;}
        if(++count>3){note("rate limit");pause(c);return;}
        lastStart=now;
        pendingHome=source.equals("home")?event:-1;
        if(pendingHome>=0)AssistEvents.send(event);
        note("request="+source+" event="+event);
        try{
            c.startActivity(new Intent(c,MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP
                    |Intent.FLAG_ACTIVITY_NO_ANIMATION));
        }catch(RuntimeException e){note("failed="+e.getClass().getSimpleName());pause(c);}
    }
    static void dump(Context c,PrintWriter out){
        out.println("bound="+HomeService.connected+" prefs="+prefs(c).getAll()+" remaining="+remaining(c));
        for(String line:history) out.println(line);
    }
}
