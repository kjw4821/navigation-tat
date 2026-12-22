package com.tatmobile.viewer;

/** Conservative allowlist for removable storage states before a forced USB claim. */
public final class UsbSafety {
    private UsbSafety() {}

    // Android's Environment.MEDIA_* state values. Unknown future states are blocked.
    public static boolean canDetachRemovableVolume(String state) {
        return "unmounted".equals(state) || "removed".equals(state)
            || "nofs".equals(state) || "unmountable".equals(state);
    }

    public static boolean mayForceClaim(boolean confirmed, boolean stateCheckPassed,
                                        boolean cancelled) {
        return confirmed && stateCheckPassed && !cancelled;
    }
}
