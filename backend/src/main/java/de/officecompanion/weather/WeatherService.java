package de.officecompanion.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.stage.StageCard;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Wetter und Vorhersage von Open-Meteo (kostenlos, ohne Schlüssel) – für das Werkzeug {@code get_weather}.
 *
 * <p>Datenschutz: Ins Internet geht nur der Ortsname (bzw. dessen Koordinaten) – nie etwas über die Person.
 * Nur die beiden Open-Meteo-Adressen werden abgefragt.
 */
@Service
public class WeatherService {

    /** Liest eine Adresse als Text. */
    public interface Fetcher {
        String get(URI uri) throws IOException, InterruptedException;
    }

    /** Ein gefundener Ort. */
    public record Place(String name, String region, String country, double latitude, double longitude) {
        public String label() {
            var sb = new StringBuilder(name);
            if (region != null && !region.isBlank() && !region.equalsIgnoreCase(name)) {
                sb.append(", ").append(region);
            }
            if (country != null && !country.isBlank()) {
                sb.append(", ").append(country);
            }
            return sb.toString();
        }
    }

    static final Set<String> HOSTS = Set.of("geocoding-api.open-meteo.com", "api.open-meteo.com");
    static final int MAX_PLACE = 80;
    static final int DAYS = 3;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.ENGLISH);

    private final Fetcher fetcher;
    private final OfficeCompanionProperties.Weather config;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Place> places = new ConcurrentHashMap<>();

    @Autowired
    public WeatherService(WebRelay relay, OfficeCompanionProperties props) {
        this(relay::get, props.weather());
    }

    public WeatherService(Fetcher fetcher, OfficeCompanionProperties.Weather config) {
        this.fetcher = fetcher;
        this.config = config;
    }

    public boolean enabled() {
        return config.enabled();
    }

    /** Der Standardort aus den Einstellungen ("" = keiner). */
    public String defaultLocation() {
        return config.location() == null ? "" : config.location().strip();
    }

    /** Findet einen Ort ("Hamburg", "Karlsruhe, Germany"). */
    public Place resolve(String place) throws IOException, InterruptedException {
        String name = place == null ? "" : place.strip();
        if (name.isEmpty()) {
            throw new IOException("No location given.");
        }
        if (name.length() > MAX_PLACE) {
            throw new IOException("Location name is too long.");
        }
        String key = name.toLowerCase(Locale.ROOT);
        Place known = places.get(key);
        if (known != null) {
            return known;
        }
        URI uri = URI.create("https://geocoding-api.open-meteo.com/v1/search?count=10&format=json&language=en&name="
                + URLEncoder.encode(searchName(name), StandardCharsets.UTF_8));
        Place found = bestMatch(read(uri), name);
        if (found == null) {
            throw new IOException("I could not find a place called " + name + ".");
        }
        if (places.size() > 200) {
            places.clear();
        }
        places.put(key, found);
        return found;
    }

    /** Ergebnis: Text für das Sprachmodell und Karte für die Bühne (null, wenn es nichts zu zeigen gibt). */
    public record Report(String text, StageCard.Weather card) {
    }

    /**
     * Wetter jetzt, die nächsten Stunden und Tage.
     *
     * @param place Ort; leer = Standardort aus den Einstellungen
     */
    public Report report(String place) throws IOException, InterruptedException {
        String name = place == null || place.isBlank() ? defaultLocation() : place.strip();
        if (name.isEmpty()) {
            return new Report("No location given and no default location is set (Settings > Weather). "
                    + "Ask the person for a place.", null);
        }
        Place p = resolve(name);
        URI uri = URI.create(String.format(Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=weather_code,temperature_2m,apparent_temperature,wind_speed_10m,relative_humidity_2m,is_day"
                        + "&hourly=temperature_2m,weather_code,precipitation_probability,is_day&forecast_hours=24"
                        + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,"
                        + "precipitation_sum,wind_speed_10m_max,sunrise,sunset"
                        + "&timezone=auto&forecast_days=%d", p.latitude(), p.longitude(), DAYS));
        JsonNode answer = read(uri);
        return new Report(format(p, answer), card(p, answer));
    }

    /** Die Wetterkarte für die Bühne (Smart-Display-Ansicht). */
    static StageCard.Weather card(Place p, JsonNode answer) {
        JsonNode now = answer.path("current");
        JsonNode daily = answer.path("daily");
        JsonNode hourly = answer.path("hourly");
        boolean day = now.path("is_day").asInt(1) == 1;
        int code = now.path("weather_code").asInt();
        var current = new StageCard.Now(icon(code), day, describe(code), number(now.path("temperature_2m")),
                number(now.path("apparent_temperature")), number(now.path("wind_speed_10m")),
                now.path("relative_humidity_2m").isNumber() ? now.path("relative_humidity_2m").asInt() : null);
        var hours = new ArrayList<StageCard.Hour>();
        for (int i = 0; i < hourly.path("time").size(); i++) {
            JsonNode rain = hourly.path("precipitation_probability").path(i);
            hours.add(new StageCard.Hour(clock(hourly.path("time").path(i).asText(null)),
                    icon(hourly.path("weather_code").path(i).asInt()), hourly.path("is_day").path(i).asInt(1) == 1,
                    number(hourly.path("temperature_2m").path(i)), rain.isNumber() ? rain.asInt() : null));
        }
        var days = new ArrayList<StageCard.Day>();
        for (int i = 0; i < daily.path("time").size(); i++) {
            String date = daily.path("time").path(i).asText();
            int dayCode = daily.path("weather_code").path(i).asInt();
            JsonNode rain = daily.path("precipitation_probability_max").path(i);
            days.add(new StageCard.Day(i == 0 ? "Today" : i == 1 ? "Tomorrow" : shortDay(date), icon(dayCode), describe(dayCode),
                    number(daily.path("temperature_2m_min").path(i)), number(daily.path("temperature_2m_max").path(i)),
                    rain.isNumber() ? rain.asInt() : null, number(daily.path("precipitation_sum").path(i)),
                    number(daily.path("wind_speed_10m_max").path(i))));
        }
        return new StageCard.Weather(p.label(), current, List.copyOf(hours), List.copyOf(days),
                clock(daily.path("sunrise").path(0).asText(null)), clock(daily.path("sunset").path(0).asText(null)));
    }

    /** WMO-Wettercode → Icon der App. */
    static String icon(int code) {
        if (code >= 95) {
            return "thunder";
        }
        if (code == 66 || code == 67 || code == 56 || code == 57) {
            return "sleet";
        }
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) {
            return "snow";
        }
        if ((code >= 61 && code <= 65) || (code >= 80 && code <= 82)) {
            return "rain";
        }
        if (code >= 51 && code <= 55) {
            return "drizzle";
        }
        if (code == 45 || code == 48) {
            return "fog";
        }
        if (code == 3) {
            return "cloudy";
        }
        return code >= 1 ? "partly" : "clear";
    }

    private static Double number(JsonNode value) {
        return value.isNumber() ? value.asDouble() : null;
    }

    private static String shortDay(String isoDate) {
        try {
            return LocalDate.parse(isoDate).format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH));
        } catch (RuntimeException e) {
            return isoDate;
        }
    }
    static String format(Place p, JsonNode answer) {
        JsonNode now = answer.path("current");
        JsonNode daily = answer.path("daily");
        if (!now.has("weather_code") || !daily.has("time")) {
            throw new IllegalStateException("Open-Meteo sent no weather.");
        }
        var sb = new StringBuilder("Weather for ").append(p.label()).append(".\n");
        sb.append("Now: ").append(describe(now.path("weather_code").asInt()))
                .append(", ").append(temp(now.path("temperature_2m")));
        if (now.path("apparent_temperature").isNumber()) {
            sb.append(" (feels like ").append(temp(now.path("apparent_temperature"))).append(')');
        }
        if (now.path("wind_speed_10m").isNumber()) {
            sb.append(", wind ").append(Math.round(now.path("wind_speed_10m").asDouble())).append(" km/h");
        }
        if (now.path("relative_humidity_2m").isNumber()) {
            sb.append(", humidity ").append(now.path("relative_humidity_2m").asInt()).append(" %");
        }
        sb.append(".\n");
        for (int i = 0; i < daily.path("time").size(); i++) {
            String date = daily.path("time").path(i).asText();
            String label = i == 0 ? "Today" : i == 1 ? "Tomorrow" : dayName(date);
            sb.append(label).append(": ").append(describe(daily.path("weather_code").path(i).asInt()))
                    .append(", ").append(temp(daily.path("temperature_2m_min").path(i)))
                    .append(" to ").append(temp(daily.path("temperature_2m_max").path(i)));
            JsonNode rain = daily.path("precipitation_probability_max").path(i);
            if (rain.isNumber()) {
                sb.append(", chance of rain ").append(rain.asInt()).append(" %");
            }
            JsonNode mm = daily.path("precipitation_sum").path(i);
            if (mm.isNumber() && mm.asDouble() >= 0.5) {
                sb.append(String.format(Locale.ROOT, " (%.0f mm)", mm.asDouble()));
            }
            JsonNode wind = daily.path("wind_speed_10m_max").path(i);
            if (wind.isNumber()) {
                sb.append(", wind up to ").append(Math.round(wind.asDouble())).append(" km/h");
            }
            if (i == 0) {
                String rise = clock(daily.path("sunrise").path(0).asText(null));
                String set = clock(daily.path("sunset").path(0).asText(null));
                if (rise != null && set != null) {
                    sb.append(", sunrise ").append(rise).append(", sunset ").append(set);
                }
            }
            sb.append(".\n");
        }
        return sb.toString().strip();
    }

    private JsonNode read(URI uri) throws IOException, InterruptedException {
        if (!HOSTS.contains(uri.getHost())) {
            throw new IOException("Weather only comes from Open-Meteo.");
        }
        return json.readTree(fetcher.get(uri));
    }

    /** Die Ortssuche versteht nur den Ortsnamen: Teil vor dem ersten Komma, ohne Postleitzahl. */
    static String searchName(String place) {
        String town = place.split(",", 2)[0].replaceAll("\\b\\d{4,5}\\b", " ").replaceAll("\\s+", " ").strip();
        return town.isEmpty() ? place.strip() : town;
    }

    /** Der Treffer, dessen Region/Land zu den Angaben nach dem Komma passt ("Karlsruhe, Germany"), sonst der erste. */
    static Place bestMatch(JsonNode answer, String place) {
        String[] parts = place.split(",");
        JsonNode best = null;
        int bestScore = -1;
        for (JsonNode hit : answer.path("results")) {
            if (!hit.has("latitude") || !hit.has("longitude")) {
                continue;
            }
            Set<String> names = new HashSet<>();
            for (String field : List.of("admin1", "admin2", "admin3", "country", "country_code")) {
                names.add(hit.path(field).asText("").strip().toLowerCase(Locale.ROOT));
            }
            int score = 0;
            for (int i = 1; i < parts.length; i++) {
                if (names.contains(parts[i].strip().toLowerCase(Locale.ROOT))) {
                    score++;
                }
            }
            if (score > bestScore) {
                best = hit;
                bestScore = score;
            }
        }
        return best == null ? null : new Place(best.path("name").asText(""), best.path("admin1").asText(""),
                best.path("country").asText(""), best.path("latitude").asDouble(), best.path("longitude").asDouble());
    }

    /** WMO-Wettercode in Worten. */
    static String describe(int code) {
        return switch (code) {
            case 0 -> "clear sky";
            case 1 -> "mainly clear";
            case 2 -> "partly cloudy";
            case 3 -> "overcast";
            case 45, 48 -> "fog";
            case 51, 53, 55 -> "drizzle";
            case 56, 57 -> "freezing drizzle";
            case 61 -> "light rain";
            case 63 -> "rain";
            case 65 -> "heavy rain";
            case 66, 67 -> "freezing rain";
            case 71 -> "light snow";
            case 73 -> "snow";
            case 75 -> "heavy snow";
            case 77 -> "snow grains";
            case 80, 81 -> "rain showers";
            case 82 -> "heavy rain showers";
            case 85, 86 -> "snow showers";
            case 95 -> "thunderstorm";
            case 96, 99 -> "thunderstorm with hail";
            default -> "unknown weather";
        };
    }

    private static String temp(JsonNode value) {
        return value.isNumber() ? Math.round(value.asDouble()) + " °C" : "unknown temperature";
    }

    private static String dayName(String isoDate) {
        try {
            return LocalDate.parse(isoDate).format(DAY);
        } catch (RuntimeException e) {
            return isoDate;
        }
    }

    /** "2026-12-08T08:21" → "08:21". */
    static String clock(String isoLocal) {
        if (isoLocal == null) {
            return null;
        }
        int t = isoLocal.indexOf('T');
        String time = t >= 0 ? isoLocal.substring(t + 1) : isoLocal;
        return time.matches("\\d{2}:\\d{2}.*") ? time.substring(0, 5) : null;
    }
}
