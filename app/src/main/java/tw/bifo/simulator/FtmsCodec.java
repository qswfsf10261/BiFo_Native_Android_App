package tw.bifo.simulator;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

/** Port of BiFo v2.2 simulator/ftms.py (GSS v8 1-byte resistance + legacy 2-byte mode). */
public final class FtmsCodec {
    private FtmsCodec() {}

    public static final class Metrics {
        public float cadence = 85f;
        public int power = 180;
        public int resistance = 8;
        public float speed = 27f;
        public int heartRate = 130;
        public float distanceM = 0f;
        public float elapsedS = 0f;
        public float energyKcal = 0f;
        public boolean active = true;

        public Metrics copy() {
            Metrics m = new Metrics();
            m.cadence=cadence; m.power=power; m.resistance=resistance;
            m.speed=speed; m.heartRate=heartRate; m.distanceM=distanceM;
            m.elapsedS=elapsedS; m.energyKcal=energyKcal; m.active=active;
            return m;
        }
        public void advance(float dt) {
            dt = Math.max(0f, Math.min(5f, dt));
            if (active) {
                distanceM += Math.max(0f,speed) * 1000f / 3600f * dt;
                energyKcal += Math.max(0,power) * dt / (4184f * 0.24f);
                elapsedS += dt;
            }
        }
        public void clear() { distanceM=elapsedS=energyKcal=0; }
    }

    private static int clamp(int x,int lo,int hi) { return Math.max(lo,Math.min(hi,x)); }
    private static void u16(ByteArrayOutputStream b,int v) { b.write(v&255); b.write((v>>8)&255); }
    private static void u24(ByteArrayOutputStream b,int v) {
        v=clamp(v,0,0xFFFFFF); b.write(v&255); b.write((v>>8)&255); b.write((v>>16)&255);
    }
    public static byte[] features(boolean legacy) {
        int bits=(1<<1)|(1<<2)|(1<<7)|(1<<9)|(1<<10)|(1<<12)|(1<<14);
        if(legacy) bits &= ~(1<<9);
        // Target setting not exposed: no FTMS Control Point in this MVP.
        return new byte[] {(byte)(bits&255),(byte)((bits>>8)&255),0,0,0,0,0,0};
    }
    public static byte[] powerRange() { return new byte[] {0,0,(byte)0xE8,3,1,0}; }
    public static byte[] resistanceRange() { return new byte[] {0,0,(byte)0xC8,0,10,0}; }
    public static byte[] indoorBike(Metrics m, boolean legacy) {
        int flags=(1<<2)|(1<<4)|(1<<5)|(1<<6)|(1<<9)|(1<<11);
        if(!legacy) flags |= 1<<8;
        ByteArrayOutputStream b=new ByteArrayOutputStream(20);
        u16(b,flags);
        u16(b,clamp(Math.round((m.active?m.speed:0f)*100f),0,65535));
        u16(b,clamp(Math.round((m.active?m.cadence:0f)*2f),0,65535));
        u24(b,Math.round(m.distanceM));
        if(legacy) u16(b,clamp(m.resistance*10,-32768,32767)&65535);
        else b.write(clamp(m.resistance,0,255));
        u16(b,clamp(m.active?m.power:0,-32768,32767)&65535);
        if(!legacy) {
            int total=clamp(Math.round(m.energyKcal),0,65535);
            int hourly=clamp(Math.round(Math.max(0,m.active?m.power:0)*3600f/(4184f*0.24f)),0,65535);
            int minute=clamp(Math.round(hourly/60f),0,255);
            u16(b,total); u16(b,hourly); b.write(minute);
        }
        b.write(clamp(m.active?m.heartRate:0,0,255));
        u16(b,clamp((int)m.elapsedS,0,65535));
        byte[] out=b.toByteArray();
        if(out.length>20) throw new AssertionError("ATT minimum MTU exceeded: "+out.length);
        return out;
    }
    public static String hex(byte[] data) {
        StringBuilder b = new StringBuilder(data.length*3);
        for(byte v:data) { if(b.length()>0)b.append(' '); b.append(String.format(Locale.US,"%02X",v&255)); }
        return b.toString();
    }
}
