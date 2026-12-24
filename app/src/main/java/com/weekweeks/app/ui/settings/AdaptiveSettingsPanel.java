package com.weekweeks.app.ui.settings;

import android.content.Context;
import android.widget.LinearLayout;

/** A content-sized settings card bounded by the current, inset-safe window. */
public final class AdaptiveSettingsPanel extends LinearLayout {
    public AdaptiveSettingsPanel(Context context) {
        super(context);
        setOrientation(VERTICAL);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int availableWidth = MeasureSpec.getSize(widthMeasureSpec);
        int availableHeight = MeasureSpec.getSize(heightMeasureSpec);
        int maxWidth = Math.round(430 * getResources().getDisplayMetrics().density);
        int width = SettingsPanelBounds.width(availableWidth, maxWidth);
        int height = SettingsPanelBounds.height(availableHeight);
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST));
    }
}
