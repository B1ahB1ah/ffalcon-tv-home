package dev.ffalcon.home.probe;

import android.accessibilityservice.AccessibilityService;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import java.io.FileDescriptor;
import java.io.PrintWriter;

public final class HomeService extends AccessibilityService {
    static boolean connected;
    @Override protected void onServiceConnected(){
        connected=true;
        AssistEvents.start();
        Switches.note("bound");
    }
    @Override public void onDestroy(){
        connected=false;
        super.onDestroy();
    }
    @Override public void onInterrupt(){}
    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        if(event.getEventType()!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
           !"com.tcl.cyberui".contentEquals(String.valueOf(event.getPackageName()))) return;
        long time=event.getEventTime();
        String cls=String.valueOf(event.getClassName());
        Switches.note("window="+cls+" event="+time);
        if(!"com.tcl.cyberui.MainActivity".equals(cls)) return;
        if(SystemClock.uptimeMillis()-time>1500) { Switches.note("stale"); return; }
        Switches.open(this,"home",time);
    }
    @Override protected void dump(FileDescriptor fd,PrintWriter out,String[] args){
        if(args!=null && args.length==1 && "assist".equals(args[0])){
            out.println("assist="+Switches.assistEvent(this));
            return;
        }
        out.println("wallpapers="+WallpaperStore.health);
        out.println("readStatus="+HomeClient.health);
        Switches.dump(this,out);
    }
}
