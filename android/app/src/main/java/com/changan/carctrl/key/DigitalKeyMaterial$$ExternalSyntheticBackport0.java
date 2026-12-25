package com.changan.carctrl.key;

/* compiled from: D8$$SyntheticClass */
/* loaded from: C:\Users\Administrator\WorkBuddy\2026-12-15-10-30-09\work\restore\v184_dex\classes.dex */
public final /* synthetic */ class DigitalKeyMaterial$$ExternalSyntheticBackport0 {
    public static /* synthetic */ String m(CharSequence charSequence, CharSequence[] charSequenceArr) {
        if (charSequence == null) {
            throw new NullPointerException("delimiter");
        }
        StringBuilder sb = new StringBuilder();
        if (charSequenceArr.length > 0) {
            sb.append(charSequenceArr[0]);
            for (int i = 1; i < charSequenceArr.length; i++) {
                sb.append(charSequence);
                sb.append(charSequenceArr[i]);
            }
        }
        return sb.toString();
    }
}
