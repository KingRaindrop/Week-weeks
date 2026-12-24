package com.weekweeks.app.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class SwipeReleaseTest {
    @Test public void aSlowDragMustReachTheThresholdInEitherDirection() {
        for (int sign : new int[]{-1, 1}) {
            assertFalse(SwipeRelease.commits(47 * sign, 0, 48, 420, 24));
            assertTrue(SwipeRelease.commits(48 * sign, 0, 48, 420, 24));
        }
    }

    @Test public void quickWeekFlickStillRequiresPurposefulTravel() {
        assertFalse(SwipeRelease.commits(0, 1400, 60, 420, 24));
        assertFalse(SwipeRelease.commits(16, 1400, 60, 420, 24));
        assertTrue(SwipeRelease.commits(-24, -420, 60, 420, 24));
        assertTrue(SwipeRelease.commits(24, 420, 60, 420, 24));
    }

    @Test public void pullingBackQuicklyCancelsEvenAfterCrossingTheThreshold() {
        assertFalse(SwipeRelease.commits(-70, 680, 60, 420, 24));
        assertFalse(SwipeRelease.commits(70, -680, 60, 420, 24));
        assertTrue(SwipeRelease.commits(-70, 20, 60, 420, 24));
    }
}
