package com.weekweeks.app;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;

import androidx.appcompat.widget.AppCompatEditText;
import androidx.core.view.ViewCompat;

/** Rejects oversized timetable input without replacing the current draft. */
@SuppressLint("ViewConstructor") // Created by the import sheet with its inline error callback, never inflated.
class PasteImportField extends AppCompatEditText {
    private final Runnable onTooLong;
    private final int limit;

    PasteImportField(Context context, Runnable onTooLong) {
        this(context, TextTimetableParser.MAX_TEXT_CHARS, onTooLong);
    }

    PasteImportField(Context context, int limit, Runnable onTooLong) {
        super(context);
        this.limit = limit;
        this.onTooLong = onTooLong;
        setFilters(new InputFilter[]{(source, start, end, dest, dstart, dend) -> {
            int retained = dest.length() - (dend - dstart);
            if (end == start || BoundedPaste.fits(retained, end - start, limit)) return null;
            onTooLong.run();
            // Returning an empty string here would DELETE any selected part of the draft.
            return dest.subSequence(dstart, dend);
        }});
        // Paste menus are intercepted below, and receive-content also covers text drag/drop.
        ViewCompat.setOnReceiveContentListener(this, new String[]{"text/*"},
                (view, payload) -> insertClip(payload.getClip(), false) ? null : payload);
    }

    @Override public boolean onTextContextMenuItem(int id) {
        if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
            pasteClipboard(false);
            return true;
        }
        return super.onTextContextMenuItem(id);
    }

    void pasteClipboard(boolean replaceAll) {
        ClipboardManager clipboard = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
        if (clip != null) insertClip(clip, replaceAll);
    }

    /** A rejected text payload is consumed so that the platform cannot insert it piecemeal. */
    private boolean insertClip(ClipData clip, boolean replaceAll) {
        Editable draft = getText();
        if (draft == null) return false;
        int start = 0, end = draft.length();
        if (!replaceAll) {
            int a = getSelectionStart(), b = getSelectionEnd();
            start = a < 0 || b < 0 ? end : Math.min(a, b);
            if (a >= 0 && b >= 0) end = Math.max(a, b);
        }
        int retained = draft.length() - (end - start);
        // Only paste text; file/URI import is handled by the separate document picker.
        String value = BoundedPaste.join(retained, clip.getItemCount(), i -> clip.getItemAt(i).getText(), limit);
        if (value == null) {
            onTooLong.run();
            return true;
        }
        if (value.isEmpty()) return false;
        draft.replace(start, end, value);
        setSelection(Math.min(start + value.length(), draft.length()));
        return true;
    }
}
