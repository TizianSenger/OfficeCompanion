package de.officecompanion.stage;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.llm.ToolSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Werkzeug {@code show_on_stage}: Das Modell legt Daten als Diagramm, Tabelle oder beides auf die Bühne.
 * Die Angaben werden geprüft und begrenzt, damit die Anzeige nicht überläuft.
 */
public final class StageTool {

    public static final String NAME = "show_on_stage";
    static final int MAX_COLUMNS = 8;
    static final int MAX_ROWS = 40;
    static final int MAX_TEXT = 60;
    private static final Set<String> DISPLAYS = Set.of("chart", "table", "both");
    private static final Set<String> CHARTS = Set.of("bar", "line", "pie");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Ergänzung zum Systemprompt: zeigen, ohne dass jemand darum bittet. */
    public static final String HINT = "\nNext to you is a screen (the stage). Whenever your answer contains numbers, "
            + "comparisons, rankings, schedules, steps, prices, statistics or a list of several items, also call "
            + NAME + " with that data – without being asked. Use a chart for trends and comparisons, a table for "
            + "details, or both. Then keep the spoken answer short and do not read every number aloud – mention that "
            + "it is on the screen. Weather is shown on the screen automatically by get_weather.";

    private StageTool() {
    }

    public static ToolSpec spec() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("title", Map.of("type", "string", "description", "Short title, e.g. 'Population of the largest cities'"));
        props.put("display", Map.of("type", "string", "enum", List.of("chart", "table", "both"),
                "description", "chart, table or both"));
        props.put("chart", Map.of("type", "string", "enum", List.of("bar", "line", "pie"),
                "description", "bar for comparisons, line for change over time, pie for parts of a whole"));
        props.put("columns", Map.of("type", "array", "items", Map.of("type", "string"),
                "description", "Column headers. The first column holds the labels, e.g. ['City', 'Population (millions)']"));
        props.put("rows", Map.of("type", "array", "items", Map.of("type", "array", "items", Map.of("type", "string")),
                "description", "One array per row, same order as columns; numbers without units, e.g. [['Tokyo', '37.4']]"));
        props.put("unit", Map.of("type", "string", "description", "Unit of the numbers, e.g. '°C', 'EUR', '%' (optional)"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("title", "columns", "rows"));
        return new ToolSpec(NAME, "Shows data on the screen next to you as a chart, a table or both. Use it on your own "
                + "whenever numbers, comparisons or lists come up.", schema);
    }

    /** Prüft die Angaben des Modells; wirft IllegalArgumentException mit einer Erklärung für das Modell. */
    public static StageCard.Data parse(Map<String, Object> args) {
        String title = text(args.get("title"));
        if (title.isBlank()) {
            throw new IllegalArgumentException("A title is required.");
        }
        List<String> columns = new ArrayList<>();
        for (Object c : list(args.get("columns"))) {
            columns.add(text(c));
        }
        if (columns.isEmpty() || columns.size() > MAX_COLUMNS) {
            throw new IllegalArgumentException("Give between 1 and " + MAX_COLUMNS + " columns.");
        }
        List<List<Object>> rows = new ArrayList<>();
        for (Object r : list(args.get("rows"))) {
            List<Object> cells = new ArrayList<>();
            List<?> raw = row(r, columns);
            for (int i = 0; i < columns.size(); i++) {
                cells.add(i < raw.size() ? cell(raw.get(i), i) : "");
            }
            rows.add(cells);
            if (rows.size() == MAX_ROWS) {
                break;
            }
        }
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Give at least one row.");
        }
        List<String> numeric = new ArrayList<>();
        for (int i = 1; i < columns.size(); i++) {
            final int col = i;
            if (rows.stream().allMatch(row -> row.get(col) instanceof Number || "".equals(row.get(col)))
                    && rows.stream().anyMatch(row -> row.get(col) instanceof Number)) {
                numeric.add(columns.get(i));
            }
        }
        String chart = text(args.get("chart")).toLowerCase();
        if (!CHARTS.contains(chart)) {
            chart = "bar";
        }
        String display = text(args.get("display")).toLowerCase();
        if (!DISPLAYS.contains(display)) {
            display = numeric.isEmpty() ? "table" : "both";
        }
        if (numeric.isEmpty()) {
            display = "table"; // nichts zu zeichnen
        }
        if ("pie".equals(chart) && numeric.size() > 1) {
            numeric = List.of(numeric.getFirst()); // ein Kreis = eine Größe
        }
        return new StageCard.Data(cut(title), null, display, chart, cut(text(args.get("unit"))), columns, rows, numeric, null);
    }

    /** Liste aus dem Argument – auch wenn das Modell sie als JSON-Text schickt. */
    private static List<?> list(Object value) {
        if (value instanceof List<?> l) {
            return l;
        }
        if (value instanceof String s && s.strip().startsWith("[")) {
            try {
                return JSON.readValue(s, new TypeReference<List<Object>>() { });
            } catch (Exception e) {
                throw new IllegalArgumentException("Could not read the list: " + s);
            }
        }
        return List.of();
    }

    /**
     * Eine Zeile in Spaltenreihenfolge. Neben der verlangten Liste kommen von manchen Modellen auch Objekte
     * ({"City": "Berlin", "Population": 3.85}) oder Text ("Berlin, 3.85") – beides wird ebenfalls gelesen.
     */
    private static List<?> row(Object value, List<String> columns) {
        if (value instanceof Map<?, ?> map) {
            List<Object> cells = new ArrayList<>();
            List<Object> byOrder = new ArrayList<>(map.values());
            for (int i = 0; i < columns.size(); i++) {
                Object hit = null;
                for (var e : map.entrySet()) {
                    if (String.valueOf(e.getKey()).equalsIgnoreCase(columns.get(i))) {
                        hit = e.getValue();
                    }
                }
                cells.add(hit != null ? hit : i < byOrder.size() ? byOrder.get(i) : "");
            }
            return cells;
        }
        if (value instanceof String s && !s.strip().startsWith("[")) {
            // "Berlin | 3.85", "Berlin; 3.85", "Berlin, 3.85" (Komma mit Leerzeichen – kein Dezimalkomma), "Berlin: 3.85"
            for (String separator : new String[] {"\\s*[|;]\\s*", ",\\s+", ":\\s*"}) {
                String[] parts = s.strip().split(separator);
                if (parts.length == columns.size()) {
                    return List.of((Object[]) parts);
                }
            }
            return List.of(s);
        }
        return list(value);
    }

    /** Zahlen (auch "12.5", "1,234", "29,2", "45 %") werden Zahlen; die erste Spalte bleibt immer Text. */
    private static Object cell(Object value, int column) {
        if (column > 0 && value instanceof Number n) {
            return n.doubleValue();
        }
        String s = cut(text(value));
        if (column > 0) {
            String plain = s.replaceAll("[\\s%€$£]", "");
            if (plain.matches("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?")) {
                plain = plain.replace(",", ""); // Tausendertrennzeichen: 1,234
            } else if (plain.matches("-?\\d+,\\d+")) {
                plain = plain.replace(',', '.'); // Dezimalkomma: 29,2
            }
            if (plain.matches("-?\\d+(\\.\\d+)?")) {
                return Double.parseDouble(plain);
            }
        }
        return s;
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString().strip();
    }

    private static String cut(String s) {
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT - 1) + "…" : s;
    }
}
