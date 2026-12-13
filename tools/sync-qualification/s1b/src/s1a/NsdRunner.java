package s1a;

import android.app.Instrumentation;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NsdRunner extends Instrumentation {
    static final String TYPE="_openmetronome._tcp.";
    Bundle args;
    public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    public void onStart(){
        String name=args.getString("name","s1b-isolated-candidate");
        boolean host="yes".equals(args.getString("host","no"));
        NsdManager nsd=(NsdManager)getTargetContext().getSystemService(Context.NSD_SERVICE);
        CountDownLatch observed=new CountDownLatch(1);
        AtomicBoolean success=new AtomicBoolean(), resolving=new AtomicBoolean();
        Bundle out=new Bundle();
        if(host){
            NsdServiceInfo i=new NsdServiceInfo();i.setServiceName(name);i.setServiceType(TYPE);i.setPort(43523);
            NsdManager.RegistrationListener reg=new NsdManager.RegistrationListener(){
                public void onServiceRegistered(NsdServiceInfo n){success.set(n.getServiceName().startsWith(name));observed.countDown();}
                public void onRegistrationFailed(NsdServiceInfo n,int e){observed.countDown();}
                public void onServiceUnregistered(NsdServiceInfo n){}
                public void onUnregistrationFailed(NsdServiceInfo n,int e){}
            };
            try{
                nsd.registerService(i,NsdManager.PROTOCOL_DNS_SD,reg);
                if(observed.await(5,TimeUnit.SECONDS)&&success.get()) Thread.sleep(8000);
            }catch(Exception e){ success.set(false); }
            finally{try{nsd.unregisterService(reg);}catch(Exception ignored){}}
        }else{
            NsdManager.DiscoveryListener discovery=new NsdManager.DiscoveryListener(){
                public void onDiscoveryStarted(String t){}
                public void onDiscoveryStopped(String t){}
                public void onStopDiscoveryFailed(String t,int e){observed.countDown();}
                public void onStartDiscoveryFailed(String t,int e){observed.countDown();}
                public void onServiceLost(NsdServiceInfo i){}
                public void onServiceFound(NsdServiceInfo i){
                    if(!i.getServiceName().startsWith(name)||!resolving.compareAndSet(false,true))return;
                    nsd.resolveService(i,new NsdManager.ResolveListener(){
                        public void onResolveFailed(NsdServiceInfo x,int e){observed.countDown();}
                        public void onServiceResolved(NsdServiceInfo x){
                            success.set(x.getHost()!=null && x.getPort()==43523); observed.countDown();
                        }
                    });
                }
            };
            try{nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,discovery);observed.await(10,TimeUnit.SECONDS);}
            catch(Exception e){success.set(false);}
            finally{try{nsd.stopServiceDiscovery(discovery);}catch(Exception ignored){}}
        }
        out.putString("stream", "nsd_"+(host?"registration":"discovery_and_resolve")+"="+(success.get()?"PASS":"UNAVAILABLE")+"\n");
        finish(success.get()?-1:0,out);
    }
}
