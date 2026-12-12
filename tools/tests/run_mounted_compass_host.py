"""Audit production MountedCompassSource bytecode with deterministic Android sensor fakes.
No Android device, Bluetooth, GPS or physical heading accuracy is exercised.
Run after compiling the debug app/core classes; platform classes alone are replaced.
"""
from pathlib import Path
import os
import subprocess

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / ".tooling/mounted-compass-host-tests"
SRC = WORK / "src"
OUT = WORK / "classes"
JAVA = Path(os.environ.get("JAVA_HOME", ROOT / ".tooling/jdk17/jdk-17.0.21.1+2")) / "bin"
CACHE = Path(os.environ.get("GRADLE_USER_HOME", ROOT / ".tooling/gradle-user")) / "caches/modules-2/files-2.1"
SDK = Path(os.environ.get("ANDROID_HOME", ROOT / ".tooling/android-sdk"))
EXE = ".exe" if os.name == "nt" else ""

SOURCES = {
"android/os/SystemClock.java": '''package android.os;
public class SystemClock { public static long now=1000; public static long elapsedRealtime(){return now;} }
''',
"android/os/Looper.java": '''package android.os;
public class Looper {static final Looper MAIN=new Looper();public static Looper getMainLooper(){return MAIN;}}
''',
"android/os/Handler.java": '''package android.os; import java.util.*;
public class Handler {
  static class Task {long at,order;Runnable run;Task(long at,long order,Runnable run){this.at=at;this.order=order;this.run=run;}}
  static final List<Task> tasks=new ArrayList<>();static long order;
  public Handler(Looper ignored){}
  public boolean postDelayed(Runnable run,long delay){tasks.add(new Task(SystemClock.now+delay,order++,run));return true;}
  public void removeCallbacks(Runnable run){tasks.removeIf(task->task.run==run);}
  public static void advance(long duration){long end=SystemClock.now+duration;int count=0;while(true){
    Task next=tasks.stream().min(Comparator.<Task>comparingLong(task->task.at).thenComparingLong(task->task.order)).orElse(null);
    if(next==null||next.at>end)break;if(++count>1000)throw new AssertionError("unbounded sensor timer loop");
    tasks.remove(next);SystemClock.now=next.at;next.run.run();}SystemClock.now=end;}
  public static void reset(){tasks.clear();SystemClock.now=1000;order=0;}
}
''',
"android/content/Context.java": '''package android.content; import android.hardware.SensorManager;
public class Context {public final SensorManager manager=new SensorManager();
  public Context getApplicationContext(){return this;}
  public <T>T getSystemService(Class<T> type){return type==SensorManager.class?type.cast(manager):null;}}
''',
"android/hardware/Sensor.java": '''package android.hardware;
public class Sensor {public static final int TYPE_ACCELEROMETER=1,TYPE_MAGNETIC_FIELD=2,TYPE_ROTATION_VECTOR=11,
  TYPE_GEOMAGNETIC_ROTATION_VECTOR=20,TYPE_GAME_ROTATION_VECTOR=15;
  private final int type;public Sensor(int type){this.type=type;}public int getType(){return type;}}
''',
"android/hardware/SensorEvent.java": '''package android.hardware;
public class SensorEvent {public Sensor sensor;public float[] values;public long timestamp;public int accuracy;
  public SensorEvent(Sensor sensor,int accuracy,long timestamp,float[] values){this.sensor=sensor;this.accuracy=accuracy;this.timestamp=timestamp;this.values=values;}}
''',
"android/hardware/SensorEventListener.java": '''package android.hardware;
public interface SensorEventListener {void onAccuracyChanged(Sensor sensor,int accuracy);void onSensorChanged(SensorEvent event);}
''',
"android/hardware/SensorManager.java": '''package android.hardware;
import android.os.*;import java.util.*;
public class SensorManager {
  public static final int SENSOR_STATUS_UNRELIABLE=0,SENSOR_STATUS_ACCURACY_LOW=1,SENSOR_STATUS_ACCURACY_MEDIUM=2,SENSOR_STATUS_ACCURACY_HIGH=3;
  private final Map<Integer,Sensor> sensors=new HashMap<>();private final List<Registration> registrations=new ArrayList<>();
  public final List<Integer> requested=new ArrayList<>();public int registrationCount;
  public static class Registration {public final SensorEventListener listener;public final Sensor sensor;Integer accuracy;
    Registration(SensorEventListener listener,Sensor sensor){this.listener=listener;this.sensor=sensor;}}
  public SensorManager(){setSensors(11,20,2,1);}
  public void setSensors(int... types){sensors.clear();for(int type:types)sensors.put(type,new Sensor(type));}
  public Sensor getDefaultSensor(int type){requested.add(type);return sensors.get(type);}
  public boolean registerListener(SensorEventListener listener,Sensor sensor,int period,Handler handler){
    if(period!=200000)throw new AssertionError("unexpected sampling period");registrationCount++;
    registrations.add(new Registration(listener,sensor));return true;}
  public void unregisterListener(SensorEventListener listener){registrations.removeIf(row->row.listener==listener);}
  public Set<Integer> activeTypes(){Set<Integer> types=new HashSet<>();for(Registration row:registrations)types.add(row.sensor.getType());return types;}
  public Registration first(){return registrations.get(0);}
  public void emit(int type,int accuracy,float... values){emitAt(type,accuracy,SystemClock.now,values);}
  public void emitAt(int type,int accuracy,long observed,float... values){for(Registration row:new ArrayList<>(registrations))if(row.sensor.getType()==type){
    if(row.accuracy==null||row.accuracy!=accuracy){row.accuracy=accuracy;row.listener.onAccuracyChanged(row.sensor,accuracy);}
    row.listener.onSensorChanged(new SensorEvent(row.sensor,accuracy,observed*1000000,values));}}
  // Android's documented quaternion-to-device/world rotation matrix, not fabricated headings.
  public static void getRotationMatrixFromVector(float[] r,float[] v){float x=v[0],y=v[1],z=v[2],w=v[3];
    r[0]=1-2*y*y-2*z*z;r[1]=2*x*y-2*z*w;r[2]=2*x*z+2*y*w;
    r[3]=2*x*y+2*z*w;r[4]=1-2*x*x-2*z*z;r[5]=2*y*z-2*x*w;
    r[6]=2*x*z-2*y*w;r[7]=2*y*z+2*x*w;r[8]=1-2*x*x-2*y*y;}
}
''',
"dev/bettertripperpod/route/MountedCompassAudit.java": '''package dev.bettertripperpod.route;
import android.content.Context;import android.hardware.*;import android.os.*;import java.util.*;
import dev.bettertripperpod.core.display.*;import kotlin.Unit;
public final class MountedCompassAudit {
  static int checks;static Context context;static MountedCompassSource source;static final List<MountOrientation> samples=new ArrayList<>();
  static final List<CompassFailure> failures=new ArrayList<>();
  static void check(boolean result,String label){checks++;if(!result)throw new AssertionError(label);}
  static void begin(int basis,int... available){Handler.reset();samples.clear();failures.clear();context=new Context();context.manager.setSensors(available);
    source=new MountedCompassSource(context);check(source.start(basis,(sample,failure)->{if(sample!=null)samples.add(sample);if(failure!=null)failures.add(failure);return Unit.INSTANCE;})==null,"source registers");}
  static Set<Integer> types(int... values){Set<Integer> set=new HashSet<>();for(int value:values)set.add(value);return set;}
  static CompassFailure lastFailure(){return failures.isEmpty()?null:failures.get(failures.size()-1);}
  static void stop(){source.stop();int count=failures.size();int registered=context.manager.registrationCount;Handler.advance(20000);
    check(context.manager.activeTypes().isEmpty(),"stop unregisters every sensor");check(failures.size()==count,"stop cancels delayed callbacks");
    check(context.manager.registrationCount==registered,"stop cannot register a fallback later");}
  public static void main(String[] args){
    begin(1,11,20,2,1);SensorManager.Registration old=context.manager.first();
    Handler.advance(1999);check(context.manager.activeTypes().equals(types(11)),"first-sample grace is bounded without early fallback");
    Handler.advance(1);check(context.manager.activeTypes().equals(types(20)),"silent rotation backend falls back");
    check(lastFailure()==CompassFailure.WAITING_FOR_FIX&&samples.isEmpty(),"fallback withdraws old heading and waits for new evidence");
    old.listener.onSensorChanged(new SensorEvent(old.sensor,3,SystemClock.now*1000000,new float[]{0,0,0,1,0.05f}));
    check(samples.isEmpty(),"late prior backend cannot produce a sample");
    Handler.advance(2000);check(context.manager.activeTypes().equals(types(2,1)),"second silent backend falls back to checked raw pair");
    context.manager.emit(1,3,0,0,9.81f);context.manager.emit(2,3,30,0,40);
    check(samples.size()==1,"fallback waits for both fresh raw components");
    MountOrientation sample=samples.get(0);check(Math.abs(sample.getAzimuthDegrees())<0.001,"landscape basis survives backend fallback");
    check(sample.getAccuracyEvidence()==MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS&&sample.getAccuracyDegrees()==null,"raw fallback does not invent angular accuracy");
    check(sample.qualityAt(SystemClock.now)==BearingQuality.RELIABLE,"fresh checked fallback is eligible");
    Handler.advance(2000);check(lastFailure()==CompassFailure.ORIENTATION_UNAVAILABLE&&context.manager.activeTypes().isEmpty(),"exhausted silent backends terminate with retry indication");stop();
    System.out.println("silent backend chain, fixed landscape basis, stale callback and exhaustion PASS");

    begin(0,11,20);context.manager.emit(11,1,0,0,0,1);
    check(context.manager.activeTypes().equals(types(20)),"unsupported heading format falls back even with non-high status");
    context.manager.emit(20,3,0,0,0,1,0.05f);check(samples.size()==1,"replacement needs its own reliable sample");stop();
    System.out.println("missing capability does not strand format fallback behind status gate PASS");

    begin(0,11,20);for(int i=0;i<5;i++){context.manager.emit(11,1,0,0,0,1,0.05f);Handler.advance(1000);}
    check(context.manager.activeTypes().equals(types(11))&&samples.isEmpty(),"ongoing inaccurate events are rejected without bypassing quality through fallback");
    check(lastFailure()==CompassFailure.MAGNETIC_INTERFERENCE,"inaccuracy remains diagnosable");
    context.manager.emit(11,3,0,0,0,1,0.05f);check(samples.size()==1,"quality recovery resumes current backend");stop();
    System.out.println("low accuracy stays rejected; high accuracy recovers PASS");

    begin(0,2,1);context.manager.emit(1,3,0,0,9.81f);Handler.advance(1000);context.manager.emit(1,3,0,0,9.81f);Handler.advance(1000);
    check(samples.isEmpty()&&lastFailure()==CompassFailure.ORIENTATION_UNAVAILABLE,"one live raw sensor cannot conceal a silent partner");stop();
    begin(0,11,20);context.manager.emitAt(11,3,SystemClock.now-2000,0,0,0,1,0.05f);
    check(samples.isEmpty()&&lastFailure()==CompassFailure.STALE_FIX,"arrival of old evidence never refreshes its age");stop();
    begin(0,11,20);old=context.manager.first();source.stop();
    old.listener.onSensorChanged(new SensorEvent(old.sensor,3,SystemClock.now*1000000,new float[]{0,0,0,1,0.05f}));
    check(samples.isEmpty(),"stop invalidates queued sensor callbacks");stop();
    check(!context.manager.requested.contains(15),"source never requests drifting game rotation or GPS");
    System.out.println("partial raw pair, stale evidence and cancellation PASS");
    System.out.println("MountedCompassAudit checks="+checks);
  }
}
''',
}


def main():
    for name, source in SOURCES.items():
        path = SRC / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source, encoding="utf-8")
    OUT.mkdir(parents=True, exist_ok=True)
    cp = os.pathsep.join(map(str, [OUT, ROOT / "app/build/tmp/kotlin-classes/debug",
        ROOT / "core/build/classes/kotlin/main", next(CACHE.rglob("kotlin-stdlib-2.3.0.jar")),
        SDK / "platforms/android-36/android.jar"]))
    subprocess.run([str(JAVA / ("javac" + EXE)), "-cp", cp, "-d", str(OUT), *map(str, SRC.rglob("*.java"))], check=True)
    subprocess.run([str(JAVA / ("java" + EXE)), "-cp", cp, "dev.bettertripperpod.route.MountedCompassAudit"], check=True)


if __name__ == "__main__":
    main()
