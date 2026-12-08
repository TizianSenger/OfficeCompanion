package de.officecompanion.face;

/**
 * Wer vor dem Terminal steht: ein Gast (unbekannt) oder eine Person, die eingewilligt hat.
 * Enthält bewusst keinen Merkmalsvektor.
 */
public record Identity(boolean known, Long personId, String name, float similarity) {

    public static final Identity GUEST = new Identity(false, null, null, 0f);

    public String label() {
        return known ? name : "Guest";
    }
}
