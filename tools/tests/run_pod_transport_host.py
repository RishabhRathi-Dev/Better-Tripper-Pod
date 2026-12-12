"""Host audit: production PodBenchTransport bytecode against deterministic Android/GATT fakes.
No device connection, no production sources replaced. Platform, preferences, logging alone are faked.
"""
from pathlib import Path
import subprocess
import os

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / ".tooling/transport-host-tests"
SRC = WORK / "src"
OUT = WORK / "classes"
JAVA = Path(os.environ.get("JAVA_HOME", ROOT / ".tooling/jdk17/jdk-17.0.21.1+2")) / "bin"
CACHE = Path(os.environ.get("GRADLE_USER_HOME", ROOT / ".tooling/gradle-user")) / "caches/modules-2/files-2.1"
SDK = Path(os.environ.get("ANDROID_HOME", ROOT / ".tooling/android-sdk"))
EXE = ".exe" if os.name == "nt" else ""
SOURCES = {
"android/os/SystemClock.java": '''package android.os; public class SystemClock { public static long elapsed=1000,uptime=1000; public static long elapsedRealtime(){return elapsed;} public static long uptimeMillis(){return uptime;} }''',
"android/os/Looper.java": '''package android.os; public class Looper { static final Looper MAIN=new Looper(); public static Looper getMainLooper(){return MAIN;} }''',
"android/os/Handler.java": '''package android.os; import java.util.*; public class Handler {
  static class Task {long at,order;Runnable r;Task(long a,long o,Runnable x){at=a;order=o;r=x;}}
  static long order; static List<Task> tasks=new ArrayList<>(); public Handler(Looper l){}
  public boolean post(Runnable r){return postDelayed(r,0);} public boolean postDelayed(Runnable r,long ms){tasks.add(new Task(SystemClock.uptime+ms,order++,r));return true;}
  public void removeCallbacks(Runnable r){tasks.removeIf(t->t.r==r);}
  public static void awake(long ms){long until=SystemClock.uptime+ms;int n=0;while(true){Task t=tasks.stream().min(Comparator.<Task>comparingLong(x->x.at).thenComparingLong(x->x.order)).orElse(null);if(t==null||t.at>until)break;if(++n>100000)throw new AssertionError("busy loop");tasks.remove(t);long d=Math.max(0,t.at-SystemClock.uptime);SystemClock.uptime+=d;SystemClock.elapsed+=d;t.r.run();}SystemClock.elapsed+=until-SystemClock.uptime;SystemClock.uptime=until;}
  public static void sleep(long ms){if(PowerManager.anyHeld())awake(ms);else SystemClock.elapsed+=ms;}
  public static void reset(){tasks.clear();SystemClock.elapsed=SystemClock.uptime=1000;}
}''',
"android/os/Build.java": '''package android.os; public class Build {public static class VERSION {public static int SDK_INT=34;}}''',
"android/os/PowerManager.java": '''package android.os;import java.util.*;public class PowerManager {
  public static final int PARTIAL_WAKE_LOCK=1;public static List<WakeLock> locks=new ArrayList<>();public static List<Long> timeouts=new ArrayList<>();public static int releases;public static boolean enabled=true;
  public WakeLock newWakeLock(int level,String tag){if(level!=1)throw new AssertionError("partial wake lock only");WakeLock w=new WakeLock();locks.add(w);return w;}
  public static boolean anyHeld(){return locks.stream().anyMatch(WakeLock::isHeld);}public static void reset(){locks.clear();timeouts.clear();releases=0;enabled=true;}
  public class WakeLock {boolean held;long until;public void setReferenceCounted(boolean b){if(b)throw new AssertionError("must not reference count");}public void acquire(long ms){if(!enabled)throw new SecurityException("test");if(ms<=0||ms>15000)throw new AssertionError("unbounded lock");held=true;until=SystemClock.elapsed+ms;timeouts.add(ms);}public boolean isHeld(){return held&&SystemClock.elapsed<until;}public void release(){held=false;releases++;}}
}''',
"android/content/Context.java": '''package android.content; import java.io.*;import android.bluetooth.*; public class Context {
  public File dir; public BluetoothManager manager=new BluetoothManager(); public <T>T getSystemService(Class<T> c){return c==BluetoothManager.class?c.cast(manager):c==android.os.PowerManager.class?c.cast(new android.os.PowerManager()):null;}
  public Context getApplicationContext(){return this;}public File getNoBackupFilesDir(){return dir;}public int checkSelfPermission(String s){return 0;}
}''',
"android/app/Application.java": '''package android.app; public class Application extends android.content.Context {public Application(java.io.File dir){this.dir=dir;}}''',
"android/util/AtomicFile.java": '''package android.util; import java.io.*; public class AtomicFile {File f;public AtomicFile(File f){this.f=f;}public File getBaseFile(){return f;}public FileInputStream openRead()throws IOException{return new FileInputStream(f);}public FileOutputStream startWrite()throws IOException{return new FileOutputStream(f);}public void finishWrite(FileOutputStream s)throws IOException{s.close();}public void failWrite(FileOutputStream s)throws IOException{s.close();}public void delete(){f.delete();}}''',
"android/util/Log.java": '''package android.util; public class Log {public static int d(String t,String m){return 0;} public static int i(String t,String m){return 0;}public static int e(String t,String m){return 0;}}''',
"android/bluetooth/BluetoothManager.java": '''package android.bluetooth;import android.content.*; public class BluetoothManager {public final BluetoothAdapter adapter=new BluetoothAdapter();public BluetoothAdapter getAdapter(){return adapter;}public BluetoothGattServer openGattServer(Context c,BluetoothGattServerCallback cb){return new BluetoothGattServer(cb);}}''',
"android/bluetooth/BluetoothAdapter.java": '''package android.bluetooth;import android.bluetooth.le.*;public class BluetoothAdapter {public static final BluetoothDevice DEVICE=new BluetoothDevice("23:45:67:89:AB:CD");public boolean isEnabled(){return true;}public BluetoothDevice getRemoteDevice(String a){return DEVICE;}public BluetoothLeScanner getBluetoothLeScanner(){return new BluetoothLeScanner();}public static boolean checkBluetoothAddress(String a){return a.matches("[0-9A-F]{2}(:[0-9A-F]{2}){5}");}}''',
"android/bluetooth/BluetoothDevice.java": '''package android.bluetooth;import android.content.*;import android.os.*;public class BluetoothDevice {String address;public static BluetoothGatt latest;public BluetoothDevice(String a){address=a;}public String getAddress(){return address;}public BluetoothGatt connectGatt(Context c,boolean a,BluetoothGattCallback cb,int t){latest=new BluetoothGatt(this,cb);BluetoothGatt g=latest;new Handler(Looper.getMainLooper()).postDelayed(()->cb.onConnectionStateChange(g,0,2),10);return g;}}''',
"android/bluetooth/BluetoothGattCharacteristic.java": '''package android.bluetooth;import java.util.*;public class BluetoothGattCharacteristic {UUID id;int props;BluetoothGattService service;byte[] value;public BluetoothGattCharacteristic(UUID id,int p,int perm){this.id=id;props=p;}public UUID getUuid(){return id;}public BluetoothGattService getService(){return service;}public int getProperties(){return props;}public void setWriteType(int t){}public boolean setValue(byte[] v){value=v;return true;}public byte[] getValue(){return value;}}''',
"android/bluetooth/BluetoothGattService.java": '''package android.bluetooth;import java.util.*;public class BluetoothGattService {UUID id;BluetoothGattCharacteristic ch;public BluetoothGattService(UUID id,int type){this.id=id;}public UUID getUuid(){return id;}public boolean addCharacteristic(BluetoothGattCharacteristic c){ch=c;c.service=this;return true;}public BluetoothGattCharacteristic getCharacteristic(UUID id){return ch!=null&&ch.id.equals(id)?ch:null;}}''',
"android/bluetooth/BluetoothGattServerCallback.java": '''package android.bluetooth; public abstract class BluetoothGattServerCallback {public void onServiceAdded(int s,BluetoothGattService v){}public void onCharacteristicWriteRequest(BluetoothDevice d,int i,BluetoothGattCharacteristic c,boolean p,boolean r,int o,byte[] v){}public void onExecuteWrite(BluetoothDevice d,int i,boolean e){}}''',
"android/bluetooth/BluetoothGattServer.java": '''package android.bluetooth;import android.os.*;public class BluetoothGattServer {BluetoothGattServerCallback cb;public BluetoothGattServer(BluetoothGattServerCallback cb){this.cb=cb;}public boolean addService(BluetoothGattService s){new Handler(Looper.getMainLooper()).postDelayed(()->cb.onServiceAdded(0,s),10);return true;}public boolean sendResponse(BluetoothDevice d,int i,int s,int o,byte[] b){return true;}public void close(){}}''',
"android/bluetooth/BluetoothGattCallback.java": '''package android.bluetooth;public abstract class BluetoothGattCallback {public void onConnectionStateChange(BluetoothGatt g,int s,int n){}public void onServicesDiscovered(BluetoothGatt g,int s){}public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int s){}}''',
"android/bluetooth/BluetoothGatt.java": '''package android.bluetooth;import android.os.*;import java.util.*;public class BluetoothGatt {
  public record Tx(long at,byte[] bytes,BluetoothGatt owner){}public static List<Tx> writes=new ArrayList<>();public static int ackDelay=10;public static boolean dropAck=false;public static int reject=0;
  BluetoothDevice device;public BluetoothGattCallback cb;BluetoothGattService service;public boolean closed;
  public BluetoothGatt(BluetoothDevice d,BluetoothGattCallback cb){device=d;this.cb=cb;service=new BluetoothGattService(UUID.fromString("01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0"),0);service.addCharacteristic(new BluetoothGattCharacteristic(UUID.fromString("01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0"),12,16));}
  public BluetoothDevice getDevice(){return device;}public BluetoothGattService getService(UUID id){return service.id.equals(id)?service:null;}
  public boolean discoverServices(){new Handler(Looper.getMainLooper()).postDelayed(()->cb.onServicesDiscovered(this,0),10);return true;}
  public int writeCharacteristic(BluetoothGattCharacteristic c,byte[] b,int t){if(reject!=0){int s=reject;reject=0;return s;}if(closed)throw new AssertionError("write closed");writes.add(new Tx(SystemClock.elapsed,b.clone(),this));if(!dropAck)new Handler(Looper.getMainLooper()).postDelayed(()->cb.onCharacteristicWrite(this,c,0),ackDelay);return 0;}
  public boolean writeCharacteristic(BluetoothGattCharacteristic c){return writeCharacteristic(c,c.value,1)==0;}public void disconnect(){}public void close(){closed=true;}
  public void remoteDrop(){cb.onConnectionStateChange(this,19,0);}public void lateAck(){cb.onCharacteristicWrite(this,service.ch,0);}
}''',
"android/bluetooth/le/ScanCallback.java": '''package android.bluetooth.le;public abstract class ScanCallback {public void onScanResult(int t,ScanResult r){}public void onScanFailed(int e){}}''',
"android/bluetooth/le/ScanResult.java": '''package android.bluetooth.le;import android.bluetooth.*;public class ScanResult {public BluetoothDevice getDevice(){return BluetoothAdapter.DEVICE;}public ScanRecord getScanRecord(){return new ScanRecord();}}''',
"android/bluetooth/le/ScanRecord.java": '''package android.bluetooth.le;public class ScanRecord {public String getDeviceName(){return "RE_DISP";}}''',
"android/bluetooth/le/ScanFilter.java": '''package android.bluetooth.le;public class ScanFilter {public static class Builder {public Builder setDeviceName(String x){return this;}public Builder setDeviceAddress(String x){return this;}public ScanFilter build(){return new ScanFilter();}}}''',
"android/bluetooth/le/ScanSettings.java": '''package android.bluetooth.le;public class ScanSettings {public static class Builder {public Builder setScanMode(int x){return this;}public ScanSettings build(){return new ScanSettings();}}}''',
"android/bluetooth/le/BluetoothLeScanner.java": '''package android.bluetooth.le;import android.os.*;import java.util.*;public class BluetoothLeScanner {public static boolean advertise=true;public void startScan(List<ScanFilter> f,ScanSettings s,ScanCallback cb){if(advertise)new Handler(Looper.getMainLooper()).postDelayed(()->cb.onScanResult(1,new ScanResult()),10);}public void stopScan(ScanCallback cb){}}''',
"dev/bettertripperpod/ble/PodDisplayPreferences.java": '''package dev.bettertripperpod.ble;import android.content.*;import dev.bettertripperpod.core.display.*;public class PodDisplayPreferences {public PodDisplayPreferences(Context c){}public PodAppearancePreference getAppearance(){return PodAppearancePreference.DAY;}}''',
"dev/bettertripperpod/integration/PodEnvironment.java": '''package dev.bettertripperpod.integration;public class PodEnvironment {public static final PodEnvironment INSTANCE=new PodEnvironment();public String storageName(String n){return n;}public boolean isEmbedded(){return true;}}''',
"dev/bettertripperpod/diagnostics/RideDiagnostics.java": '''package dev.bettertripperpod.diagnostics;import android.content.*;import java.util.*;public class RideDiagnostics {public static final RideDiagnostics INSTANCE=new RideDiagnostics();public static List<String> events=new ArrayList<>();public void record(Context c,RideDiagnosticEvent e){events.add(e.describe());}}''',
"dev/bettertripperpod/ble/TransportAudit.java": '''package dev.bettertripperpod.ble;
import java.nio.file.*;import java.util.*;import android.app.*;import android.os.*;import android.bluetooth.*;import android.bluetooth.le.*;import kotlin.Unit;import dev.bettertripperpod.core.model.*;import dev.bettertripperpod.diagnostics.*;
public class TransportAudit {
  static final String PEER="23:45:67:89:AB:CD"; static PodBenchTransport t;static PodBenchTransport.State state;static int checks,token;
  static void check(boolean b,String s){checks++;if(!b)throw new AssertionError(s);}
  static void start()throws Exception {Handler.reset();PowerManager.reset();BluetoothGatt.writes.clear();BluetoothGatt.ackDelay=10;BluetoothGatt.dropAck=false;BluetoothGatt.reject=0;BluetoothLeScanner.advertise=true;RideDiagnostics.events.clear();Path dir=Path.of(System.getProperty("audit.dir"));Files.createDirectories(dir);Files.writeString(dir.resolve("bench-pod"),PEER);t=new PodBenchTransport(new Application(dir.toFile()),s->{state=s;return Unit.INSTANCE;},(p,m)->true,p->Unit.INSTANCE,(p,m)->true);t.startRemembered(1L,PEER,PEER,(p,m)->true,(p,m)->true);check(PowerManager.anyHeld(),"real setup holds a bounded wake lease");Handler.awake(2000);check(state.getPhase()==PodBenchTransport.Phase.READY,"setup reaches READY");check(!PowerManager.anyHeld(),"ready clock idle does not hold CPU");}
  static void stop(){t.stop("test end",PodBenchTransport.Phase.IDLE);check(!PowerManager.anyHeld(),"stop releases wake lease");}
  static void cue(Maneuver m,int distance){pair(m,Maneuver.LEFT,distance);}
  static void pair(Maneuver m,Maneuver following,int distance){long n=SystemClock.elapsedRealtime();int current=++token;t.setMirrorGuidance(1L,new Guidance(m,distance),n+30000,following,following==null?null:n+30000,()->token==current);}
  static List<BluetoothGatt.Tx> display(){return BluetoothGatt.writes.stream().filter(w->w.bytes()[0]==16).toList();}
  static long maxGap(List<BluetoothGatt.Tx> xs){long max=0;for(int i=1;i<xs.size();i++)max=Math.max(max,xs.get(i).at()-xs.get(i-1).at());return max;}
  public static void main(String[] args)throws Exception {
    start();cue(Maneuver.RIGHT,1099);for(int i=0;i<240;i++){Handler.awake(250);cue(Maneuver.RIGHT,1099-i%90);}Handler.awake(10);List<BluetoothGatt.Tx> a=display();check(a.size()>=30,"continuous identical encoded cues retain watchdog");check(maxGap(a)<=2010,"watchdog max gap <=2010ms");check(state.getPhase()==PodBenchTransport.Phase.READY,"stream stays ready");System.out.println("same-frame stream="+a.size()+" displays, maxGap="+maxGap(a));stop();
    start();BluetoothGatt.ackDelay=350;for(int i=0;i<500;i++){cue(i%2==0?Maneuver.LEFT:Maneuver.RIGHT,900-i);Handler.awake(20);}Handler.awake(600);a=display();check(a.size()>10,"busy stack continues display output");check(maxGap(a)<=550,"latest updates paced after slow ack");for(int i=1;i<a.size();i++)check(a.get(i).at()-a.get(i-1).at()>=550,"post-ack 200ms floor");check(state.getPhase()==PodBenchTransport.Phase.READY,"busy stream stays ready");System.out.println("20ms updates + 350ms ack="+a.size()+" displays, maxGap="+maxGap(a));stop();
    start();BluetoothGatt.ackDelay=600;pair(Maneuver.RIGHT,Maneuver.LEFT,80);Handler.awake(100);pair(Maneuver.LEFT,Maneuver.RIGHT,70);Handler.awake(100);pair(Maneuver.KEEP_RIGHT,Maneuver.EXIT_LEFT,60);Handler.awake(610);a=display();check(a.size()==2,"queued updates coalesce to one later frame");check(a.get(1).bytes()[2]==0x27&&a.get(1).bytes()[7]==0x2b,"queued replacement updates both selectors atomically");pair(Maneuver.KEEP_RIGHT,null,60);Handler.awake(800);a=display();check((a.get(a.size()-1).bytes()[7]&255)==255,"following withdrawal sends blank without dropping main");check(a.get(a.size()-1).bytes()[2]==0x27,"following withdrawal preserves current");System.out.println("queued main/following replacement and blank slot PASS");stop();
    start();BluetoothGatt.ackDelay=600;cue(Maneuver.RIGHT,80);Handler.awake(100);cue(Maneuver.LEFT,70);token++;Handler.awake(1000);check(display().size()==1,"superseded source snapshot cannot dispatch queued display");check(state.getPhase()==PodBenchTransport.Phase.READY,"withdrawal keeps link ready");System.out.println("source snapshot fence during pending write PASS");stop();
    start();cue(Maneuver.LEFT,80);Handler.awake(20);BluetoothGatt old=BluetoothDevice.latest;old.remoteDrop();Handler.awake(0);check(!PowerManager.anyHeld(),"disconnected retry wait releases wake lease");pair(Maneuver.RIGHT,Maneuver.EXIT_LEFT,70);check(!PowerManager.anyHeld(),"new source cue without physical link does not hold CPU");Handler.awake(2500);check(BluetoothDevice.latest!=old,"drop creates a fresh GATT");a=display();check(a.get(a.size()-1).bytes()[2]==0x15&&a.get(a.size()-1).bytes()[7]==0x2b,"reconnect sends newest current/following pair");int before=BluetoothGatt.writes.size();old.lateAck();Handler.awake(0);check(BluetoothGatt.writes.size()==before,"old GATT callback is ignored");check(state.getPhase()==PodBenchTransport.Phase.READY,"reconnect ready");System.out.println("remote disconnect/reconnect latest pair PASS");stop();
    start();BluetoothGatt.dropAck=true;cue(Maneuver.LEFT,80);Handler.awake(2501);check(state.getPhase()==PodBenchTransport.Phase.RETRY_WAIT,"missing callback enters recovery");check(RideDiagnostics.events.stream().anyMatch(x->x.contains("write callback timed out")),"timeout diagnosed");BluetoothGatt.dropAck=false;Handler.awake(2500);check(state.getPhase()==PodBenchTransport.Phase.READY,"timeout reconnect recovers");System.out.println("missing callback timeout/reconnect PASS");stop();
    start();cue(Maneuver.LEFT,80);Handler.awake(20);long clocks=BluetoothGatt.writes.stream().filter(w->w.bytes()[0]==0x50).count();check(t.requestClockSync(false),"clock request accepted");Handler.awake(6000);check(BluetoothGatt.writes.stream().filter(w->w.bytes()[0]==0x50).count()==clocks,"live clock cannot overwrite navigation");check(state.getClockSyncPending(),"clock stays deferred after display");System.out.println("clock requests cannot overwrite active display PASS");stop();
    start();t.onResume();check(t.handoffToBench(),"ready mirror can hand off to visible bench");BluetoothGatt.ackDelay=600;check(t.runSample(Maneuver.LEFT),"bench sample queued");Handler.awake(100);check(t.handoffToMirror(2L,PEER,(p,m)->true,(p,m)->true),"bench in-flight handoff retains link");long n=SystemClock.elapsedRealtime();t.setMirrorGuidance(2L,new Guidance(Maneuver.RIGHT,70),n+30000,Maneuver.EXIT_RIGHT,n+30000,()->true);Handler.awake(710);a=display();check(a.size()==2,"handoff has one bench and one fresh mirror display");check(a.get(1).bytes()[2]==0x15&&a.get(1).bytes()[7]==0x2c,"handoff uses new mirror pair");check(a.get(1).at()-a.get(0).at()>=800,"handoff retains 200ms pacing after pending ack");System.out.println("in-flight bench to live handoff PASS");stop();
    start();cue(Maneuver.RIGHT,80);Handler.awake(20);check(PowerManager.anyHeld(),"eligible Maps display holds CPU");Handler.sleep(6000);a=display();check(a.size()>=4&&maxGap(a)<=2000,"attempted suspend retains display watchdog cadence");t.setMirrorGuidance(1L,null,null,null,null,()->true);check(!PowerManager.anyHeld(),"withdrawal releases wake lease after completed write");int count=display().size();Handler.sleep(6000);check(display().size()==count,"withdrawn guidance cannot emit while idle asleep");System.out.println("active display wake lease and withdrawal PASS");stop();
    start();cue(Maneuver.RIGHT,80);Handler.awake(20);check(PowerManager.anyHeld(),"active display lock held before stalled owner");SystemClock.elapsed+=16000;SystemClock.uptime+=16000;check(!PowerManager.anyHeld(),"platform timeout releases even when owner cannot run");check(PowerManager.timeouts.stream().allMatch(x->x<=15000),"all platform timeouts bounded");System.out.println("stalled owner platform timeout fallback PASS");stop();
    start();cue(Maneuver.RIGHT,80);Handler.awake(20);BluetoothLeScanner.advertise=false;BluetoothDevice.latest.remoteDrop();Handler.awake(1000);check(state.getPhase()==PodBenchTransport.Phase.SCANNING,"retry enters bounded scan");check(!PowerManager.anyHeld(),"scan does not hold CPU");System.out.println("recovery scan has no permanent wake lease PASS");stop();
    System.out.println("TransportAudit checks="+checks);
  }
}''',
}
def main():
    for name, source in SOURCES.items():
        path = SRC / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source, encoding="utf-8")
    OUT.mkdir(parents=True, exist_ok=True)
    cp = os.pathsep.join(map(str, [
        OUT, ROOT / "app/build/tmp/kotlin-classes/debug", ROOT / "core/build/classes/kotlin/main",
        next(CACHE.rglob("kotlin-stdlib-2.3.0.jar")),
        next(CACHE.rglob("kotlinx-coroutines-core-jvm-1.10.2.jar")),
        SDK / "platforms/android-36/android.jar",
    ]))
    subprocess.run([str(JAVA / ("javac" + EXE)), "-cp", cp, "-d", str(OUT), *map(str, SRC.rglob("*.java"))], check=True)
    subprocess.run([str(JAVA / ("java" + EXE)), "-Daudit.dir=" + str(WORK / "data"), "-cp", cp,
                    "dev.bettertripperpod.ble.TransportAudit"], check=True)


if __name__ == "__main__":
    main()
