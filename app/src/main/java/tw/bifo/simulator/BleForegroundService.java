package tw.bifo.simulator;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Android-native BLE GATT Peripheral; no browser, PWA, Python or Bless on the phone. */
public class BleForegroundService extends Service {
    public static final String ACTION_START="tw.bifo.simulator.START";
    public static final String ACTION_STOP="tw.bifo.simulator.STOP";
    public static final String ACTION_CLEAR="tw.bifo.simulator.CLEAR";
    public static final String EXTRA_CADENCE="cadence",EXTRA_POWER="power",EXTRA_RESISTANCE="resistance";
    public static final String EXTRA_SPEED="speed",EXTRA_HEART="heart",EXTRA_ACTIVE="active";
    public static final String EXTRA_LEGACY="legacy",EXTRA_INTERVAL="interval";
    public static final String EXTRA_REST="rest",EXTRA_URL="url",EXTRA_TOKEN="token",EXTRA_DEVICE_ID="device_id";

    private static final int NOTIFICATION_ID=6026;
    private static final String CHANNEL="bifo_ble_peripheral";
    private static UUID uuid(int shortId) { return UUID.fromString(String.format(java.util.Locale.US,"0000%04x-0000-1000-8000-00805f9b34fb",shortId)); }
    private static final UUID SVC_FTMS=uuid(0x1826), C_FEATURE=uuid(0x2ACC), C_INDOOR=uuid(0x2AD2);
    private static final UUID C_POWER_RANGE=uuid(0x2AD8),C_RESISTANCE_RANGE=uuid(0x2AD6), CCCD=uuid(0x2902);

    public final class LocalBinder extends Binder { public BleForegroundService getService() {return BleForegroundService.this;} }
    private final IBinder binder=new LocalBinder();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ExecutorService httpExecutor=Executors.newSingleThreadExecutor();
    private final Map<String,BluetoothDevice> connected=new ConcurrentHashMap<>();
    private final Map<String,Boolean> subscribers=new ConcurrentHashMap<>();
    private final FtmsCodec.Metrics metrics=new FtmsCodec.Metrics();
    private BluetoothGattServer server;
    private BluetoothGattCharacteristic dataChar;
    private BluetoothLeAdvertiser advertiser;
    private boolean advertising=false, starting=false, legacy=false, restEnabled=false;
    private int intervalMs=1000;
    private String restUrl="",restToken="",deviceId="bike-android-01";
    private String status="尚未啟動", lastError="", lastEvent="";
    private String latestHex="";
    private long lastTick=0;
    private int notifyCount=0,restCount=0;
    private final Runnable tick=new Runnable(){@Override public void run(){
        if(!advertising && !starting)return;
        long now=SystemClock.elapsedRealtime();
        float dt=lastTick==0?intervalMs/1000f:(now-lastTick)/1000f;
        lastTick=now;
        metrics.advance(dt);
        byte[] packet=FtmsCodec.indoorBike(metrics,legacy);
        latestHex=FtmsCodec.hex(packet);
        if(advertising && server!=null && dataChar!=null){
            for(Map.Entry<String,BluetoothDevice> entry:new ArrayList<>(connected.entrySet())){
                if(!Boolean.TRUE.equals(subscribers.get(entry.getKey())))continue;
                try{
                    if(Build.VERSION.SDK_INT>=33){
                        int code=server.notifyCharacteristicChanged(entry.getValue(),dataChar,false,packet);
                        if(code==BluetoothStatusCodes.SUCCESS) notifyCount++;
                        else lastEvent="Notify 系統代碼："+code;
                    } else {
                        dataChar.setValue(packet);
                        if(server.notifyCharacteristicChanged(entry.getValue(),dataChar,false))notifyCount++;
                    }
                }catch(Exception e){ lastError="通知失敗："+e.getMessage(); }
            }
        }
        if(restEnabled && !restUrl.isEmpty())sendRest(metrics.copy());
        handler.postDelayed(this,intervalMs);
    }};

