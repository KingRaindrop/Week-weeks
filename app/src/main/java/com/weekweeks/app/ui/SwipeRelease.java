package com.weekweeks.app.ui;

/** Shared release policy for page drags and the week title. All distances are pixels. */
public final class SwipeRelease {
    private SwipeRelease() { }

    public static boolean commits(float offset, float velocity, float distanceThreshold,
                                  float minFlingVelocity, float minFlingDistance) {
        if (offset == 0f) return false;
        boolean fling = velocity != 0f && Math.abs(velocity) >= minFlingVelocity;
        if (fling && (offset < 0f) != (velocity < 0f)) return false;
        float distance = Math.abs(offset);
        return distance >= distanceThreshold || (fling && distance >= minFlingDistance);
    }
}
