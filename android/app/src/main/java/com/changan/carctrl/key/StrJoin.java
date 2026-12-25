package com.changan.carctrl.key;

/** 分隔符拼接（等价 String.join，兼容 API 26 以下）。 */
final class StrJoin {
    private StrJoin() {}

    static String of(String sep, CharSequence... parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(sep);
            if (parts[i] != null) sb.append(parts[i]);
        }
        return sb.toString();
    }
}
