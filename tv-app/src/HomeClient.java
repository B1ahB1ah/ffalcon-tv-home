package dev.ffalcon.home.probe;

import android.os.SystemClock;
import android.system.Os;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.*;
import java.util.*;
import javax.net.ssl.*;
import org.json.*;

/** Only called on the serialized network executor. No raw error payloads cross the JS boundary. */
final class HomeClient {
    private String base() throws Exception {
        String host=new String(credential("router.ip"),StandardCharsets.US_ASCII).trim();
        if(!host.matches("[0-9]{1,3}([.][0-9]{1,3}){3}") ||
           !InetAddress.getByName(host).isSiteLocalAddress())throw new IOException();
        return "https://"+host+":8790/api/";
    }
    private final File files;
    private String stage;
    static volatile String health="idle";
    private long lastPost=-10000;
    HomeClient(File dir){files=dir;}
    private byte[] credential(String name)throws Exception{
        stage=name.endsWith(".crt")?"trust-file":"access-file";
        File f=new File(files,name);
        if((Os.stat(f.getPath()).st_mode & 0777)!=0600)throw new IOException();
        try(InputStream in=new FileInputStream(f)){return read(in,4096);}
    }
    private static byte[] read(InputStream in,int max)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buf=new byte[2048];
        int n;
        while((n=in.read(buf))!=-1){
            if(out.size()+n>max)throw new IOException();
            out.write(buf,0,n);
        }
        return out.toByteArray();
    }
    private static final class Rejected extends Exception {
        final int status;
        Rejected(int code){status=code;}
    }
    private JSONObject request(String path,JSONObject body)throws Exception{
        return new JSONObject(new String(exchange(path,body),StandardCharsets.UTF_8));
    }
    private byte[] exchange(String path,JSONObject body)throws Exception{
        if(body!=null){
            long delay=1100-(SystemClock.elapsedRealtime()-lastPost);
            if(delay>0)Thread.sleep(delay);
        }
        X509Certificate cert=(X509Certificate)CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(credential("tv-home.crt")));
        stage="validity";
        cert.checkValidity();
        KeyStore anchors=KeyStore.getInstance(KeyStore.getDefaultType());
        anchors.load(null,null);
        anchors.setCertificateEntry("bff",cert);
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(anchors);
        SSLContext ctx=SSLContext.getInstance("TLS");
        ctx.init(null,tm.getTrustManagers(),null);
        String token=new String(credential("tv-home.token"),StandardCharsets.US_ASCII);
        if(!token.matches("[0-9a-f]{64}"))throw new IOException();
        stage="connect";
        HttpsURLConnection c=(HttpsURLConnection)new URL(base()+path).openConnection(Proxy.NO_PROXY);
        try{
            c.setSSLSocketFactory(ctx.getSocketFactory());
            // Keep the platform IP/SAN verifier. Additionally match the exact peer leaf.
            HostnameVerifier platform=HttpsURLConnection.getDefaultHostnameVerifier();
            c.setHostnameVerifier((host,session)->{
                try{return platform.verify(host,session)&&cert.equals(session.getPeerCertificates()[0]);}
                catch(SSLPeerUnverifiedException e){return false;}
            });
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(4500);
            c.setReadTimeout(body==null?12500:45000);
            c.setRequestProperty("Authorization","Bearer "+token);
            c.setRequestProperty("Connection","close");
            if(body!=null){
                byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                c.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            }
            int code=c.getResponseCode();
            stage="http-"+code;
            if(code!=200)throw new Rejected(code);
            try(InputStream in=c.getInputStream()){
                return read(in,32768);
            }
        }finally{
            c.disconnect();
            if(body!=null)lastPost=SystemClock.elapsedRealtime();
        }
    }
    private JSONObject state()throws Exception{
        JSONObject response=request("state",null);
        stage="schema";
        if(!response.getBoolean("bridgeHealthy"))throw new IOException();
        JSONArray input=response.getJSONArray("devices"),devices=new JSONArray();
        HashSet<String> seen=new HashSet<>();
        for(int i=0;i<input.length();i++){
            JSONObject d=input.getJSONObject(i);
            String id=d.getString("id");
            if(!allowed(id)||!seen.add(id)||!(d.get("on") instanceof Boolean))throw new IOException();
            devices.put(new JSONObject().put("id",id).put("on",d.getBoolean("on")));
        }
        if(seen.size()!=10)throw new IOException();
        JSONObject env=new JSONObject(),raw=response.optJSONObject("environment");
        for(String key:new String[]{"air_pm25","air_co2","living_temp","living_humidity"})
            if(raw!=null&&raw.opt(key) instanceof Number)env.put(key,raw.get(key));
        JSONObject apps=new JSONObject(), source=response.optJSONObject("appliances");
        for(String id:new String[]{"ac","fan","cooker"}){
            JSONObject from=source==null?null:source.optJSONObject(id);
            if(from==null||!(from.opt("online") instanceof Boolean))continue;
            JSONObject item=new JSONObject().put("online",from.getBoolean("online"));
            for(String flag:new String[]{"on","horizontal","vertical"})
                if(from.opt(flag) instanceof Boolean)item.put(flag,from.getBoolean(flag));
            for(String key:new String[]{"mode","target","temperature","level","humidity","status"})
                if(from.opt(key) instanceof Number)item.put(key,from.get(key));
            apps.put(id,item);
        }
        return new JSONObject().put("appliances",apps).put("devices",devices).put("environment",env).put("bridgeHealthy",true)
            .put("updatedAt",response.getLong("updatedAt")).put("source","bridge_cache")
            .put("snapshotAvailable",response.optBoolean("snapshotAvailable"))
            .put("snapshotTtlSec",response.optInt("snapshotTtlSec"));
    }
    private static boolean allowed(String id){
        return id!=null && id.matches("lamp(0[1-9]|10)");
    }
    private void action(String id,boolean on)throws Exception{
        JSONObject result=request("action",new JSONObject().put("id",id).put("on",on));
        if(result.getJSONObject("failed").length()!=0||!id.equals(result.getJSONArray("accepted").getString(0)))
            throw new IOException();
    }
    String run(String kind,String id,boolean on){
        try{
            if("state".equals(kind)){
                String data=state().toString();
                health="ok";
                return data;
            }
            if("appliance".equals(kind)&&id.matches("ac_(on|off|up|down|cool|heat|air|dry)|fan_(on|off|[1-4]|(horizontal|vertical)_(on|off))|cancel")){
                JSONObject body=new JSONObject().put("command",id);
                if(!request("appliance",body).getBoolean("accepted"))throw new IOException();
            }else if("scene".equals(kind)&&Arrays.asList("movie","game","dining","night","all_on","all_off").contains(id)){
                request("scene/"+id,new JSONObject());
            }else if("restore".equals(kind)){
                request("restore",new JSONObject());
            }else if("action".equals(kind)&&allowed(id)){
                action(id,on);
            }else return "{\"error\":\"invalid\"}";
            return "{\"ok\":true}";
        }catch(Rejected e){
            health=stage;
            if(e.status==409)return "{\"error\":\"no_snapshot\"}";
            if(e.status==401)return "{\"error\":\"auth\"}";
            return "{\"error\":\"rejected\"}";
        }catch(Exception ignored){health=stage+"-"+ignored.getClass().getSimpleName();return "{\"error\":\"unavailable\"}";}
    }
}
