package dev.bettertripperpod.bridge;

/** Copy the current cue first; optional following-cue failures cannot withdraw it. */
final class NativeStepPair<T> {
    interface Reader<T> {
        T copy(Object step) throws Exception;
        Object following(Object current) throws Exception;
    }

    final T current, following;
    final boolean followingUnreadable;

    private NativeStepPair(T current, T following, boolean followingUnreadable) {
        this.current = current;
        this.following = following;
        this.followingUnreadable = followingUnreadable;
    }

    static <T> NativeStepPair<T> read(Object current, Reader<T> reader) throws Exception {
        if (current == null) return new NativeStepPair<>(null, null, false);
        // A failed current copy still invalidates the entire publication. Never
        // substitute a previous current cue or promote the following cue.
        T first = reader.copy(current);
        try {
            Object next = reader.following(current);
            return new NativeStepPair<>(first, next == null ? null : reader.copy(next), false);
        } catch (Exception | LinkageError unreadable) {
            return new NativeStepPair<>(first, null, true);
        }
    }
}
