package com.weekweeks.app;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

/** Source wiring guards; real touch behavior is checked by DarkUiDeviceTest. */
public class DialogSurfaceStyleTest {
    private String source(String name) throws Exception {
        Path path = Path.of("src/main/java/com/weekweeks/app/" + name + ".java");
        if (!Files.exists(path)) path = Path.of("app").resolve(path);
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test public void preservesMaterialWrapperAndDoesNotOverrideTouchOrDismiss() throws Exception {
        String helper = source("DialogSurfaceStyle");
        assertTrue(helper.contains("background instanceof InsetDrawable"));
        assertTrue(helper.contains("inset.setDrawable(surface)"));
        assertTrue(helper.contains("surface.setBounds(bounds)"));
        assertFalse(helper.contains("setBackgroundDrawable("));
        assertFalse(helper.contains("setOnTouchListener("));
        assertFalse(helper.contains("setOnDismissListener("));
        assertFalse(helper.contains("setCanceledOnTouchOutside("));
    }

    @Test public void darkDialogsAndCourseSheetRespectTheirWindowSurfaces() throws Exception {
        String main = source("MainActivity");
        String reminder = source("ReminderStatusDialog");
        String settings = source("SettingsDialogStyle");
        String sheet = source("CourseBottomSheet");
        assertTrue(main.contains("DialogSurfaceStyle.apply(dialog,\n                    roundedSurface(DarkUiPalette.DIALOG_SURFACE"));
        assertTrue(sheet.contains("root.setBackground(layered)"));
        assertTrue(sheet.contains("window.setNavigationBarColor(sheetBg)"));
        assertTrue(sheet.contains("controller.setAppearanceLightNavigationBars(!dark)"));
        assertFalse(sheet.contains("getWindow().setBackgroundDrawable("));
        assertTrue(reminder.contains("style.apply(alert)"));
        assertTrue(settings.contains(".setBackgroundInsetStart(inset).setBackgroundInsetEnd(inset)"));
        assertFalse(settings.contains("setBackgroundDrawable("));
        assertFalse(main.contains("getWindow().setBackgroundDrawable(\n                    roundedSurface(DarkUiPalette.DIALOG_SURFACE"));
        assertFalse(reminder.contains("getWindow().setBackgroundDrawable("));
    }
}
