package s1a;

import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.cert.CertificateException;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.*;
import org.bouncycastle.crypto.CryptoException;
import org.bouncycastle.crypto.agreement.jpake.*;

public final class Runner extends Instrumentation {
    static final int BOOT=43521, PAIR=43522, SYNC=43523;
    static final SecureRandom RNG=new SecureRandom();
    Bundle args;
    SharedPreferences store;
    final StringBuilder evidence=new StringBuilder();
    long start;
    Deadline pairing;
    Socket lastTransport;
    final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1);
    final ScheduledThreadPoolExecutor expiry = new ScheduledThreadPoolExecutor(1);
    DurableFence.Store safetyStore;
    AttemptBudget budget;
    PreparedPairing prepared;
    public void onCreate(Bundle b) { super.onCreate(b); args=b; start(); }
    synchronized void note(String text) { evidence.append(text).append('\n'); }
    String option(String key,String fallback) { return args.getString(key,fallback); }
    boolean flag(String key) { return "yes".equals(option(key,"no")); }
    static void require(boolean good,String reason) { if(!good) throw new IllegalStateException(reason); }
    static byte[] random(int size) { byte[] b=new byte[size];RNG.nextBytes(b);return b; }
    static byte[] mac(byte[] key,byte[] data) throws Exception {
        Mac m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(key,"HmacSHA256"));return m.doFinal(data);
    }
    static boolean same(byte[] a,byte[] b) { return MessageDigest.isEqual(a,b); }
    final class Identity extends X509ExtendedKeyManager {
        final PrivateKey key; final X509Certificate leaf; final byte[] pin;
        Identity(String alias,boolean expired) throws Exception {
            KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
            if(!ks.containsAlias(alias)) {
                KeyPairGenerator generator=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
                long now=System.currentTimeMillis();
                long day=86400000L;
                generator.initialize(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256)
                    .setCertificateNotBefore(new Date(now-7*day)).setCertificateNotAfter(new Date(now+(expired?-1:365)*day)).build());
                generator.generateKeyPair();
            }
            key=(PrivateKey)ks.getKey(alias,null);leaf=(X509Certificate)ks.getCertificate(alias);
            require(key.getEncoded()==null,"exportable-private-key");
            pin=Probe.hash(leaf.getPublicKey().getEncoded());
        }
        String aliasFor(String type) { return "EC".equals(type) ? "identity" : null; }
        public String[] getClientAliases(String t,Principal[] p){return aliasFor(t)==null?null:new String[]{"identity"};}
        public String[] getServerAliases(String t,Principal[] p){return getClientAliases(t,p);}
        public String chooseClientAlias(String[] types,Principal[] p,Socket s){
            if(types!=null) for(String type:types) if(aliasFor(type)!=null) return "identity";
            return null;
        }
        public String chooseServerAlias(String t,Principal[] p,Socket s){note("choose_server:"+t);return aliasFor(t);}
        public String chooseEngineServerAlias(String t,Principal[] p,SSLEngine e){return aliasFor(t);}
        public String chooseEngineClientAlias(String[] t,Principal[] p,SSLEngine e){return chooseClientAlias(t,p,null);}
        public PrivateKey getPrivateKey(String a){note("get_key");return "identity".equals(a)?key:null;}
        public X509Certificate[] getCertificateChain(String a){note("get_chain");return "identity".equals(a)?new X509Certificate[]{leaf}:null;}
    }
    final class Pins implements X509TrustManager {
        final byte[] expected;
        int validations;
        Pins(byte[] p){expected=p;}
        void check(X509Certificate[] chain) throws CertificateException {
            note("trust_callback chainsize="+chain.length);
            try {
                if(expected==null||chain.length!=1||!same(expected,Probe.hash(chain[0].getPublicKey().getEncoded())))
                    throw new CertificateException("SPKI rejected");
                chain[0].checkValidity(new Date(flag("clockBad")?0:System.currentTimeMillis()));
                if(!(chain[0].getPublicKey() instanceof java.security.interfaces.ECPublicKey)||
                    !CertificateProfile.isP256((java.security.interfaces.ECPublicKey)chain[0].getPublicKey()))
                    throw new CertificateException("EC profile rejected");
                validations++;
            } catch(CertificateException e){throw e;}catch(Exception e){throw new CertificateException(e);}
        }
        public void checkClientTrusted(X509Certificate[] c,String t) throws CertificateException{check(c);}
        public void checkServerTrusted(X509Certificate[] c,String t) throws CertificateException{check(c);}
        public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
    }
    InetAddress endpoint(String key) throws Exception {
        String literal=option(key,"127.0.0.1");
        require(literal.matches("[0-9a-fA-F:.%]+") && (literal.contains(".")||literal.contains(":")),"non-literal address");
        return InetAddress.getByName(literal);
    }
    void configure(SSLSocket s,boolean host,boolean mutual) {
        s.setUseClientMode(!host);
        if(host) s.setNeedClientAuth(mutual);
        String version=option("tls",android.os.Build.VERSION.SDK_INT<29?"TLSv1.2":"TLSv1.3");
        require(version.equals("TLSv1.2")||version.equals("TLSv1.3"),"TLS policy");
        s.setEnabledProtocols(new String[]{version});
        if(version.equals("TLSv1.2")) s.setEnabledCipherSuites(new String[]{"TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256"});
        if(android.os.Build.VERSION.SDK_INT>=29 && android.net.ssl.SSLSockets.isSupportedSocket(s))
            android.net.ssl.SSLSockets.setUseSessionTickets(s,false);
    }
    Socket socket(boolean host,int port,Identity identity,byte[] pin,boolean mutual) throws Exception {
        return socket(host,port,identity,pin,mutual,null);
    }
    Socket socket(boolean host,int port,Identity identity,byte[] pin,boolean mutual,ServerSocket pairListener) throws Exception {
        return socket(host,port,identity,pin,mutual,pairListener,null);
    }

    Socket socket(boolean host,int port,Identity identity,byte[] pin,boolean mutual,ServerSocket pairListener,
                  ConnectionScope scope) throws Exception {
        if(scope!=null) scope.admit();
        SSLContext ssl=null;Pins trust=null;
        if(identity!=null) {
            trust=new Pins(pin);
            ssl=SSLContext.getInstance("TLS");
            ssl.init(new KeyManager[]{identity},new TrustManager[]{trust},RNG);
        }
        Deadline stage = new Deadline(SystemClock::elapsedRealtime,
            pairing == null ? 8000 : pairing.remainingMs(8000));
        Socket plain;
        if(host) {
            if(pairListener!=null) {
                pairListener.setSoTimeout(stage.remainingMs(8000));
                plain=pairListener.accept();
                if(scope!=null) scope.track(plain);
            } else {
                try(ServerSocket listener=new ServerSocket()){
                    if(scope!=null) scope.track(listener);
                    listener.setReuseAddress(true);
                    listener.bind(new InetSocketAddress(endpoint("bind"),port),1);
                    listener.setSoTimeout(stage.remainingMs(8000));
                    if(port==BOOT || port==SYNC) android.util.Log.i("S1bGate","listen "+port);
                    plain=listener.accept();
                    if(scope!=null) scope.track(plain);
                }
            }
        } else {
            InetSocketAddress address=new InetSocketAddress(endpoint("remote"),port);
            while(true) {
                plain=new Socket();
                if(scope!=null) scope.track(plain);
                try {plain.connect(address,stage.remainingMs(600));break;}
                catch(ConnectException e) {
                    plain.close();
                    if(scope!=null) scope.forget(plain);
                    Thread.sleep(stage.remainingMs(100));
                } catch(Exception e) {plain.close();throw e;}
            }
        }
        try {
            lastTransport=plain;
            plain.setSoTimeout(8000);
            if(identity==null) return plain;
            try(Deadline.Registration timer=stage.abortAtDeadline(deadlines,plain)) {
                SSLSocket secured=(SSLSocket)ssl.getSocketFactory().createSocket(
                    plain,plain.getInetAddress().getHostAddress(),plain.getPort(),true);
                configure(secured,host,mutual);
                if(scope!=null) android.util.Log.i("S1bGate","handshake_tcp_admitted");
                secured.startHandshake();
                if(scope!=null) scope.requireOpen();
                stage.remainingMs(8000);
                require(host&&!mutual||trust.validations>0,"full-validation-missing");
                note("tls="+secured.getSession().getProtocol()+" pin_checks="+trust.validations);
                return secured;
            }
        } catch(Exception e) {plain.close();throw e;}
    }
    static void send(Socket s,byte[] b) throws Exception {s.getOutputStream().write(b);s.getOutputStream().flush();}
    static void fields(Socket s,Object... v) throws Exception {send(s,Probe.frame(Probe.encode(v)));}
    static byte[] wire(Socket s) throws Exception {
        DataInputStream in=new DataInputStream(s.getInputStream());int n=in.readInt();
        require(n>0&&n<=4096,"frame-limit");
        byte[] b=new byte[n];in.readFully(b);return Probe.frame(b);
    }
    static ByteBuffer read(Socket s,int type,int count) throws Exception {
        ByteBuffer b=ByteBuffer.wrap(wire(s));b.getInt();
        require(Probe.size(b,128)==count&&Probe.size(b,0)==1&&Probe.size(b,0)==type,"phase/type");return b;
    }
    static void eq(int n,int expected) {require(n==expected,"numeric field");}
    static void end(ByteBuffer b) {require(!b.hasRemaining(),"unexpected tail");}
    static byte[] bytes(ByteBuffer b,int n) {return Probe.field(b,64,n);}
    static String pid(String role,byte[] c) throws Exception {return "omsync-jpake-v1:"+role+":"+Probe.hex(Probe.hash(c));}

    long bootCount() {
        return android.provider.Settings.Global.getInt(getTargetContext().getContentResolver(),
            android.provider.Settings.Global.BOOT_COUNT,-1);
    }

    void reserveAttempt() {
        require(budget.reserve(bootCount(),SystemClock.elapsedRealtime()),"attempt budget before PAKE");
    }

    void pace(Socket s,boolean host,byte[] sid,byte[] context) throws Exception {
        pairing.remainingMs(8000);
        reserveAttempt();
        note("pake_started");
        String me=pid(host?"H":"J",context),peer=pid(host?"J":"H",context);
        JPAKEParticipant p=Probe.participant(me,option("code","000042"));
        byte[] first=Probe.r1(sid,p.createRound1PayloadToSend());
        pairing.remainingMs(8000);
        send(s,first);
        p.validateRound1PayloadReceived((JPAKERound1Payload)Probe.decode(wire(s),9,sid,peer));
        pairing.remainingMs(8000);
        byte[] second=Probe.r2(sid,p.createRound2PayloadToSend());
        pairing.remainingMs(8000);
        send(s,second);
        p.validateRound2PayloadReceived((JPAKERound2Payload)Probe.decode(wire(s),10,sid,peer));
        pairing.remainingMs(8000);
        java.math.BigInteger key=p.calculateKeyingMaterial();
        byte[] third=Probe.r3(sid,p.createRound3PayloadToSend(key));
        pairing.remainingMs(8000);
        send(s,third);
        p.validateRound3PayloadReceived((JPAKERound3Payload)Probe.decode(wire(s),11,sid,peer),key);
        pairing.remainingMs(8000);
        note("pake_r3_verified");
    }

    void phase(Socket s,int type,byte[] sid,byte[] hash,int role) throws Exception {
        fields(s,1,type,sid,hash,role);
        ByteBuffer b=read(s,type,5);
        require(same(bytes(b,16),sid)&&same(bytes(b,32),hash),"binding mismatch");
        eq(Probe.size(b,0),1-role);end(b);
    }
    void pair(boolean host,Identity me,int mode) throws Exception {
        require(DurableFence.canStartProbe(safetyStore),"network recovery required or disabled");
        pairing=new Deadline(SystemClock::elapsedRealtime,120000);
        try {
            pairWithinDeadline(host,me,mode);
        } finally {
            pairing=null;
        }
    }

    void pairWithinDeadline(boolean host,Identity me,int mode) throws Exception {
        int role=host?1:0;
        byte[] sid=host?(mode==1?load("invite"):random(16)):(mode==1?load("invite"):new byte[16]);
        byte[] sentNonce=random(32),nonceJ,nonceH,pinJ,pinH;
        byte[] c;
        try(ServerSocket pairListener=host?new ServerSocket():null) {
            try(Socket boot=socket(host,BOOT,mode==1?me:null,!host&&mode==1?load("qrpin"):null,false);
                Deadline.Registration timer=pairing.abortAtDeadline(deadlines,lastTransport)) {
                if(host) {
                    ByteBuffer b=read(boot,1,6);
                    eq(Probe.size(b,0),mode);
                    require(same(bytes(b,mode==1?16:0),mode==1?sid:new byte[0]),"invitation mismatch");
                    nonceJ=bytes(b,32);pinJ=bytes(b,32);end(b);
                    nonceH=sentNonce;pinH=me.pin;
                    if(flag("alterPin")) pinH=random(32);
                    fields(boot,1,2,mode,sid,nonceH,pinH,PAIR);
                } else {
                    nonceJ=sentNonce;pinJ=me.pin;
                    fields(boot,1,1,mode,mode==1?sid:new byte[0],nonceJ,pinJ);
                    ByteBuffer b=read(boot,2,7);
                    eq(Probe.size(b,0),mode);byte[] offered=bytes(b,16);
                    if(mode==1) require(same(sid,offered),"QR sid mismatch");
                    sid=offered;nonceH=bytes(b,32);pinH=bytes(b,32);eq(Probe.size(b,0),PAIR);end(b);
                    if(mode==1) require(same(pinH,load("qrpin")),"QR pin mismatch");
                }
                c=Probe.encode("org.openmetronome/pair",1,"test",mode,sid,nonceJ,nonceH,pinJ,pinH,PAIR);
                if(mode==3) pace(boot,host,sid,c);
                else {
                    byte[] secret=load("secret");
                    require(!host||store.getLong("expires",0)>SystemClock.elapsedRealtime(),"expired invitation");
                    byte[] proof=mac(secret,Probe.encode("qr-proof",c));Arrays.fill(secret,(byte)0);
                    if(host) {
                        ByteBuffer b=read(boot,5,4);
                        require(same(bytes(b,16),sid)&&same(bytes(b,32),proof),"QR proof mismatch");end(b);
                        require(store.edit().remove("secret").remove("expires").commit(),"invite consume");
                        fields(boot,1,12,sid);
                    } else {
                        fields(boot,1,5,sid,proof);
                        ByteBuffer b=read(boot,12,3);require(same(bytes(b,16),sid),"invalid QR confirmation");end(b);
                    }
                    note("qr_token_verified");
                }
                pairing.remainingMs(8000);
                if(host && !flag("breakBeforeTls")) {
                    pairListener.setReuseAddress(true);
                    pairListener.bind(new InetSocketAddress(endpoint("bind"),PAIR));
                    pairListener.setSoTimeout(10000);
                }
                if(!host) require(boot.getInputStream().read()==-1,"unexpected bootstrap tail");
            }
            if(flag("breakBeforeTls")) return;
            byte[] peer=(host?pinJ:pinH);
            byte[] hash=Probe.hash(c);
            try(Socket tls=socket(host,PAIR,me,peer,true,pairListener);
                Deadline.Registration timer=pairing.abortAtDeadline(deadlines,lastTransport)) {
                phase(tls,6,sid,hash,role);
                if(flag("early")) {fields(tls,1,14,42);return;}
                int consent=flag("deny")?0:1;
                fields(tls,1,7,sid,hash,role,consent);
                ByteBuffer decision=read(tls,7,6);
                require(same(bytes(decision,16),sid)&&same(bytes(decision,32),hash),"decision context");
                eq(Probe.size(decision,0),1-role);
                int answer=Probe.size(decision,0);end(decision);
                require(consent==1&&answer==1,"one-sided consent");
                checkpoint("before-prepared");
                pairing.remainingMs(8000);
                boolean shortFixture=flag("reviewShortPrepared");
                require(!shortFixture || flag("lostLast") || flag("dropCommit"),"short expiry only for incomplete fixtures");
                prepared.prepare(Probe.hex(peer),Probe.hex(sid),Probe.hex(hash),role,
                    shortFixture ? 2500 : PreparedPairing.LIFETIME_MS);
                note("PREPARED");
                checkpoint("after-prepared");
                if(flag("dropCommit")) return;
                if(flag("lostLast")) {fields(tls,1,8,sid,hash,role);return;}
                fields(tls,1,8,sid,hash,role);
                checkpoint("after-send-commit");
                ByteBuffer commit=read(tls,8,5);
                require(same(bytes(commit,16),sid)&&same(bytes(commit,32),hash),"commit context");
                eq(Probe.size(commit,0),1-role);end(commit);
                checkpoint("before-active");
                pairing.remainingMs(8000);
                prepared.activate(Probe.hex(sid));
                note("ACTIVE");
                checkpoint("after-active");
            }
        }
    }

    void checkpoint(String phase) throws Exception {
        if (!phase.equals(option("checkpoint",""))) return;
        android.util.Log.i("S1bCheckpoint",phase);
        Thread.sleep(24000);
        throw new IllegalStateException("test did not kill process at checkpoint");
    }

    final class LiveGate {
        final SessionFence gate=new SessionFence(task -> new Thread(task,"s1b-transport-close").start());
        final DurableFence recovery=new DurableFence(safetyStore);
        final java.util.concurrent.CountDownLatch settled=new java.util.concurrent.CountDownLatch(1);

        void close(String reason) {
            if(!gate.close()) return;
            android.util.Log.i("S1bGate","gate_closed "+reason);
            new Thread(() -> {
                try {
                    if ("peer-revoked".equals(reason)) {
                        if(flag("failRevoke") || !store.edit().putString("state","REVOKED").commit()
                            || !recovery.finish(DurableFence.State.REVOKED))
                            android.util.Log.e("S1bGate","revocation not durable; recovery required");
                    } else if ("sync-off".equals(reason) && !recovery.finish(DurableFence.State.DISABLED)) {
                        android.util.Log.e("S1bGate","disable not durable; recovery required");
                    }
                    // Ordinary closure deliberately leaves the boot fence armed in this probe.
                } finally {
                    settled.countDown();
                }
            },"s1b-durable-shutdown").start();
        }

        void persistAndAck(Socket transport,int index) throws Exception {
            requireActive();
            require(gate.beginWrite(),"data gate closed");
            try {
                require(store.edit().putInt("accepted",index).commit(),"fixture record commit");
                require(gate.beginAck(),"ACK fence closed");
                android.util.Log.i("S1bGate","ack_admitted "+index);
                fields(transport,1,15,index);
                android.util.Log.i("S1bGate","ack "+index);
            } finally {
                gate.finishRecord();
            }
        }
    }

    void requireActive() {
        require("ACTIVE".equals(store.getString("state","")),"data gate local inactive");
    }

    void live(boolean host,Identity id) throws Exception {
        requireActive();
        LiveGate gate=new LiveGate();
        ConnectionScope sockets=new ConnectionScope();
        gate.gate.attach(sockets::close);
        Thread controls=null;
        java.util.concurrent.ScheduledFuture<?> permissions=null;
        try {
            if(host) {
                require(gate.recovery.armExplicitly(),"durable listener fence unavailable");
                require(store.edit().putInt("accepted",0).commit(),"fixture initial count");
            }
            String watched=option("watchPermission","");
            if(!watched.isEmpty()) {
                require("android.permission.NEARBY_WIFI_DEVICES".equals(watched) ||
                    "android.permission.ACCESS_LOCAL_NETWORK".equals(watched),"unrecognized LAN permission");
                require(getTargetContext().checkSelfPermission(watched)==android.content.pm.PackageManager.PERMISSION_GRANTED,
                    "LAN permission unavailable");
                permissions=deadlines.scheduleWithFixedDelay(() -> {
                    if(getTargetContext().checkSelfPermission(watched)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                        gate.close("lan-permission-lost");
                },0,125,java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            GateWindow.closeGate=gate::close;
            GateWindow.resumed=new java.util.concurrent.CountDownLatch(1);
            getTargetContext().startActivity(new android.content.Intent(getTargetContext(),GateWindow.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            require(GateWindow.resumed.await(5,java.util.concurrent.TimeUnit.SECONDS),"activity not foreground");
            if(host) controls=new Thread(() -> {
                File trigger=new File(getTargetContext().getFilesDir(),"close-gate");
                while(!Thread.currentThread().isInterrupted()) {
                    try {
                        if(trigger.isFile()) {
                            BufferedReader reader=new BufferedReader(new FileReader(trigger));
                            String reason;
                            try {reason=reader.readLine();} finally {reader.close();}
                            if("peer-revoked".equals(reason)||"sync-off".equals(reason)) gate.close(reason);
                            return;
                        }
                        Thread.sleep(40);
                    } catch(Exception failure) {return;}
                }
            },"s1b-fixture-control");
            if(controls!=null) controls.start();
            try(Socket transport=socket(host,SYNC,id,load("pin"),true,null,sockets)) {
                sockets.requireOpen();
                requireActive();
                phase(transport,13,load("sid"),load("hash"),store.getInt("role",-1));
            android.util.Log.i("S1bGate","data_ready");
            if(host) {
                int index=0;
                while(true) {
                    ByteBuffer b=read(transport,14,3);
                    eq(Probe.size(b,0),++index);end(b);
                    gate.persistAndAck(transport,index);
                }
            } else {
                for(int index=1;index<=125;index++) {
                    fields(transport,1,14,index);
                    ByteBuffer b=read(transport,15,3);
                    eq(Probe.size(b,0),index);end(b);
                    android.util.Log.i("S1bGate","received_ack "+index);
                    Thread.sleep(120);
                }
                throw new IllegalStateException("test did not close active channel");
            }
            }
        } finally {
            if(controls!=null) controls.interrupt();
            if(permissions!=null) permissions.cancel(false);
            gate.close("transport-ended");
            if(host) gate.settled.await(5,java.util.concurrent.TimeUnit.SECONDS);
            sockets.close();
            GateWindow.closeGate=null;
            GateWindow.resumed=null;
        }
    }

    void reconnect(boolean host,Identity id) throws Exception {
        require(DurableFence.canStartProbe(safetyStore),"network recovery required or disabled");
        requireActive();
        try(Socket s=socket(host,SYNC,id,load("pin"),true)) {
            require(DurableFence.canStartProbe(safetyStore),"network recovery required or disabled");
            requireActive();
            phase(s,13,load("sid"),load("hash"),store.getInt("role",-1));
            if(host) {
                ByteBuffer b=read(s,14,3);eq(Probe.size(b,0),42);end(b);
                if(flag("reviewCount")) require(store.edit().putInt("accepted",
                    store.getInt("accepted",0)+1).commit(),"fixture record commit");
                fields(s,1,15,42);
            } else { fields(s,1,14,42);ByteBuffer b=read(s,15,3);eq(Probe.size(b,0),42);end(b); }
            note("synthetic_record=42");
        }
    }
    byte[] load(String key) throws IOException {
        String v=store.getString(key,null);
        if(v==null) {
            try(BufferedReader r=new BufferedReader(new FileReader(new File(getTargetContext().getFilesDir(),key)))){v=r.readLine();}
        }
        return Probe.unhex(v);
    }

    public void onStart() {
        Bundle result=new Bundle();
        start=SystemClock.elapsedRealtime();
        long pssStart=android.os.Debug.getPss();
        int status=-1;
        try (ProbeOwner owner=ProbeOwner.acquire(getTargetContext())) {
            try {
                store=getTargetContext().getSharedPreferences("probe",0);
                prepared=new PreparedPairing(store,this::bootCount,SystemClock::elapsedRealtime,expiry);
                if(prepared.recover()) note("expired_prepared_removed");
                budget=new AttemptBudget(new AttemptBudget.Store() {
                    public AttemptBudget.State read() {
                        return new AttemptBudget.State(store.getLong("budgetBoot",-1),store.getLong("budgetFrom",0),
                            store.getInt("budgetUsed",0),store.getInt("windowAttempts",0));
                    }
                    public boolean commit(AttemptBudget.State state) {
                        return store.edit().putLong("budgetBoot",state.boot).putLong("budgetFrom",state.start)
                            .putInt("budgetUsed",state.global).putInt("windowAttempts",state.invite).commit();
                    }
                });
                SharedPreferences safety=getTargetContext().getSharedPreferences("transport-safety",0);
                safetyStore=new DurableFence.Store() {
                    public DurableFence.State read() {
                        try {return DurableFence.State.valueOf(safety.getString("state","STOPPED"));}
                        catch(RuntimeException failure) {return DurableFence.State.UNREADABLE;}
                    }
                    public boolean commit(DurableFence.State state) {
                        if (state==DurableFence.State.DISABLED && flag("failDisable")) return false;
                        return safety.edit().putString("state",state.name()).commit();
                    }
                };
                String cmd=option("action","status");
                if("status".equals(cmd)) {
                    note("state="+store.getString("state","none"));
                    note("accepted="+store.getInt("accepted",0));
                    note("safety="+safetyStore.read());
                }
                else if("reset".equals(cmd)) require(store.edit().clear().commit() && safety.edit().clear().commit(),"reset");
                else if("seedBudget".equals(cmd)) require(store.edit().putLong("budgetFrom",SystemClock.elapsedRealtime())
                    .putInt("budgetUsed",10).commit(),"budget fixture");
                else if("reviewOwner".equals(cmd)) {
                    boolean rejected=false;
                    try(ProbeOwner duplicate=ProbeOwner.acquire(getTargetContext())) { }
                    catch(IOException expected) { rejected=true; }
                    require(rejected,"second owner accepted");
                    note("second_owner_rejected");
                }
                else if("reviewExpiry".equals(cmd)) {
                    prepared.prepare("fixture","fixture","fixture",0,300);
                    long until=SystemClock.elapsedRealtime()+2500;
                    while(store.contains("state") && SystemClock.elapsedRealtime()<until) Thread.sleep(25);
                    require(!store.contains("state") && !store.contains("pin") && !store.contains("sid")
                        && !store.contains("hash") && !store.contains("role"),"timer did not expire PREPARED");
                    note("prepared_timer_removed");
                }
                else if("reviewDeadlines".equals(cmd)) new TransportReview(this).deadlines();
                else if("reviewCorruption".equals(cmd)) new TransportReview(this).corruptedRecord();
                else if("reviewCachedTls".equals(cmd)) new TransportReview(this).cachedTls();
                else if("reviewBudget".equals(cmd)) new TransportReview(this).concurrentBudget();
                else if("revoke".equals(cmd)) require(store.edit().putString("state","REVOKED").commit(),"revoke");
                else {
                    Identity id=new Identity(option("alias","s1b-tls-key"), flag("expiredLeaf"));
                    // Only the cross-instrumentation fixture stages an invitation on disk.
                    // The proposed on-device lifetime contract is exercised by RamInvitation.
                    if("prepareQR".equals(cmd)) {
                        byte[] sid=random(16),secret=random(32);
                        ByteArrayOutputStream invitation=new ByteArrayOutputStream();
                        Probe.head(invitation,128,4);
                        for(byte[] field:new byte[][]{sid,secret,id.pin}) {
                            Probe.head(invitation,64,field.length);
                            invitation.write(field);
                        }
                        Probe.head(invitation,128,1);
                        invitation.write(Probe.encode(endpoint("bind").getAddress(),BOOT));
                        String qr="omsync:1:"+Base64.getUrlEncoder().withoutPadding().encodeToString(invitation.toByteArray());
                        require(store.edit().putString("invite",Probe.hex(sid)).putString("secret",Probe.hex(secret))
                            .putLong("expires",SystemClock.elapsedRealtime()+(flag("expire")?-1:120000)).commit(),"invitation");
                        try(FileWriter out=new FileWriter(new File(getTargetContext().getFilesDir(),"qr"))){out.write(qr);}
                        Arrays.fill(secret,(byte)0);
                        note("qr_prepared");
                    } else if("loadQR".equals(cmd)) {
                        String qr;try(BufferedReader in=new BufferedReader(new FileReader(new File(getTargetContext().getFilesDir(),"qr")))){qr=in.readLine();}
                        require(qr.startsWith("omsync:1:"),"QR format");ByteBuffer b=ByteBuffer.wrap(Base64.getUrlDecoder().decode(qr.substring(9)));
                        eq(Probe.size(b,128),4);byte[] sid=bytes(b,16),secret=bytes(b,32),pin=bytes(b,32);
                        eq(Probe.size(b,128),1);eq(Probe.size(b,128),2);
                        require(same(bytes(b,endpoint("remote").getAddress().length),endpoint("remote").getAddress()),"QR endpoint mismatch");
                        eq(Probe.size(b,0),BOOT);end(b);
                        require(store.edit().putString("invite",Probe.hex(sid)).putString("secret",Probe.hex(secret)).putString("qrpin",Probe.hex(pin)).commit(),"QR store");
                        Arrays.fill(secret,(byte)0);require(new File(getTargetContext().getFilesDir(),"qr").delete(),"remove QR input");
                        note("qr_loaded");
                    } else if("reviewLanFixture".equals(cmd)) {
                        new TransportReview(this).lanFixture();
                    } else if("reviewHoldFixture".equals(cmd)) {
                        new TransportReview(this).holdFixture();
                    } else if("reviewUnknownCandidate".equals(cmd)) {
                        require(flag("host"),"test candidate host only");
                        try(Socket rejected=socket(true,SYNC,id,null,false)) {
                            require(rejected.getInputStream().read()==-1,"untrusted candidate received an application byte");
                            note("candidate_closed_without_record");
                        }
                    } else if("pair".equals(cmd)) pair(flag("host"),id,Integer.parseInt(option("mode","3")));
                    else if("sync".equals(cmd)) reconnect(flag("host"),id);
                    else if("sameProcess".equals(cmd)) {
                        reconnect(flag("host"),id);
                        reconnect(flag("host"),id);
                    } else if("live".equals(cmd)) live(flag("host"),id);
                    else throw new IllegalArgumentException("unknown action");
                }
                note("result=PASS");
            } finally {
                deadlines.shutdownNow();
                expiry.shutdownNow();
                require(deadlines.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS) &&
                    expiry.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS),"probe timer did not stop");
            }
        } catch(Exception e) {
            status=0;
            note("result=REJECTED class="+e.getClass().getSimpleName()+" reason="+safe(e));
        }
        evidence.append("duration_ms=").append(SystemClock.elapsedRealtime()-start).append('\n');
        note("pss_start_kib="+pssStart+" pss_end_kib="+android.os.Debug.getPss());
        result.putString("stream",evidence.toString());
        finish(status,result);
    }
    static String safe(Exception e) {
        if(e instanceof SSLHandshakeException) return e.getMessage()+" cause="+(e.getCause()==null?"none":e.getCause())+" stack="+Arrays.toString(e.getStackTrace());
        if(e instanceof IOException||e instanceof CryptoException||e instanceof GeneralSecurityException) return "transport-or-cryptographic-rejection";
        return e.getMessage();
    }
}
