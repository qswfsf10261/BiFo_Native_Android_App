import tw.bifo.simulator.FtmsCodec;
import java.util.Arrays;
public class TestFtmsCodec {
  public static void main(String[] args) {
    FtmsCodec.Metrics m=new FtmsCodec.Metrics();
    byte[] x=FtmsCodec.indoorBike(m,false);
    if(x.length!=20)throw new AssertionError("GSS v8 size "+x.length);
    if((x[0]&255)!=0x74||(x[1]&255)!=0x0B)throw new AssertionError("flags");
    if((x[2]&255)!=0x8C||(x[3]&255)!=0x0A)throw new AssertionError("speed");
    if((x[4]&255)!=0xAA)throw new AssertionError("cadence");
    if((x[9]&255)!=8 || (x[10]&255)!=180 || (x[11]&255)!=0)throw new AssertionError("resistance/power");
    byte[] y=FtmsCodec.indoorBike(m,true);
    if(y.length!=16)throw new AssertionError("legacy size "+y.length);
    if((y[0]&255)!=0x74||(y[1]&255)!=0x0A)throw new AssertionError("legacy flags");
    if((y[9]&255)!=80||(y[10]&255)!=0)throw new AssertionError("legacy resistance");
    m.advance(1); if(m.distanceM<=7||m.energyKcal<=0)throw new AssertionError("totals");
    System.out.println("OK FTMS 20-byte and legacy 16-byte payload; tick distance/energy");
    System.out.println(FtmsCodec.hex(x));
    System.out.println(FtmsCodec.hex(y));
  }
}
