package local.devicewatch.guard;

import android.app.*;
import android.content.*;
import android.hardware.*;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

public class Guard extends Service {
    final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    final Map<String,Long> last=new HashMap<>();
    SensorManager sensors;
    Sensor motion;
    Sensor accelerometer;
    // Track the resting gravity vector so a tilt as well as a lift can trigger.
    final float[] baseline = new float[3];
    long previousSample;
    int movingSamples;
    final SensorEventListener pickup = new SensorEventListener(){
        public void onAccuracyChanged(Sensor sensor,int accuracy){}
        public void onSensorChanged(SensorEvent e){
            if (!watching || destroyed) return;
            long elapsed = e.timestamp - previousSample;
            previousSample = e.timestamp;
            if (elapsed <= 0 || elapsed > 1000000000L) {
                System.arraycopy(e.values,0,baseline,0,3);
                movingSamples = 0;
                return;
            }
            double weight = 1 - Math.exp(-elapsed / 1000000000.0);
            float distanceSquared = 0;
            for (int axis=0; axis<3; axis++) {
                float delta = e.values[axis] - baseline[axis];
                distanceSquared += delta * delta;
                baseline[axis] += weight * delta;
            }
            movingSamples = distanceSquared > 0.8f * 0.8f ? movingSamples + 1 : 0;
            if (movingSamples == 2) {
                long age = (SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1000000L;
                event("movement",System.currentTimeMillis() - Math.max(0,age));
            }
        }
    };
    AlarmManager alarms;
    private final AlarmManager.OnAlarmListener heartbeat=new AlarmManager.OnAlarmListener(){
        public void onAlarm(){
            if(destroyed || !watching)return;
            scheduleHeartbeat();
            submitDelivery();
        }
    };
    void scheduleHeartbeat(){
        alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP,SystemClock.elapsedRealtime()+120000,
            "guard-heartbeat",heartbeat,null);
    }
    void submitDelivery(){
        // Acquire before handing the alarm or sensor callback to the worker.
        if(!flushScheduled.compareAndSet(false,true))return;
        PowerManager.WakeLock delivery=getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AndroidRemoteGuard:delivery");
        delivery.setReferenceCounted(false);
        delivery.acquire(25000);
        worker.execute(()->{
            try{flush();}finally{flushScheduled.set(false);delivery.release();}
        });
    }
    boolean watching;
    volatile boolean destroyed;
    volatile int lastStart;
    SSLSocketFactory sockets;
    String token;
    SQLiteDatabase pending;
    final java.util.concurrent.atomic.AtomicBoolean flushScheduled=new java.util.concurrent.atomic.AtomicBoolean();
    String endpoint;
    static JSONObject profile(Context c){
        try(Scanner in=new Scanner(c.openFileInput("device.json"),"UTF-8")){return new JSONObject(in.useDelimiter("\\A").next());}
        catch(Exception ex){return new JSONObject();}
    }
    public static boolean armed(Context c) {return c.getSharedPreferences("guard",0).getBoolean("armed",true);}
    static void setMode(Context c,boolean enabled,String request){
        SharedPreferences prefs=c.getSharedPreferences("guard",0);
        boolean change=armed(c)!=enabled;
        Intent intent=new Intent(c,Guard.class);
        SharedPreferences.Editor update=prefs.edit().putString("mode_ack",UUID.randomUUID().toString());
        if(request==null || !request.equals(prefs.getString("mode_request",""))){
            update.putBoolean("armed",enabled);
            if(request!=null)update.putString("mode_request",request);
            if(change)intent.setAction(enabled?"armed":"disarmed");
        }
        if(!update.commit())return;
        intent.putExtra("server_mode",request!=null);
        c.startForegroundService(intent.putExtra("report_mode",true));
    }
    final TriggerEventListener trigger=new TriggerEventListener(){
        public void onTrigger(TriggerEvent e){
            long age=(SystemClock.elapsedRealtimeNanos()-e.timestamp)/1000000L;
            event("movement",System.currentTimeMillis()-Math.max(0,age));
            if(watching)sensors.requestTriggerSensor(this,motion);
        }
    };
    public IBinder onBind(Intent i){return null;}
    public void onCreate(){
        super.onCreate();
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("monitor","布防状态",NotificationManager.IMPORTANCE_LOW));
        startForeground(1,new Notification.Builder(this,"monitor").setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(profile(this).optString("name","受控端")+" · 布防服务").setContentText("正在监测或投递事件")
            .setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,Main.class),PendingIntent.FLAG_IMMUTABLE)).build());
        sensors=getSystemService(SensorManager.class);motion=sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION);
        accelerometer=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        alarms=getSystemService(AlarmManager.class);
        pending=openOrCreateDatabase("outbox.db",MODE_PRIVATE,null);
        pending.execSQL("CREATE TABLE IF NOT EXISTS alerts(id TEXT UNIQUE NOT NULL, payload TEXT NOT NULL)");
        migrateQueue();
        new PinLock(this);
        watch();
        worker.schedule(this::flush,3,TimeUnit.SECONDS);
        worker.scheduleWithFixedDelay(()->{if(!armed(this))flush();},120,120,TimeUnit.SECONDS);
    }
    void watch(){
        if(armed(this)==watching)return;
        watching=armed(this);
        if(watching){
            scheduleHeartbeat();
            previousSample=0;
            movingSamples=0;
            Sensor wakeSensor=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER,true);
            Sensor pickupSensor=wakeSensor!=null?wakeSensor:accelerometer;
            if(pickupSensor!=null && sensors.registerListener(pickup,pickupSensor,100000,3000000)){
                if(wakeSensor==null && motion!=null)sensors.requestTriggerSensor(trigger,motion);
                return;
            }
            if(motion==null||!sensors.requestTriggerSensor(trigger,motion))Log.w("AndroidRemoteGuard","Motion sensor unavailable");
        }else{release();}
    }
    String armedLockMode(){return PinLock.enabled(this)?"disable":"set";}
    void release(){alarms.cancel(heartbeat);sensors.unregisterListener(pickup);if(motion!=null)sensors.cancelTriggerSensor(trigger,motion);}
    public int onStartCommand(Intent i,int flags,int id){
        lastStart=id;
        if(i!=null && i.hasExtra("pin_setup")){
            PinLock.active.show(armedLockMode()); return START_STICKY;
        }
        watch();
        if(i!=null && i.hasExtra("report_mode") && i.getAction()==null)worker.execute(this::flush);
        if(i!=null && i.getAction()!=null){
            if(!armed(this) && !Arrays.asList("armed","disarmed","test").contains(i.getAction()))return START_STICKY;
            long now=System.currentTimeMillis();
            long occurred=i.getLongExtra("occurred_ms",now);
            long kernel=i.getLongExtra("kernel_us",0)/1000L;
            if(kernel>1000000000000L) occurred=kernel;
            else if(kernel>0) occurred=now-Math.max(0,System.nanoTime()/1000000L-kernel);
            event(i.getAction(),occurred,i.getBooleanExtra("server_mode",false));
        }
        return START_STICKY;
    }
    void event(String kind,long occurred){
        event(kind,occurred,false);
    }
    void event(String kind,long occurred,boolean serverMode){
        if(destroyed)return;
        long now=occurred;
        long gap="movement".equals(kind)?30000:1000;
        Long previous=last.get(kind);
        if(!kind.equals("armed") && !kind.equals("disarmed") && previous!=null && now>=previous && now-previous<gap)return;
        last.put(kind,now);
        try {
            persist(message(kind).put("time",occurred/1000).put("occurred_ms",occurred).put("server_mode",serverMode));
            submitDelivery();
        } catch(JSONException ex){Log.e("AndroidRemoteGuard","Queue error",ex);}
    }
    void persist(JSONObject event)throws JSONException {
        pending.execSQL("INSERT OR IGNORE INTO alerts VALUES(?,?)",new Object[]{event.getString("id"),event.toString()});
    }
    void migrateQueue(){
        SharedPreferences prefs=getSharedPreferences("guard",0);
        if(!prefs.contains("queue"))return;
        try {
            JSONArray old=new JSONArray(prefs.getString("queue","[]"));
            pending.beginTransaction();
            try {
                for(int i=0;i<old.length();i++)persist(old.getJSONObject(i));
                pending.setTransactionSuccessful();
            } finally {pending.endTransaction();}
            prefs.edit().remove("queue").commit();
        } catch(JSONException ex){Log.e("AndroidRemoteGuard","Previous queue could not be read",ex);}
    }
    static int bootCount(Context context){
        return Settings.Global.getInt(context.getContentResolver(),Settings.Global.BOOT_COUNT,-1);
    }
    String supplyMode(Intent battery,boolean powered){
        if(battery==null)return "unknown";
        if(!powered)return "battery";
        int status=battery.getIntExtra(BatteryManager.EXTRA_STATUS,BatteryManager.BATTERY_STATUS_UNKNOWN);
        if(status==BatteryManager.BATTERY_STATUS_CHARGING)return "charging";
        // A full or thermally paused battery can also report NOT_CHARGING.
        SharedPreferences prefs=getSharedPreferences("guard",0);
        int boot=bootCount(this);
        if(boot<0 || prefs.getInt("power_boot",-1)!=boot)return "unknown";
        String hint=prefs.getString("power_hint","");
        if("suspended".equals(hint))return "battery";
        if(status==BatteryManager.BATTERY_STATUS_NOT_CHARGING && "bypass".equals(hint))return "bypass";
        return "unknown";
    }
    JSONObject message(String kind)throws JSONException{
        Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        boolean powered=b!=null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;
        return new JSONObject().put("id",UUID.randomUUID().toString()).put("kind",kind)
                .put("time",System.currentTimeMillis()/1000).put("armed",armed(this)).put("mode_protocol",1)
                .put("battery",b==null?-1:b.getIntExtra("level",-1))
                .put("powered",powered).put("supply",supplyMode(b,powered));
    }
    void flush(){
        int start=lastStart;
        try{while(!destroyed){
                JSONObject event;
                try(Cursor row=pending.rawQuery("SELECT payload FROM alerts ORDER BY rowid LIMIT 1",null)){
                    if(!row.moveToFirst())break;
                    event=new JSONObject(row.getString(0));
                }
                if(!"screen_off".equals(event.optString("kind")))send(event);
                pending.delete("alerts","id=?",new String[]{event.getString("id")});
            }
            if(!destroyed){
                SharedPreferences prefs=getSharedPreferences("guard",0);
                Map<String,?> mode=prefs.getAll();
                boolean enabled=!Boolean.FALSE.equals(mode.get("armed"));
                String ack=(String)mode.get("mode_ack");
                if(enabled || ack!=null){
                    send(message(ack==null?"heartbeat":"mode_status").put("armed",enabled)
                        .put("mode_request",mode.get("mode_request")==null?"":mode.get("mode_request")));
                }
                new Handler(Looper.getMainLooper()).post(()->{
                    if(destroyed)return;
                    if(ack!=null && ack.equals(prefs.getString("mode_ack",null)))
                        prefs.edit().remove("mode_ack").commit();
                    if(!PinLock.enabled(this) && !PinLock.active.visible() && !armed(this) && !prefs.contains("mode_ack") && start==lastStart)stopSelfResult(start);
                });
            }
        }catch(Exception ex){Log.w("AndroidRemoteGuard","Delivery pending: "+ex.getClass().getSimpleName());}
    }
    void send(JSONObject obj)throws Exception{
        if(sockets==null){
            KeyStore store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null);
            try(InputStream in=openFileInput("cert.pem")){store.setCertificateEntry("receiver",CertificateFactory.getInstance("X.509").generateCertificate(in));}
            TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(store);
            SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(null,tm.getTrustManagers(),null);
            try(BufferedReader r=new BufferedReader(new InputStreamReader(openFileInput("token"),"UTF-8"))){token=r.readLine();}
            sockets=ctx.getSocketFactory();
        }
        LinkedHashSet<String> addresses=new LinkedHashSet<>();
        if(endpoint!=null)addresses.add(endpoint);
        JSONArray servers=profile(this).getJSONArray("servers");
        for(int i=0;i<servers.length();i++)addresses.add(servers.getString(i));
        for(String address:addresses){
            HttpsURLConnection c=(HttpsURLConnection)new URL("https://"+address+":18761/v1/report").openConnection(Proxy.NO_PROXY);
            try{
                c.setSSLSocketFactory(sockets);c.setInstanceFollowRedirects(false);c.setConnectTimeout(3500);c.setReadTimeout(5000);
                c.setDoOutput(true);c.setRequestMethod("POST");c.setRequestProperty("Authorization","Bearer "+token);
                c.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=c.getOutputStream()){out.write(obj.toString().getBytes("UTF-8"));}
                if(c.getResponseCode()!=204)throw new IOException("report rejected");
                endpoint=address;return;
            }catch(IOException ex){Log.w("AndroidRemoteGuard","Endpoint unavailable");}finally{c.disconnect();}
        }
        throw new IOException("No reachable server");
    }
    public void onDestroy(){destroyed=true;if(PinLock.active!=null)PinLock.active.close();if(watching)release();worker.execute(()->pending.close());worker.shutdown();super.onDestroy();}
}
