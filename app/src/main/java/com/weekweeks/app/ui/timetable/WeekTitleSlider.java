package com.weekweeks.app.ui.timetable;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.weekweeks.app.ui.SwipeRelease;

/** Clips the current and adjacent title to the original space between the two arrows. */
@android.annotation.SuppressLint("ViewConstructor")
public final class WeekTitleSlider extends FrameLayout {
    public interface Weeks {
        /** Null at a calendar boundary. Direction +1 advances one week. */
        CharSequence preview(int direction);
        void step(int direction);
    }

    private final TextView title, adjacent;
    private final Weeks weeks;
    private final float density;
    private int direction;
    private ValueAnimator settling;

    public WeekTitleSlider(TextView title, TextView adjacent, Weeks weeks) {
        super(title.getContext());
        this.title = title;
        this.adjacent = adjacent;
        this.weeks = weeks;
        density = getResources().getDisplayMetrics().density;
        adjacent.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        adjacent.setVisibility(INVISIBLE);
        addView(title, new LayoutParams(-1, -1));
        addView(adjacent, new LayoutParams(-1, -1));
    }

    public void drag(float dx) {
        int width = getWidth();
        if (width == 0) return;
        int next = dx < 0f ? 1 : -1;
        if (direction != next) {
            direction = next;
            CharSequence label = weeks.preview(direction);
            adjacent.setText(label);
            adjacent.setVisibility(label == null ? INVISIBLE : VISIBLE);
        }
        float limit = adjacent.getVisibility() == VISIBLE ? width : width * .1f;
        position(Math.max(-limit, Math.min(limit, dx)));
    }

    private void position(float offset) {
        title.setTranslationX(offset);
        adjacent.setTranslationX(offset + direction * getWidth());
    }

    public void release(float velocity, float minVelocity, float minDistance, boolean animate) {
        float dx = title.getTranslationX();
        float threshold = Math.max(32 * density, Math.min(72 * density, getWidth() * .25f));
        if (adjacent.getVisibility() == VISIBLE
                && SwipeRelease.commits(dx, velocity, threshold, minVelocity, minDistance)) {
            // Commit immediately, then slide the old text out. Rapid swipes start from the new week.
            CharSequence old = title.getText();
            weeks.step(direction);
            adjacent.setText(old);
            dx += direction * getWidth();
            direction = -direction;
        }
        if (!animate || Math.abs(dx) < 1f || getWidth() == 0) {
            reset();
            return;
        }
        position(dx);
        settling = ValueAnimator.ofFloat(dx, 0f);
        settling.setDuration(105 + Math.round(95 * Math.abs(dx) / getWidth()));
        settling.setInterpolator(new DecelerateInterpolator(1.5f));
        settling.addUpdateListener(a -> position((Float) a.getAnimatedValue()));
        settling.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (settling == animation) {
                    settling = null;
                    reset();
                }
            }
        });
        settling.start();
    }

    public void reset() {
        if (settling != null) {
            settling.cancel();
            settling = null;
        }
        direction = 0;
        title.setTranslationX(0f);
        adjacent.setTranslationX(0f);
        adjacent.setVisibility(INVISIBLE);
    }
}
