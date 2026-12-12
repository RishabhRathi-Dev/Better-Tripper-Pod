package dev.bettertripperpod.bridge;

/** Failure-injection tests for the production current/following extraction boundary. */
public final class NativeStepPairTest {
    static int assertions;
    static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }

    static final class Step {
        final String cue;
        Step next;
        Step(String cue) { this.cue = cue; }
    }

    static final class Reader implements NativeStepPair.Reader<String> {
        final Step current;
        Throwable currentFailure, followingFailure, lookupFailure;
        int copies, lookups;
        Reader(Step current) { this.current = current; }
        static void fail(Throwable failure) throws Exception {
            if (failure instanceof Exception) throw (Exception) failure;
            if (failure instanceof Error) throw (Error) failure;
        }
        @Override public String copy(Object value) throws Exception {
            copies++;
            fail(value == current ? currentFailure : followingFailure);
            return ((Step) value).cue;
        }
        @Override public Object following(Object value) throws Exception {
            lookups++;
            fail(lookupFailure);
            return ((Step) value).next;
        }
    }

    public static void main(String[] args) throws Exception {
        Step left = new Step("left"), right = new Step("right");
        left.next = right;
        Reader reader = new Reader(left);
        NativeStepPair<String> pair = NativeStepPair.read(left, reader);
        check("left".equals(pair.current) && "right".equals(pair.following), "both cues from this observation");
        check(!pair.followingUnreadable && reader.copies == 2 && reader.lookups == 1, "one copy per cue");

        for (Throwable failure : new Throwable[]{new ReflectiveOperationException("missing metadata"),
                new IllegalArgumentException("unknown resource"), new NoClassDefFoundError("mapper unavailable")}) {
            reader = new Reader(left); reader.followingFailure = failure;
            pair = NativeStepPair.read(left, reader);
            check("left".equals(pair.current), "following copy failure preserves current");
            check(pair.following == null && pair.followingUnreadable, "following failure clears only secondary");
        }
        reader = new Reader(left); reader.lookupFailure = new NoSuchFieldException("following field");
        pair = NativeStepPair.read(left, reader);
        check("left".equals(pair.current) && pair.following == null && pair.followingUnreadable,
            "following lookup failure is isolated too");

        left.next = null;
        reader = new Reader(left);
        pair = NativeStepPair.read(left, reader);
        check("left".equals(pair.current) && pair.following == null && !pair.followingUnreadable,
            "last leg has a current cue and absent following");
        check(reader.copies == 1, "absent following never reaches mapper");

        reader = new Reader(left);
        pair = NativeStepPair.read(null, reader);
        check(pair.current == null && pair.following == null && !pair.followingUnreadable,
            "absent current cannot promote following or reuse an older pair");
        check(reader.copies == 0 && reader.lookups == 0, "absent current does not invoke mapper");

        for (Throwable failure : new Throwable[]{new ReflectiveOperationException("current metadata"),
                new NoClassDefFoundError("current mapper")}) {
            reader = new Reader(left); reader.currentFailure = failure;
            Throwable caught = null;
            try { NativeStepPair.read(left, reader); } catch (Exception | LinkageError unavailable) { caught = unavailable; }
            check(caught == failure && reader.lookups == 0, "current failure propagates unchanged without reading following");
        }
        System.out.println("NativeStepPair: " + assertions + " assertions passed");
    }
}
