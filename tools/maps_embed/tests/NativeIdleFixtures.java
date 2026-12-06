import dev.bettertripperpod.bridge.NativeIdleBootstrapTest.Fixture;
import java.util.concurrent.Executor;

/** Default-package names and nonpublic fields exercise only the pinned cached read seam. */
public final class NativeIdleFixtures implements Fixture {
    private final jsr application;
    public NativeIdleFixtures(Executor executor) {
        application = new jsr(new byii(new jqj(new byja(new bcpt(executor)))));
    }
    public Object app() { return application; }
    private byja provider() { return (byja) ((jqj) application.d.a).aG; }
    public Object state() { return ((bcpt) provider().c).a; }
    public void mode(int managerMode, int stateMode, boolean guided, boolean free) {
        bcpt manager = (bcpt) provider().c;
        manager.c = managerMode;
        manager.a = new bcpd(stateMode, guided ? new Object() : null, free ? new Object() : null);
    }
    public void sentinel() { provider().c = new Object(); }
    public void replaceManager(Executor executor) { provider().c = new bcpt(executor); }
    public void replaceProvider() { ((jqj) application.d.a).aG = new byja(provider().c); }
    public void componentAbsent() { application.d.a = null; }
}
class jsr { final byii d; jsr(byii value) { d = value; } }
class byii {
    volatile Object a;
    byii(Object value) { a = value; }
    public Object Hj() { throw new AssertionError("Component initialization forbidden"); }
}
class jqj { Object aG; jqj(Object value) { aG = value; } }
class byja {
    volatile Object c;
    byja(Object value) { c = value; }
    public Object b() { throw new AssertionError("Provider initialization forbidden"); }
}
class bcpt {
    final Executor d;
    volatile int c = 1;
    volatile bcpd a = new bcpd(1, null, null);
    bcpt(Executor executor) { d = executor; }
}
class bcpd {
    final int c;
    final Object a, b;
    bcpd(int mode, Object guided, Object free) { c = mode; a = guided; b = free; }
}
