package s1a;
import android.app.Instrumentation;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class Runner extends Instrumentation {
    public void onCreate(Bundle args) { super.onCreate(args); start(); }
    public void onStart() {
        Bundle result=new Bundle();
        try {
            String report=Probe.run("Android API "+Build.VERSION.SDK_INT);
            Runtime runtime=Runtime.getRuntime();
            long baseline=Debug.getPss();
            long baseHeap=runtime.totalMemory()-runtime.freeMemory();
            AtomicBoolean done=new AtomicBoolean();
            AtomicLong peak=new AtomicLong(baseline), heap=new AtomicLong(baseHeap);
            Thread sampler=new Thread(()->{
                while(!done.get()) {
                    peak.accumulateAndGet(Debug.getPss(),Math::max);
                    heap.accumulateAndGet(runtime.totalMemory()-runtime.freeMemory(),Math::max);
                    try { Thread.sleep(25); } catch(InterruptedException e) { return; }
                }
            });
            sampler.start();
            try {
                for(int i=0;i<20;i++) {
                    Probe.exchange("000042","000042",Probe.context(i),Probe.context(i),"");
                    Probe.reject("wrong code",()->Probe.exchange("000042","000043",Probe.context(0),Probe.context(0),""));
                }
            } finally { done.set(true); sampler.join(); }
            result.putString("stream",report+"baseline_pss_kib="+baseline+" sampled_peak_pss_kib="+peak.get()+
                " baseline_java_used_bytes="+baseHeap+" sampled_peak_java_used_bytes="+heap.get()+"\n");
            finish(-1,result);
        } catch(Throwable t) {
            result.putString("stream",android.util.Log.getStackTraceString(t));
            finish(0,result);
        }
    }
}
