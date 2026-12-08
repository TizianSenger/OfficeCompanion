package de.officecompanion.face;

import java.util.Optional;

/**
 * Abgleich mit den gespeicherten Gesichtsmerkmalen eingewilligter Personen.
 * Bis Schritt 4 (Datenbank) gibt es keine – jeder ist Gast.
 */
public interface KnownFaces {

    /** Beste Übereinstimmung oberhalb der Schwelle, sonst leer. Der Vektor wird nicht aufbewahrt. */
    Optional<Identity> match(float[] embedding, float threshold);
}
