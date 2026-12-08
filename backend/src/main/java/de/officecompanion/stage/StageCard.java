package de.officecompanion.stage;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;

/**
 * Eine Karte für die Bühne neben der KI: grafische Aufbereitung zu dem, worüber gerade gesprochen wird.
 * Feld {@code kind} unterscheidet die Arten; weitere (z. B. Bilder) kommen als neue Untertypen dazu.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({
        @JsonSubTypes.Type(value = StageCard.Data.class, name = "data"),
        @JsonSubTypes.Type(value = StageCard.Weather.class, name = "weather")
})
public sealed interface StageCard {

    /**
     * Daten als Diagramm, Tabelle oder beides. Die erste Spalte enthält die Beschriftungen (x-Achse bzw.
     * Zeilennamen), die übrigen die Werte.
     *
     * @param display "chart", "table" oder "both"
     * @param chart   "bar", "line" oder "pie"
     * @param series  Spalten, die ins Diagramm kommen (leer = alle Zahlenspalten)
     * @param image   für später: Bild als data:-URL (wird von der App angezeigt, das Modell liefert noch keine)
     */
    record Data(String title, String subtitle, String display, String chart, String unit, List<String> columns,
                List<List<Object>> rows, List<String> series, String image) implements StageCard {
    }

    /**
     * Wetterkarte wie auf einem Smart Display.
     *
     * @param hours die nächsten Stunden (Uhrzeit "14:00", Icon, Temperatur, Regenwahrscheinlichkeit)
     */
    record Weather(String place, Now now, List<Hour> hours, List<Day> days, String sunrise, String sunset)
            implements StageCard {
    }

    /** @param icon clear, partly, cloudy, fog, drizzle, rain, sleet, snow, thunder */
    record Now(String icon, boolean day, String description, Double temperature, Double feelsLike, Double wind,
               Integer humidity) {
    }

    record Hour(String time, String icon, boolean day, Double temperature, Integer rainChance) {
    }

    record Day(String label, String icon, String description, Double min, Double max, Integer rainChance,
               Double rainMm, Double windMax) {
    }
}
