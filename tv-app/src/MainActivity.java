package dev.ffalcon.home.probe;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.Drawable;

import android.os.*;
import android.util.Base64;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String ROOT="https://assets.ffalcon.invalid/";
    private static final String[] APPS={"com.xiaodianshi.tv.yst","com.netease.cloudmusic.tv","com.tcl.settings"};
    static boolean focused;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService network=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService photos=Executors.newSingleThreadScheduledExecutor();
    private WallpaperStore walls;
    private HomeClient client;
    private WebView web;
    private boolean ready;
    private FrameLayout root;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        root=new FrameLayout(this);
        root.setBackgroundColor(0xff0c1a30);
        setContentView(root);
        client=new HomeClient(getFilesDir());
        walls=new WallpaperStore(getFilesDir());
        load();
        photos.execute(()->publish(walls.restore()));
        if(new File(getFilesDir(),"online-walls").isFile())
            photos.scheduleWithFixedDelay(()->publish(walls.sync()),0,30,TimeUnit.MINUTES);
    }
    private void publish(String list){
        main.post(()->{if(ready&&web!=null)web.evaluateJavascript("window.wallpapers("+list+")",null);});
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        setIntent(intent);
        showRequestedPanel();
    }
    private void showRequestedPanel(){
        if(ready && focused && getIntent().hasExtra("show_panel")){
            boolean show=getIntent().getBooleanExtra("show_panel",false);
            getIntent().removeExtra("show_panel");
            web.evaluateJavascript(show?"window.setPanel(true)":"window.setPanel(false)",null);
        }
    }
    @Override public void onWindowFocusChanged(boolean has){
        super.onWindowFocusChanged(has);
        focused=has;
        if(has){
            Switches.note("desktopFocused="+SystemClock.uptimeMillis());
            showRequestedPanel();
        }
        if(has)getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
    @Override protected void onPause(){
        focused=false;
        if(web!=null)web.onPause();
        super.onPause();
    }
    @Override protected void onResume(){
        super.onResume();
        if(web!=null)web.onResume();
        // A singleTop intent pauses/resumes the activity even when the window
        // never loses focus, so there may be no new onWindowFocusChanged.
        focused=hasWindowFocus();
        if(focused)showRequestedPanel();
    }
    @Override protected void onDestroy(){
        release();
        main.removeCallbacksAndMessages(null);
        photos.shutdownNow();
        network.shutdownNow();
        super.onDestroy();
    }
    private void release(){
        WebView old=web;
        ready=false;
        web=null;
        root.removeAllViews();
        if(old!=null)old.destroy();
    }
    private void load(){
        release();
        try{
            final WebView w=new WebView(this);
            web=w;
            w.setBackgroundColor(0xff0c1a30);
            w.setLongClickable(false);
            WebSettings s=w.getSettings();
            s.setAllowFileAccess(false);
            s.setAllowContentAccess(false);
            s.setAllowFileAccessFromFileURLs(false);
            s.setAllowUniversalAccessFromFileURLs(false);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            s.setCacheMode(WebSettings.LOAD_NO_CACHE);
            s.setJavaScriptEnabled(true);
            w.setWebViewClient(new WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
                @Override public boolean shouldOverrideUrlLoading(WebView v,String url){return true;}
                @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest r){
                    String url=r.getUrl().toString();
                    if(url.startsWith(ROOT)&&"GET".equals(r.getMethod())){
                        String file=url.substring(ROOT.length());
                        String mime=null;
                        if(file.equals("index.html")&&r.isForMainFrame())mime="text/html";
                        if(file.equals("app.js"))mime="application/javascript";
                        if(file.equals("style.css"))mime="text/css";
                        if(file.matches("wallpapers/[1-6][.]jpg"))mime="image/jpeg";
                        if(file.matches("cache/[a-f0-9]{64}[.]jpg"))try{
                            return new WebResourceResponse("image/jpeg",null,walls.open(file.substring(6,70)));
                        }catch(Exception ignored){}
                        if(mime!=null)try{
                            return new WebResourceResponse(mime,mime.startsWith("image")?null:"UTF-8",getAssets().open(file));
                        }catch(IOException ignored){}
                    }
                    return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",null,new ByteArrayInputStream(new byte[0]));
                }
                @Override public void onReceivedError(WebView v,WebResourceRequest req,WebResourceError error){
                    if(req.isForMainFrame())fail(v);
                }
                @Override public void onPageFinished(WebView v,String url){
                    if(v!=web)return;
                    v.evaluateJavascript("!!(window.ready && document.querySelector('.focus') && document.getElementById('screen').offsetWidth===1920 && document.querySelectorAll('#home .tile').length===4)",ok->{
                        if(web!=v)return;
                        if("true".equals(ok)){ready=true;showRequestedPanel();w.evaluateJavascript("window.wallpapers("+walls.getList()+")",null);}else fail(v);
                    });
                }
                @Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail detail){
                    if(view==web)fallback();
                    return true;
                }
            });
            w.addJavascriptInterface(new Bridge(w),"TV");
            root.addView(w);
            w.loadUrl(ROOT+"index.html");
            main.postDelayed(()->{if(web==w&&!ready)fallback();},12000);
        }catch(RuntimeException|LinkageError e){fallback();}
    }
    private void fail(WebView view){main.post(()->{if(web==view)fallback();});}
    private void fallback(){
        release();
        LinearLayout list=new LinearLayout(this);
        list.setGravity(Gravity.CENTER);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        TextView label=new TextView(this);
        label.setText("桌面加载失败，请重试或选择其他入口");
        label.setTextSize(22);
        list.addView(label);
        String[] titles={"系统设置","临时回原厂桌面（30 秒）","HDMI 信源","重试加载"};
        Runnable[] actions={this::settings,this::stock,this::hdmi,this::load};
        for(int i=0;i<titles.length;i++){
            Button b=new Button(this);
            b.setText(titles[i]);b.setTextSize(20);
            Runnable run=actions[i];
            b.setOnClickListener(v->run.run());
            list.addView(b,new LinearLayout.LayoutParams(getResources().getDisplayMetrics().widthPixels/2,-2));
            if(i==0)b.requestFocus();
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(web==null)return super.dispatchKeyEvent(event);
        String key;
        switch(event.getKeyCode()){
            case KeyEvent.KEYCODE_DPAD_UP:key="up";break;
            case KeyEvent.KEYCODE_DPAD_DOWN:key="down";break;
            case KeyEvent.KEYCODE_DPAD_LEFT:key="left";break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:key="right";break;
            case KeyEvent.KEYCODE_ENTER:case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:key="ok";break;
            case KeyEvent.KEYCODE_MENU:key="menu";break;
            case KeyEvent.KEYCODE_BACK:key="back";break;
            default:return super.dispatchKeyEvent(event);
        }
        boolean repeatable=!key.equals("ok")&&!key.equals("menu")&&!key.equals("back");
        if(ready&&event.getAction()==KeyEvent.ACTION_DOWN&&(repeatable||event.getRepeatCount()==0))
            web.evaluateJavascript("window.key('"+key+"')",null);
        return true;
    }
    private void launch(Intent i){
        try{
            if(i!=null){startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));return;}
        }catch(RuntimeException ignored){}
        Toast.makeText(this,"暂时无法打开此入口",Toast.LENGTH_SHORT).show();
    }
    private void settings(){launch(new Intent(Intent.ACTION_MAIN).setClassName("com.tcl.settings","com.tcl.settings.ui.MainActivity"));}
    private void stock(){
        if(Switches.pause(this))launch(new Intent(Intent.ACTION_MAIN).setClassName("com.tcl.cyberui","com.tcl.cyberui.MainActivity"));
    }
    private void hdmi(){launch(new Intent(Intent.ACTION_MAIN).setPackage("com.tcl.tv").addCategory(Intent.CATEGORY_DEFAULT));}
    // This firmware has no TvInputManager passthrough IDs. LiveTV reads
    // EnTCLInputSource.values()[targetSourceId] on create and onNewIntent.
    private void ps5(){
        Intent input=new Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_DEFAULT)
            .setClassName("com.tcl.tv","com.tcl.tv.TVActivity").putExtra("targetSourceId",8);
        if(!"TVOS-04.16.031.01.12".equals(Build.VERSION.INCREMENTAL) ||
            input.resolveActivityInfo(getPackageManager(),PackageManager.MATCH_DEFAULT_ONLY)==null){
            Toast.makeText(this,"无法确认 HDMI 1，请从桌面设置选择信源",Toast.LENGTH_SHORT).show();
            return;
        }
        launch(input);
    }
    private final class Bridge {
        private final WebView owner;
        Bridge(WebView w){owner=w;}
        private void ui(Runnable task){main.post(()->{if(web==owner)task.run();});}
        @JavascriptInterface public void launchApp(String app){
            if(!Arrays.asList(APPS).contains(app))return;
            ui(()->{
                PackageManager pm=getPackageManager();
                Intent i=pm.getLeanbackLaunchIntentForPackage(app);
                launch(i==null?pm.getLaunchIntentForPackage(app):i);
            });
        }
        @JavascriptInterface public void openSettings(){ui(MainActivity.this::settings);}
        @JavascriptInterface public void openPs5(){ui(()->{if(ready && focused)ps5();});}
        @JavascriptInterface public void openHdmiSources(){ui(MainActivity.this::hdmi);}
        @JavascriptInterface public void goStockHomeTemp(){ui(MainActivity.this::stock);}
        @JavascriptInterface public String getPrefs(){
            JSONObject p=new JSONObject();
            try{for(String k:new String[]{"home","boot","lowPerfMode","rotate"})p.put(k,Switches.prefs(MainActivity.this).getBoolean(k,true));}
            catch(Exception ignored){}
            return p.toString();
        }
        @JavascriptInterface public void setPref(String key,boolean value){
            if("home".equals(key)||"boot".equals(key)||"lowPerfMode".equals(key)||"rotate".equals(key))
                Switches.prefs(MainActivity.this).edit().putBoolean(key,value).apply();
        }
        private void submit(String kind,String id,boolean on){
            ui(()->{
                if(!ready||!focused){
                    reply(kind,"{\"error\":\"inactive\"}");return;
                }
                network.execute(()->{
                    String result=client.run(kind,id,on);
                    ui(()->reply(kind,result));
                });
            });
        }
        private void reply(String kind,String json){
            owner.evaluateJavascript("window.homeReply('"+kind+"',JSON.parse("+JSONObject.quote(json)+"))",null);
        }
        @JavascriptInterface public void control(String cmd){submit("appliance",cmd,false);}
        @JavascriptInterface public void getHomeState(){submit("state","",false);}
        @JavascriptInterface public void sendHomeAction(String id,boolean on){submit("action",id,on);}
        @JavascriptInterface public void sendHomeScene(String id){submit("scene",id,false);}
        @JavascriptInterface public void sendHomeRestore(){submit("restore","",false);}
    }
}
