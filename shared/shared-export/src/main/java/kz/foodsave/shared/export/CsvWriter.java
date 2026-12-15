package kz.foodsave.shared.export;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Минимальный RFC-4180 CSV-сериализатор (UTF-8, BOM для Excel). */
public final class CsvWriter {

    private CsvWriter() {}

    public static byte[] toBytes(List<String> header, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        // UTF-8 BOM — чтобы Excel корректно открыл кириллицу
        sb.append('﻿');
        writeRow(sb, header);
        for (List<String> row : rows) {
            writeRow(sb, row);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void writeRow(StringBuilder sb, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(escape(cells.get(i)));
        }
        sb.append("\r\n");
    }

    private static String escape(String v) {
        if (v == null) return "";
        boolean needQuote = v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r");
        String s = v.replace("\"", "\"\"");
        return needQuote ? "\"" + s + "\"" : s;
    }
}
