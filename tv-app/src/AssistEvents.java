package dev.ffalcon.home.probe;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One-way, device-local event stream. Only adbd's shell UID may subscribe. */
final class AssistEvents {
    private static final ExecutorService queue=Executors.newSingleThreadExecutor();
    private static volatile LocalSocket subscriber;
    private static volatile boolean started;
    static synchronized void start(){
        if(started)return;
        started=true;
        new Thread(()->{
            try(LocalServerSocket server=new LocalServerSocket("dev.ffalcon.home.probe.events")){
                while(true){
                    LocalSocket next=server.accept();
                    try{
                        if(next.getPeerCredentials().getUid()!=2000){next.close();continue;}
                        LocalSocket old=subscriber;
                        subscriber=next;
                        if(old!=null)old.close();
                        next.getOutputStream().write("ready\n".getBytes(StandardCharsets.US_ASCII));
                    }catch(IOException ignored){try{next.close();}catch(IOException e){}}
                }
            }catch(IOException ignored){started=false;}
        },"HomeEvents").start();
    }
    static void send(long event){
        LocalSocket target=subscriber;
        if(target==null)return;
        queue.execute(()->{
            try{
                target.getOutputStream().write(("request=home event="+event+"\n").getBytes(StandardCharsets.US_ASCII));
            }catch(IOException ignored){try{target.close();}catch(IOException e){}}
        });
    }
}