    @Override public IBinder onBind(Intent intent) {return binder;}
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent!=null && ACTION_START.equals(intent.getAction())){
            updateSettings(intent);
            startForegroundNow();
            startBle();
        }else if(intent!=null && ACTION_STOP.equals(intent.getAction())){
            stopBle();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }else if(intent!=null && ACTION_CLEAR.equals(intent.getAction())){
            metrics.clear();
        }
        return START_NOT_STICKY; // Do not automatically resume radio after OS force-stops the process.
    }
    public void updateSettings(Intent intent){
        metrics.cadence=intent.getFloatExtra(EXTRA_CADENCE,metrics.cadence);
        metrics.power=intent.getIntExtra(EXTRA_POWER,metrics.power);
        metrics.resistance=intent.getIntExtra(EXTRA_RESISTANCE,metrics.resistance);
        metrics.speed=intent.getFloatExtra(EXTRA_SPEED,metrics.speed);
        metrics.heartRate=intent.getIntExtra(EXTRA_HEART,metrics.heartRate);
        metrics.active=intent.getBooleanExtra(EXTRA_ACTIVE,metrics.active);
        boolean selectedLegacy=intent.getBooleanExtra(EXTRA_LEGACY,legacy);
        if((advertising||starting)&&selectedLegacy!=legacy){
            lastEvent="封包模式變更需停止並重新啟動 BLE";
        }else legacy=selectedLegacy;
        intervalMs=Math.max(200,Math.min(5000,intent.getIntExtra(EXTRA_INTERVAL,intervalMs)));
        restEnabled=intent.getBooleanExtra(EXTRA_REST,restEnabled);
        restUrl=intent.getStringExtra(EXTRA_URL)==null?"":intent.getStringExtra(EXTRA_URL).trim();
        restToken=intent.getStringExtra(EXTRA_TOKEN)==null?"":intent.getStringExtra(EXTRA_TOKEN).trim();
        deviceId=intent.getStringExtra(EXTRA_DEVICE_ID)==null?"bike-android-01":intent.getStringExtra(EXTRA_DEVICE_ID).trim();
        latestHex=FtmsCodec.hex(FtmsCodec.indoorBike(metrics,legacy));
    }
    public void clearTotals(){ metrics.clear(); latestHex=FtmsCodec.hex(FtmsCodec.indoorBike(metrics,legacy)); }
    public String getStatus(){ return status; }
    public String getLastEvent(){return lastEvent;}
    public String getLastError(){return lastError;}
    public String getLastHex(){ return latestHex; }
    public int getSubscribedCount(){ int n=0; for(Boolean b:subscribers.values()) if(Boolean.TRUE.equals(b))n++; return n; }
    public int getConnectedCount(){return connected.size();}
    public int getNotificationsSent(){return notifyCount;}
    public int getRestCount(){return restCount;}
    public boolean isAdvertising(){return advertising;}
    public FtmsCodec.Metrics getMetrics(){ return metrics.copy(); }

    private void startForegroundNow(){
        NotificationManager nm=(NotificationManager)getSystemService(Context.NOTIFICATION_SERVICE);
        if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(new NotificationChannel(CHANNEL,"BiFo BLE 模擬器",NotificationManager.IMPORTANCE_LOW));
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.ic_bike).setContentTitle("BiFo BLE 飛輪模擬器")
            .setContentText("FTMS 0x1826：正在提供藍牙模擬服務")
            .setContentIntent(pi).setOngoing(true).build();
        startForeground(NOTIFICATION_ID,n);
    }
    private boolean hasPermissions(){
        return Build.VERSION.SDK_INT<31 || (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED);
    }
    private void startBle(){
        if(advertising||starting)return;
        lastError="";
        if(!hasPermissions()) {fail("未授權附近裝置權限");return;}
        BluetoothManager mgr=(BluetoothManager)getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter adapter=mgr==null?null:mgr.getAdapter();
        if(adapter==null){fail("本機沒有藍牙配接器");return;}
        try {
            if(!adapter.isEnabled()){fail("請先開啟手機藍牙");return;}
            advertiser=adapter.getBluetoothLeAdvertiser();
            if(advertiser==null){fail("手機不支援 BLE Peripheral Advertising");return;}
            starting=true;
            status="正在建立 FTMS GATT Server...";
            server=mgr.openGattServer(this,gattCallback);
            if(server==null){ fail("無法建立 GATT Server");return; }
            BluetoothGattService ftms=new BluetoothGattService(SVC_FTMS,BluetoothGattService.SERVICE_TYPE_PRIMARY);
            BluetoothGattCharacteristic feature=new BluetoothGattCharacteristic(C_FEATURE,BluetoothGattCharacteristic.PROPERTY_READ,BluetoothGattCharacteristic.PERMISSION_READ);
            ftms.addCharacteristic(feature);
            dataChar=new BluetoothGattCharacteristic(C_INDOOR,BluetoothGattCharacteristic.PROPERTY_NOTIFY,0);
            dataChar.addDescriptor(new BluetoothGattDescriptor(CCCD,BluetoothGattDescriptor.PERMISSION_READ|BluetoothGattDescriptor.PERMISSION_WRITE));
            ftms.addCharacteristic(dataChar);
            ftms.addCharacteristic(new BluetoothGattCharacteristic(C_POWER_RANGE,BluetoothGattCharacteristic.PROPERTY_READ,BluetoothGattCharacteristic.PERMISSION_READ));
            ftms.addCharacteristic(new BluetoothGattCharacteristic(C_RESISTANCE_RANGE,BluetoothGattCharacteristic.PROPERTY_READ,BluetoothGattCharacteristic.PERMISSION_READ));
            if(!server.addService(ftms)){fail("FTMS Service 註冊失敗");}
        }catch(SecurityException se){fail("BLE 權限錯誤："+se.getMessage());}
         catch(Exception e){fail("GATT 啟動失敗："+e.getMessage());}
    }
    private void startAdvertising(){
        try{
            AdvertiseSettings settings=new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true).setTimeout(0).build();
            AdvertiseData data=new AdvertiseData.Builder()
                .addServiceUuid(new ParcelUuid(SVC_FTMS))
                .setIncludeDeviceName(false).build();
            // No name in scan response: avoids oversize payload and renaming the user's Bluetooth device.
            advertiser.startAdvertising(settings,data,advCallback);
            status="FTMS 已註冊，正在啟動 BLE 廣播...";
        }catch(Exception e){fail("Advertising 啟動失敗："+e.getMessage());}
    }
    private final AdvertiseCallback advCallback=new AdvertiseCallback(){
        @Override public void onStartSuccess(AdvertiseSettings settings){
            advertising=true; starting=false; status="BLE 廣播中 — FTMS 0x1826";
            lastEvent="廣播已成功啟動，請以 0x1826 搜尋";
            lastTick=0;handler.removeCallbacks(tick);handler.post(tick);
        }
        @Override public void onStartFailure(int errorCode){fail("BLE 廣播失敗，錯誤碼："+errorCode);}
    };
    private final BluetoothGattServerCallback gattCallback=new BluetoothGattServerCallback(){
        @Override public void onServiceAdded(int status,BluetoothGattService service){
            if(status==BluetoothGatt.GATT_SUCCESS) handler.post(()->{ if(starting && server!=null && advertiser!=null)startAdvertising(); });
            else handler.post(()->fail("FTMS GATT Service 註冊失敗，狀態："+status));
        }
        @Override public void onConnectionStateChange(BluetoothDevice device,int status,int newState){
            String id=device.getAddress();
            if(newState==BluetoothProfile.STATE_CONNECTED){connected.put(id,device);lastEvent="裝置已連線："+id;}
            else if(newState==BluetoothProfile.STATE_DISCONNECTED){connected.remove(id);subscribers.remove(id);lastEvent="裝置已離線："+id;}
        }
        @Override public void onDescriptorWriteRequest(BluetoothDevice device,int requestId,BluetoothGattDescriptor d,boolean preparedWrite,boolean responseNeeded,int offset,byte[] value){
            int reply=BluetoothGatt.GATT_SUCCESS;
            if(!CCCD.equals(d.getUuid())||preparedWrite||offset!=0||value==null||value.length!=2){
                reply=BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH;
            }else if(Arrays.equals(value,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)){
                subscribers.put(device.getAddress(),true);
                lastEvent="FTMS 0x2AD2 訂閱成功："+device.getAddress();
            }else if(Arrays.equals(value,BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)){
                subscribers.remove(device.getAddress());
                lastEvent="FTMS 訂閱已取消："+device.getAddress();
            }else reply=BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
            if(responseNeeded && server!=null)try{server.sendResponse(device,requestId,reply,offset,null);}catch(Exception ignore){}
        }
        @Override public void onDescriptorReadRequest(BluetoothDevice device,int requestId,int offset,BluetoothGattDescriptor d){
            byte[] val=Boolean.TRUE.equals(subscribers.get(device.getAddress()))?
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
            sendRead(device,requestId,offset,CCCD.equals(d.getUuid())?val:new byte[0]);
        }
        @Override public void onCharacteristicReadRequest(BluetoothDevice device,int requestId,int offset,BluetoothGattCharacteristic c){
            byte[] val;
            if(C_FEATURE.equals(c.getUuid()))val=FtmsCodec.features(legacy);
            else if(C_POWER_RANGE.equals(c.getUuid()))val=FtmsCodec.powerRange();
            else if(C_RESISTANCE_RANGE.equals(c.getUuid()))val=FtmsCodec.resistanceRange();
            else {if(server!=null)try{server.sendResponse(device,requestId,BluetoothGatt.GATT_READ_NOT_PERMITTED,offset,null);}catch(Exception ignore){} return;}
            sendRead(device,requestId,offset,val);
        }
        private void sendRead(BluetoothDevice device,int requestId,int offset,byte[] val){
            if(server==null)return;
            try {
                if(offset>val.length)server.sendResponse(device,requestId,BluetoothGatt.GATT_INVALID_OFFSET,offset,null);
                else server.sendResponse(device,requestId,BluetoothGatt.GATT_SUCCESS,offset,Arrays.copyOfRange(val,offset,val.length));
            }catch(Exception ignored){}
        }
    };

    private void fail(String message){
        lastError=message;status="失敗："+message;lastEvent=message;
        stopResources();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    public void stopBle(){
        stopResources();
        status="BLE 已停止";lastEvent="停止 BLE 模擬";
    }
    private void stopResources(){
        handler.removeCallbacks(tick);
        advertising=false;starting=false;
        if(advertiser!=null) try{advertiser.stopAdvertising(advCallback);}catch(Exception ignored){}
        advertiser=null;
        if(server!=null)try{server.close();}catch(Exception ignored){}
        server=null;dataChar=null;connected.clear();subscribers.clear();
    }
    private void sendRest(FtmsCodec.Metrics m){
        final String url=restUrl,token=restToken,id=deviceId;
        httpExecutor.submit(()->{
            HttpURLConnection c=null;
            try{
                JSONObject d=new JSONObject();
                d.put("rpm",m.cadence);d.put("cadence",m.cadence);
                d.put("power",m.power);d.put("resistance",m.resistance);
                d.put("speed",m.speed);d.put("heart_rate",m.heartRate);
                d.put("distance_m",m.distanceM);d.put("elapsed_s",m.elapsedS);
                d.put("energy_kcal",m.energyKcal);d.put("active",m.active);
                JSONObject body=new JSONObject();
                body.put("event_id",UUID.randomUUID().toString());body.put("source_type","bike");
                body.put("device_id",id);body.put("session_id","android-local");
                body.put("timestamp",Instant.now().toString());
                body.put("origin","bifo-android-native");body.put("data",d);
                c=(HttpURLConnection)new URL(url).openConnection();
                c.setConnectTimeout(1400);c.setReadTimeout(1400);c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type","application/json; charset=utf-8");
                c.setRequestProperty("X-API-Key",token);c.setDoOutput(true);
                byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
                try(OutputStream out=c.getOutputStream()){out.write(bytes);}
                int code=c.getResponseCode();
                if(code>=200&&code<300){restCount++;}
                else lastEvent="REST HTTP "+code+" (檢查 Gateway Token)";
            }catch(Exception e){lastEvent="REST 發送失敗："+e.getClass().getSimpleName();}
            finally{if(c!=null)c.disconnect();}
        });
    }
    @Override public void onDestroy(){
        stopResources();httpExecutor.shutdownNow();super.onDestroy();
    }
}
