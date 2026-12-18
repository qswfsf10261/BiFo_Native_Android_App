package tw.bifo.simulator;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.graphics.Insets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

/** Fully native Android UI; uses platform views and native BluetoothGattServer. */
public class MainActivity extends Activity {
    private static final int BG=0xFF0D1522,PANEL=0xFF1B293C,TEXT=0xFFF3F7FF;
    private static final int MUTED=0xFF9EB0C8,TEAL=0xFF28D9CE,AMBER=0xFFF9C65B;
    private final Handler uiHandler=new Handler(Looper.getMainLooper());
    private BleForegroundService service;
    private boolean bound=false,bindingRequested=false,pendingStart=false;
    private TextView statusText,radioText,previewText,eventText;
    private EditText deviceId,restUrl,restToken;
    private CheckBox active,legacy,rest;
    private SeekBar[] controls=new SeekBar[5];
    private final String[] labels={"踏頻 / Cadence","功率 / Power","阻力 / Resistance","速度 / Speed","心率 / Heart Rate"};
    private final String[] units={"RPM","W","Level","km/h","BPM"};
    private final int[] max={200,1000,20,80,220};
    private final int[] values={85,180,8,27,130};
    private TextView[] valueTexts=new TextView[5];
    private SharedPreferences prefs;
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((BleForegroundService.LocalBinder)binder).getService();
            bound=true;
            if(pendingStart){pendingStart=false;requestStart();}
            refresh();
        }
        @Override public void onServiceDisconnected(ComponentName name){bound=false;service=null;}
    };
    private final Runnable updater=new Runnable(){@Override public void run(){refresh();uiHandler.postDelayed(this,700);}};

    @Override public void onCreate(Bundle savedInstanceState){
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        prefs=getSharedPreferences("bifo",MODE_PRIVATE);
        for(int i=0;i<values.length;i++)values[i]=prefs.getInt("val"+i,values[i]);
        buildUi();
        refresh();
    }
    @Override protected void onStart(){super.onStart();
        Intent i=new Intent(this,BleForegroundService.class);
        bindingRequested=bindService(i,connection,BIND_AUTO_CREATE);
        uiHandler.post(updater);
    }
    @Override protected void onStop(){
        uiHandler.removeCallbacks(updater);
        if(bindingRequested){unbindService(connection);bindingRequested=false;}
        bound=false;service=null;
        super.onStop();
    }
    private int dp(float v){return Math.round(getResources().getDisplayMetrics().density*v);}
    private GradientDrawable bg(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView text(String v,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(v);t.setTextSize(sp);t.setTextColor(color);
        t.setLineSpacing(dp(2),1);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
    }
    private LinearLayout vert(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout.LayoutParams margins(int top,int bottom){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(top),0,dp(bottom));return lp;
    }
    private LinearLayout panel(LinearLayout root,String title){
        LinearLayout p=vert();p.setPadding(dp(16),dp(15),dp(16),dp(16));p.setBackground(bg(PANEL,12));
        root.addView(p,margins(12,0));
        p.addView(text(title,17,TEXT,true),margins(0,10));
        return p;
    }
    private Button button(String title,int color){
        Button b=new Button(this);b.setText(title);b.setTextColor(Color.WHITE);
        b.setAllCaps(false);b.setTextSize(14);b.setBackground(bg(color,9));
        b.setPadding(dp(10),dp(7),dp(10),dp(7));return b;
    }
    private EditText edit(String content,String hint,boolean password){
        EditText e=new EditText(this);e.setText(content);e.setHint(hint);e.setTextColor(TEXT);e.setHintTextColor(MUTED);
        e.setTextSize(14);e.setSingleLine(true);
        e.setPadding(dp(10),dp(8),dp(10),dp(8));e.setBackground(bg(BG,7));
        if(password)e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }
    private void buildUi(){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout root=vert();root.setPadding(dp(18),dp(24),dp(18),dp(40));
        scroll.addView(root);setContentView(scroll);
        if(Build.VERSION.SDK_INT>=35){
            root.setOnApplyWindowInsetsListener((v,insets)->{
                Insets bars=insets.getInsets(WindowInsets.Type.systemBars());
                root.setPadding(dp(18)+bars.left,dp(24)+bars.top,dp(18)+bars.right,dp(40)+bars.bottom);
                return insets;
            });
        }
        root.addView(text("BiFo  /  NATIVE BLE BIKE",23,TEXT,true));
        root.addView(text("原生 Android FTMS 飛輪模擬器 · 無需 Windows BLE",12,MUTED,false),margins(4,8));

        LinearLayout connectionPanel=panel(root,"BLE 廣播 / 連線狀態");
        statusText=text("尚未啟動",15,TEAL,true);
        radioText=text("",12,MUTED,false);
        connectionPanel.addView(statusText,margins(0,5));
        connectionPanel.addView(radioText,margins(0,10));
        LinearLayout buttons=new LinearLayout(this);buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button start=button("● 啟動 BLE 廣播",0xFF158F8C),stop=button("■ 停止",0xFF74465D);
        LinearLayout.LayoutParams half=new LinearLayout.LayoutParams(0,dp(47),1f);half.setMargins(0,0,dp(8),0);
        buttons.addView(start,half);buttons.addView(stop,new LinearLayout.LayoutParams(0,dp(47),0.6f));
        connectionPanel.addView(buttons);
        start.setOnClickListener(v->requestStart());
        stop.setOnClickListener(v->{
            startService(new Intent(this,BleForegroundService.class).setAction(BleForegroundService.ACTION_STOP));
            statusText.setText("已發出停止指令");
        });

        LinearLayout metricPanel=panel(root,"模擬數值調整");
        for(int j=0;j<5;j++){
            final int index=j;
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label=text(labels[j],14,TEXT,false);TextView value=text("",14,TEAL,true);
            value.setGravity(Gravity.END);
            row.addView(label,new LinearLayout.LayoutParams(0,-2,1f));
            row.addView(value,new LinearLayout.LayoutParams(0,-2,0.6f));
            metricPanel.addView(row,margins(j==0?5:10,3));
            SeekBar s=new SeekBar(this);s.setMax(max[j]);s.setProgress(values[j]);
            s.setProgressTintList(android.content.res.ColorStateList.valueOf(TEAL));
            s.setThumbTintList(android.content.res.ColorStateList.valueOf(TEAL));
            controls[j]=s;valueTexts[j]=value;metricPanel.addView(s);
            s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                @Override public void onProgressChanged(SeekBar s,int n,boolean user){
                    values[index]=n;updateLabel(index);changed();
                }
                @Override public void onStartTrackingTouch(SeekBar s){}
                @Override public void onStopTrackingTouch(SeekBar s){}
            });
            updateLabel(j);
        }
        active=new CheckBox(this);active.setText("正在踩踏（取消會將速度、功率、踏頻設為 0）");
        active.setTextSize(13);active.setTextColor(TEXT);active.setButtonTintList(android.content.res.ColorStateList.valueOf(TEAL));
        active.setChecked(prefs.getBoolean("active",true));active.setOnCheckedChangeListener((b,c)->changed());
        metricPanel.addView(active,margins(8,4));
        legacy=new CheckBox(this);legacy.setText("舊版阻力格式：2 bytes（需重啟廣播）");
        legacy.setTextSize(13);legacy.setTextColor(MUTED);legacy.setButtonTintList(android.content.res.ColorStateList.valueOf(TEAL));
        legacy.setChecked(prefs.getBoolean("legacy",false));legacy.setOnCheckedChangeListener((b,c)->changed());
        metricPanel.addView(legacy);
        Button clear=button("清除里程／時間／熱量",0xFF354E67);
        metricPanel.addView(clear,margins(8,0));
        clear.setOnClickListener(v->{ if(service!=null)service.clearTotals();refresh();});

        LinearLayout hexPanel=panel(root,"GATT FTMS 即時封包");
        hexPanel.addView(text("Fitness Machine 0x1826  /  Indoor Bike 0x2AD2",12,MUTED,false));
        previewText=text("",13,AMBER,false);previewText.setTypeface(Typeface.MONOSPACE);
        previewText.setPadding(dp(10),dp(11),dp(10),dp(11));previewText.setBackground(bg(BG,7));
        hexPanel.addView(previewText,margins(10,7));
        eventText=text("",12,MUTED,false);hexPanel.addView(eventText,margins(7,0));

        LinearLayout restPanel=panel(root,"選用：REST API 同步到 Gateway");
        rest=new CheckBox(this);rest.setText("BLE 廣播時，同步傳送 REST JSON");
        rest.setChecked(prefs.getBoolean("rest",false));rest.setTextColor(TEXT);
        rest.setButtonTintList(android.content.res.ColorStateList.valueOf(TEAL));
        restPanel.addView(rest);
        restPanel.addView(text("device_id",12,MUTED,false),margins(10,3));
        String androidId=Settings.Secure.getString(getContentResolver(),Settings.Secure.ANDROID_ID);
        String generated="bike-android-"+(androidId==null?"01":androidId.substring(Math.max(0,androidId.length()-6)));
        deviceId=edit(prefs.getString("id",generated),"bike-android-01",false);
        restPanel.addView(deviceId);
        restPanel.addView(text("Gateway URL（請填 Windows 區網 IP，不是 127.0.0.1）",12,MUTED,false),margins(9,3));
        restUrl=edit(prefs.getString("url","http://192.168.1.100:8200/api/v1/data"),"http://192.168.x.x:8200/api/v1/data",false);
        restPanel.addView(restUrl);
        restPanel.addView(text("Gateway API Token",12,MUTED,false),margins(9,3));
        restToken=edit(prefs.getString("token",""),"請填 Gateway API Key",true);
        restPanel.addView(restToken);
        restPanel.addView(text("REST 使用區網 HTTP 僅供測試；不要公開 Token 或將 Gateway 暴露至網際網路。",11,MUTED,false),margins(10,0));
        rest.setOnCheckedChangeListener((button,checked)->changed());
        TextWatcher settingsWatcher=new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){}
            @Override public void afterTextChanged(Editable e){
                prefs.edit().putString("id",deviceId.getText().toString())
                    .putString("url",restUrl.getText().toString())
                    .putString("token",restToken.getText().toString()).apply();
                if(service!=null)service.updateSettings(settingsIntent("UPDATE"));
            }
        };
        deviceId.addTextChangedListener(settingsWatcher);
        restUrl.addTextChangedListener(settingsWatcher);
        restToken.addTextChangedListener(settingsWatcher);

        LinearLayout help=panel(root,"使用提醒");
        help.addView(text("• 每支 Android 手機是一台 BLE Peripheral，Windows Gateway 使用 BLE Central 連線。\n• 本 App 不會改手機系統藍牙名稱；請在 Gateway 掃描 0x1826 服務。\n• 有些 Android 手機不支援 Peripheral／Advertising。\n• 建議先使用前景畫面測試，再驗證背景持續廣播。\n• 此 App 提供資料模擬，不是已取得 FTMS 認證的健身器材。",12,MUTED,false));
    }
    private void updateLabel(int i){if(valueTexts[i]!=null)valueTexts[i].setText(values[i]+" "+units[i]);}
    private Intent settingsIntent(String action){
        Intent i=new Intent(this,BleForegroundService.class).setAction(action);
        i.putExtra(BleForegroundService.EXTRA_CADENCE,(float)values[0]);
        i.putExtra(BleForegroundService.EXTRA_POWER,values[1]);
        i.putExtra(BleForegroundService.EXTRA_RESISTANCE,values[2]);
        i.putExtra(BleForegroundService.EXTRA_SPEED,(float)values[3]);
        i.putExtra(BleForegroundService.EXTRA_HEART,values[4]);
        i.putExtra(BleForegroundService.EXTRA_ACTIVE,active==null || active.isChecked());
        i.putExtra(BleForegroundService.EXTRA_LEGACY,legacy!=null&&legacy.isChecked());
        i.putExtra(BleForegroundService.EXTRA_INTERVAL,1000);
        i.putExtra(BleForegroundService.EXTRA_REST,rest!=null&&rest.isChecked());
        i.putExtra(BleForegroundService.EXTRA_URL,restUrl==null?"":restUrl.getText().toString());
        i.putExtra(BleForegroundService.EXTRA_TOKEN,restToken==null?"":restToken.getText().toString());
        i.putExtra(BleForegroundService.EXTRA_DEVICE_ID,deviceId==null?"bike-android-01":deviceId.getText().toString());
        return i;
    }
    private void changed(){
        if(prefs!=null){
            SharedPreferences.Editor e=prefs.edit();
            for(int i=0;i<5;i++)e.putInt("val"+i,values[i]);
            if(active!=null)e.putBoolean("active",active.isChecked());
            if(legacy!=null)e.putBoolean("legacy",legacy.isChecked());
            if(rest!=null)e.putBoolean("rest",rest.isChecked());
            e.apply();
        }
        if(service!=null)service.updateSettings(settingsIntent("UPDATE"));
        refresh();
    }
    private void requestStart(){
        if(Build.VERSION.SDK_INT>=31){
            boolean advert=checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED;
            boolean connect=checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;
            if(!advert||!connect){
                pendingStart=true;
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_ADVERTISE,Manifest.permission.BLUETOOTH_CONNECT},1001);
                return;
            }
        }
        startNow();
    }
    private void startNow(){
        prefs.edit().putString("id",deviceId.getText().toString())
            .putString("url",restUrl.getText().toString()).putString("token",restToken.getText().toString()).apply();
        Intent i=settingsIntent(BleForegroundService.ACTION_START);
        if(Build.VERSION.SDK_INT>=26)startForegroundService(i);
        else startService(i);
        statusText.setText("啟動中，請確認藍牙已開啟...");
    }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] results){
        super.onRequestPermissionsResult(requestCode,permissions,results);
        if(requestCode==1001){
            pendingStart=false;
            if(Build.VERSION.SDK_INT<31 || (
                checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED))startNow();
            else statusText.setText("需要附近裝置權限才能 BLE 廣播");
        }
    }
    private void refresh(){
        if(statusText==null)return;
        if(service!=null){
            statusText.setText(service.getStatus());
            radioText.setText("連線："+service.getConnectedCount()+" · 訂閱："+service.getSubscribedCount()
                +" · BLE 通知："+service.getNotificationsSent()+" · REST 成功："+service.getRestCount());
            String h=service.getLastHex();
            previewText.setText(h+(h.isEmpty()?"":"\n\n"+(h.split(" ").length)+" bytes"));
            eventText.setText(service.getLastEvent()+ (service.getLastError().isEmpty()?"":"\n錯誤："+service.getLastError()));
        }else{
            FtmsCodec.Metrics m=new FtmsCodec.Metrics();
            m.cadence=values[0];m.power=values[1];m.resistance=values[2];m.speed=values[3];m.heartRate=values[4];
            m.active=active==null||active.isChecked();
            byte[] b=FtmsCodec.indoorBike(m,legacy!=null&&legacy.isChecked());
            previewText.setText(FtmsCodec.hex(b)+"\n\n"+b.length+" bytes · LOCAL PREVIEW");
            radioText.setText("請開啟 Android 藍牙，並授權附近裝置存取。");
        }
    }
}
