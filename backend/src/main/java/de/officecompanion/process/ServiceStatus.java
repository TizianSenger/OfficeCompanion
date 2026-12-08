package de.officecompanion.process;

/** Zustand eines lokalen Dienstes für die Anzeige im Frontend. */
public record ServiceStatus(String name, State state, String detail) {

    public enum State {
        STARTING,
        READY,
        ERROR
    }
}
