package de.officecompanion.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.officecompanion.config.OfficeCompanionProperties;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class WeatherServiceTest {

    private static final String GEO = """
            {"results":[
              {"name":"Karlsruhe","latitude":47.6,"longitude":-101.5,"admin1":"North Dakota","country":"United States","country_code":"US"},
              {"name":"Karlsruhe","latitude":49.0094,"longitude":8.4044,"admin1":"Baden-Wurttemberg","country":"Germany","country_code":"DE"}
            ]}""";

    private static final String FORECAST = """
            {"current":{"weather_code":61,"temperature_2m":7.4,"apparent_temperature":4.2,"wind_speed_10m":19.6,"relative_humidity_2m":88},
             "daily":{"time":["2026-12-08","2026-12-09","2026-12-10"],
                      "weather_code":[63,3,0],
                      "temperature_2m_max":[8.1,6.0,4.4],"temperature_2m_min":[3.9,1.8,-2.3],
                      "precipitation_probability_max":[80,20,0],"precipitation_sum":[6.2,0.1,0.0],
                      "wind_speed_10m_max":[30.2,15.0,9.9],
                      "sunrise":["2026-12-08T08:11","2026-12-09T08:12","2026-12-10T08:13"],
                      "sunset":["2026-12-08T16:28","2026-12-09T16:28","2026-12-10T16:28"]}}""";

    private final List<URI> asked = new ArrayList<>();

    private WeatherService service(String defaultLocation) {
        return new WeatherService(uri -> {
            asked.add(uri);
            return uri.getHost().startsWith("geocoding") ? GEO : FORECAST;
        }, new OfficeCompanionProperties.Weather(true, defaultLocation));
    }

    @Test
    void picksThePlaceMatchingTheCountry() throws Exception {
        var place = service("").resolve("Karlsruhe, Germany");
        assertThat(place.country()).isEqualTo("Germany");
        assertThat(place.label()).isEqualTo("Karlsruhe, Baden-Wurttemberg, Germany");
        assertThat(asked.getFirst().toString()).contains("name=Karlsruhe").doesNotContain("Germany");
    }

    @Test
    void reportForDefaultLocationReadsLikeSpeech() throws Exception {
        String report = service("Karlsruhe, Germany").report("").text();
        assertThat(report)
                .startsWith("Weather for Karlsruhe, Baden-Wurttemberg, Germany.")
                .contains("Now: light rain, 7 °C (feels like 4 °C), wind 20 km/h, humidity 88 %.")
                .contains("Today: rain, 4 °C to 8 °C, chance of rain 80 % (6 mm), wind up to 30 km/h, sunrise 08:11, sunset 16:28.")
                .contains("Tomorrow: overcast, 2 °C to 6 °C, chance of rain 20 %")
                .contains("Thursday, December 10: clear sky, -2 °C to 4 °C");
        assertThat(asked.get(1).toString()).contains("latitude=49.0094").contains("longitude=8.4044");
    }

    @Test
    void reportCarriesAWeatherCardForTheStage() throws Exception {
        var card = service("Karlsruhe, Germany").report("").card();
        assertThat(card.place()).isEqualTo("Karlsruhe, Baden-Wurttemberg, Germany");
        assertThat(card.now().icon()).isEqualTo("rain");
        assertThat(card.now().temperature()).isEqualTo(7.4);
        assertThat(card.days()).extracting(d -> d.label() + "/" + d.icon())
                .containsExactly("Today/rain", "Tomorrow/cloudy", "Thu/clear");
        assertThat(card.sunrise()).isEqualTo("08:11");
        assertThat(asked.get(1).toString()).contains("hourly=").contains("is_day");
    }

    @Test
    void weatherCodesMapToIcons() {
        assertThat(WeatherService.icon(0)).isEqualTo("clear");
        assertThat(WeatherService.icon(2)).isEqualTo("partly");
        assertThat(WeatherService.icon(45)).isEqualTo("fog");
        assertThat(WeatherService.icon(53)).isEqualTo("drizzle");
        assertThat(WeatherService.icon(81)).isEqualTo("rain");
        assertThat(WeatherService.icon(67)).isEqualTo("sleet");
        assertThat(WeatherService.icon(75)).isEqualTo("snow");
        assertThat(WeatherService.icon(99)).isEqualTo("thunder");
    }

    @Test
    void placesAreLookedUpOnlyOnce() throws Exception {
        var weather = service("");
        weather.report("Karlsruhe, Germany");
        weather.report("karlsruhe, germany");
        assertThat(asked.stream().filter(u -> u.getHost().startsWith("geocoding"))).hasSize(1);
    }

    @Test
    void withoutLocationAndDefaultTheModelIsToldToAsk() throws Exception {
        assertThat(service("").report(" ").text()).contains("Ask the person for a place");
        assertThat(asked).isEmpty();
    }

    @Test
    void unknownPlaceIsAnError() {
        var weather = new WeatherService(uri -> "{\"generationtime_ms\":0.1}", new OfficeCompanionProperties.Weather(true, ""));
        assertThatThrownBy(() -> weather.report("Nowhereville")).hasMessageContaining("could not find a place called Nowhereville");
    }

    @Test
    void relayAsksTheAppAndWaitsForItsAnswer() throws Exception {
        var relay = new WebRelay();
        var request = new AtomicReference<String[]>();
        relay.attach((id, url) -> {
            request.set(new String[] {id, url});
            // Die App antwortet aus einem anderen Thread
            CompletableFuture.runAsync(() -> relay.complete(id, 200, "{\"ok\":true}", null));
        });
        assertThat(relay.get(URI.create("https://api.open-meteo.com/v1/forecast?x=1"))).isEqualTo("{\"ok\":true}");
        assertThat(request.get()[1]).isEqualTo("https://api.open-meteo.com/v1/forecast?x=1");
    }

    @Test
    void relayReportsErrorsOfTheApp() {
        var relay = new WebRelay();
        relay.attach((id, url) -> relay.complete(id, 0, null, "proxy refused"));
        assertThatThrownBy(() -> relay.get(URI.create("https://api.open-meteo.com/"))).isInstanceOf(IOException.class)
                .hasMessage("proxy refused");
        relay.attach((id, url) -> relay.complete(id, 503, "", null));
        assertThatThrownBy(() -> relay.get(URI.create("https://api.open-meteo.com/"))).hasMessageContaining("HTTP 503");
    }
}
