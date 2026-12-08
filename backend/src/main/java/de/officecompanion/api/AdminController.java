package de.officecompanion.api;

import de.officecompanion.db.PersonRepository;
import de.officecompanion.face.DbKnownFaces;
import de.officecompanion.memory.MemoryService;
import de.officecompanion.weather.WeatherService;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Admin-Bereich (PIN-geschützt): Einstellungen sowie Personen und ihr Gedächtnis ansehen, bearbeiten,
 * löschen. Keine Statistiken darüber, wer wann da war.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private static final String TOKEN = "X-OC-Admin";

    public record PinRequest(String pin) {
    }

    public record TokenResponse(String token) {
    }

    public record PersonUpdate(String name, String role) {
    }

    public record NewMemory(String type, String text) {
    }

    public record TestRequest(String provider, String baseUrl, String apiKey) {
    }

    public record WeatherTestRequest(String location) {
    }

    public record WeatherTestResult(boolean ok, String place, String report) {
    }

    public record PersonDetail(PersonRepository.Person person, List<PersonRepository.Consent> consents, int faceVectors,
                               List<MemoryView> memories, List<PersonRepository.Conversation> conversations) {
    }

    public record MemoryView(long id, String type, String text, String createdAt) {
    }

    private final AdminAuth auth;
    private final SettingsService settings;
    private final PersonRepository persons;
    private final MemoryService memory;
    private final DbKnownFaces knownFaces;
    private final ApplicationEventPublisher events;

    private final WeatherService weather;

    public AdminController(AdminAuth auth, SettingsService settings, PersonRepository persons, MemoryService memory,
                           DbKnownFaces knownFaces, ApplicationEventPublisher events, WeatherService weather) {
        this.weather = weather;
        this.auth = auth;
        this.settings = settings;
        this.persons = persons;
        this.memory = memory;
        this.knownFaces = knownFaces;
        this.events = events;
    }

    // ---- PIN ---------------------------------------------------------------------------------

    @GetMapping("/status")
    public Map<String, Boolean> status() {
        return Map.of("pinSet", auth.pinSet());
    }

    @PostMapping("/setup")
    public TokenResponse setup(@RequestBody PinRequest req) {
        return new TokenResponse(auth.setup(req.pin()));
    }

    @PostMapping("/login")
    public TokenResponse login(@RequestBody PinRequest req) {
        return new TokenResponse(auth.login(req.pin()));
    }

    @PostMapping("/logout")
    public void logout(@RequestHeader(value = TOKEN, required = false) String token) {
        auth.logout(token);
    }

    @PutMapping("/pin")
    public void changePin(@RequestHeader(value = TOKEN, required = false) String token, @RequestBody PinRequest req) {
        auth.require(token);
        auth.changePin(req.pin());
    }

    // ---- Einstellungen -----------------------------------------------------------------------

    @GetMapping("/settings")
    public SettingsService.Settings getSettings(@RequestHeader(value = TOKEN, required = false) String token) {
        auth.require(token);
        return settings.current();
    }

    @PutMapping("/settings")
    public Map<String, Boolean> saveSettings(@RequestHeader(value = TOKEN, required = false) String token,
                                             @RequestBody SettingsService.Settings body) throws IOException {
        auth.require(token);
        settings.save(body);
        return Map.of("restartRequired", true);
    }

    @PostMapping("/settings/test-llm")
    public SettingsService.TestResult testLlm(@RequestHeader(value = TOKEN, required = false) String token,
                                              @RequestBody TestRequest req) {
        auth.require(token);
        return settings.testLlm(req.provider(), req.baseUrl(), req.apiKey());
    }

    /** Findet den Ort und holt das aktuelle Wetter – zum Prüfen des Standorts in den Einstellungen. */
    @PostMapping("/settings/test-weather")
    public WeatherTestResult testWeather(@RequestHeader(value = TOKEN, required = false) String token,
                                         @RequestBody WeatherTestRequest req) {
        auth.require(token);
        try {
            var place = weather.resolve(req.location());
            return new WeatherTestResult(true, place.label(), weather.report(req.location()).text());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new WeatherTestResult(false, null, "Cancelled");
        } catch (Exception e) {
            return new WeatherTestResult(false, null, e.getMessage());
        }
    }

    // ---- Personen und Gedächtnis -------------------------------------------------------------

    @GetMapping("/persons")
    public List<PersonRepository.PersonSummary> persons(@RequestHeader(value = TOKEN, required = false) String token) {
        auth.require(token);
        return persons.list();
    }

    @GetMapping("/persons/{id}")
    public PersonDetail person(@RequestHeader(value = TOKEN, required = false) String token, @PathVariable long id) {
        auth.require(token);
        var p = persons.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new PersonDetail(p, persons.consents(id), persons.countFaceVectors(id),
                persons.memories(id).stream().map(m -> new MemoryView(m.id(), m.type(), m.text(), m.createdAt())).toList(),
                persons.conversations(id));
    }

    @PatchMapping("/persons/{id}")
    public void updatePerson(@RequestHeader(value = TOKEN, required = false) String token, @PathVariable long id,
                             @RequestBody PersonUpdate body) {
        auth.require(token);
        if (body.name() == null || body.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The name must not be empty.");
        }
        persons.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        persons.update(id, body.name().strip(), body.role() == null ? null : body.role().strip());
        knownFaces.reload();
        events.publishEvent(new PersonDataChanged());
    }

    /** Löscht die Person vollständig (Profil, Gesichtsvektoren, Erinnerungen, Gespräche, Einwilligung). */
    @DeleteMapping("/persons/{id}")
    public void deletePerson(@RequestHeader(value = TOKEN, required = false) String token, @PathVariable long id) {
        auth.require(token);
        if (!persons.delete(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        knownFaces.reload();
        events.publishEvent(new PersonDataChanged());
    }

    @PostMapping("/persons/{id}/memories")
    public Map<String, Long> addMemory(@RequestHeader(value = TOKEN, required = false) String token, @PathVariable long id,
                                       @RequestBody NewMemory body) {
        auth.require(token);
        persons.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String type = body.type() == null ? MemoryService.NOTE : body.type();
        if (!Set.of(MemoryService.FACT, MemoryService.NOTE).contains(type) || body.text() == null || body.text().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type fakt or notiz and a text are required.");
        }
        return Map.of("id", memory.remember(id, type, body.text()));
    }

    @DeleteMapping("/memories/{id}")
    public void deleteMemory(@RequestHeader(value = TOKEN, required = false) String token, @PathVariable long id) {
        auth.require(token);
        if (!persons.deleteMemory(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
